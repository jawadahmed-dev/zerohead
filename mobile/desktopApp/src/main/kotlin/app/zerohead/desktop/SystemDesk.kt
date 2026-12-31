package app.zerohead.desktop

import app.zerohead.mobile.desktop.BoardWords
import app.zerohead.mobile.desktop.DeskSystem
import app.zerohead.mobile.desktop.DesktopProduct
import app.zerohead.mobile.desktop.Os
import app.zerohead.mobile.desktop.ownAppImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import java.awt.AlphaComposite
import java.awt.CheckboxMenuItem
import java.awt.Color
import java.awt.EventQueue
import java.awt.MenuItem
import java.awt.PopupMenu
import java.awt.RenderingHints
import java.awt.SystemTray
import java.awt.TrayIcon
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.geom.Ellipse2D
import java.awt.image.BaseMultiResolutionImage
import java.awt.image.BufferedImage
import java.nio.file.Files
import java.nio.file.Path
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO
import kotlin.concurrent.thread

/**
 * The icon in the tray, the notifications and the start at login. Where the system has no tray (many
 * Linux desktops) closing the window ends the app, because nobody could find it again.
 */
internal class SystemDesk(private val openWindow: () -> Unit, private val quit: () -> Unit, platform: app.zerohead.mobile.desktop.DesktopPlatform) : DeskSystem {
    override val timeZones = flow {
        while (true) {
            // The JVM caches both the first zone and the name it found it by. Ask the OS again.
            val name = runCatching {
                System.clearProperty("user.timezone")
                TimeZone.setDefault(null)
                TimeZone.getDefault().toZoneId().id
            }.getOrNull()
            if (name != null) emit(name)
            delay(60_000)
        }
    }.flowOn(Dispatchers.IO)

    /** The window is open, and not only the icon in the tray. */
    var shown: () -> Boolean = { true }
    private val updates = AppUpdates(platform, { shown() }, quit)
    override fun cancelAppUpdate() = updates.cancel()
    override val followsUpdates get() = DesktopProduct.shipping
    override val portableTrial get() = DesktopProduct.portable
    override val appUpdate get() = updates.notice
    override val repairApp get() = updates.repair
    override fun service(version: String, automatic: Boolean, oldest: String, oldestName: String): Boolean = updates.follow(version, automatic, oldest, oldestName)
    private val login = if (DesktopProduct.portable) null else LoginEntry.find()
    private val state = MenuItem("Starting").apply { isEnabled = false }
    private val starts = CheckboxMenuItem("Start at login")
    private val icon: TrayIcon? = if (SystemTray.isSupported()) runCatching { TrayIcon(picture(false), DesktopProduct.NAME, menu()).also(::put) }.getOrNull() else null

    /** What a press on the first line does, and on a notification of the tray's own. */
    var leads: () -> Unit = openWindow

    /** What Quit does. It can ask first. */
    var leave: () -> Unit = quit
    private var alertLeads: () -> Unit = openWindow

    /** The app can go on without its window. */
    val stays: Boolean get() = icon != null

    private fun put(icon: TrayIcon) {
        icon.isImageAutoSize = true
        // A press on a notification comes the same way as one on the icon, so the newest one counts for a while.
        icon.addActionListener { pressed() }
        // Windows and Linux open programs with one press. On a Mac it opens the menu.
        if (Os.now != Os.MAC) icon.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(event: MouseEvent) {
                if (event.button == MouseEvent.BUTTON1) openWindow()
            }
        })
        SystemTray.getSystemTray().add(icon)
    }

    private var alertedAt = 0L

    private fun pressed() {
        val recent = System.nanoTime() - alertedAt < TimeUnit.SECONDS.toNanos(20)
        alertedAt = 0
        if (recent) alertLeads() else openWindow()
    }

    private fun menu() = PopupMenu().apply {
        state.addActionListener { leads() }
        add(state)
        addSeparator()
        add(MenuItem("Open ${DesktopProduct.NAME}").apply { addActionListener { openWindow() } })
        if (login != null) {
            starts.state = login.on
            starts.addItemListener { startsAtLogin = starts.state }
            add(starts)
        }
        addSeparator()
        add(MenuItem("Quit (your agents keep working)").apply { addActionListener { leave() } })
    }

    override fun say(board: BoardWords) = EventQueue.invokeLater {
        state.label = board.sentence
        state.isEnabled = board.sentence != "Starting"
        // Windows cuts a longer one, and older ones refuse it.
        icon?.toolTip = "${DesktopProduct.NAME}: ${board.sentence}".take(120)
        icon?.image = picture(board.needs)
    }

    override fun alert(title: String, body: String, onPress: () -> Unit) {
        // Java's own balloon is shown by few Linux desktops, and their notifications have a program of their own.
        if (Os.now == Os.LINUX) thread(name = "notification", isDaemon = true) { linux(title, body, onPress) }
        else EventQueue.invokeLater {
            alertLeads = onPress
            alertedAt = System.nanoTime()
            icon?.displayMessage(title, body, TrayIcon.MessageType.NONE)
        }
    }

    private fun linux(title: String, body: String, onPress: () -> Unit) {
        fun run(vararg more: String) = runCatching {
            // "--" ends the options, so that no title is ever taken for one.
            ProcessBuilder(listOf("notify-send", "--app-name=zerohead", *more, "--", title, body.replace("&", "&amp;").replace("<", "&lt;")))
                .redirectError(ProcessBuilder.Redirect.DISCARD).start()
        }.getOrNull()
        // It says "open" when it was pressed, and ends when it is gone.
        val process = run("--action=open=Open") ?: return
        val said = process.inputStream.bufferedReader().readText().trim()
        if (process.waitFor() != 0) run()?.waitFor() else if (said == "open") EventQueue.invokeLater(onPress)
    }

    override var startsAtLogin: Boolean?
        get() = login?.on
        set(value) {
            login?.set(value == true)
            starts.state = login?.on == true
        }

    override fun open() = EventQueue.invokeLater(openWindow)

    override val notificationSettings = when (Os.now) {
        Os.WINDOWS -> "Windows Settings, System, Notifications"
        Os.MAC -> "System Settings, Notifications"
        Os.LINUX -> "your system’s settings"
    }

    fun close() {
        icon?.let { SystemTray.getSystemTray().remove(it) }
    }

    companion object {
        private val whole: BufferedImage by lazy { ImageIO.read(checkNotNull(SystemDesk::class.java.getResource("/icon.png"))) }

        /** The app's icon in the sizes a tray has, with a dot in its corner when something needs the owner. */
        internal fun picture(needs: Boolean): BaseMultiResolutionImage = BaseMultiResolutionImage(*listOf(16, 20, 24, 32, 48, 64).map { size ->
            BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB).also { image ->
                val pen = image.createGraphics()
                pen.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
                pen.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                pen.drawImage(whole, 0, 0, size, size, null)
                if (needs) {
                    val radius = size * 0.25
                    fun dot(by: Double) = Ellipse2D.Double(size - radius - by, radius - by, by * 2, by * 2)
                    // A gap, so that the dot stands apart from the icon behind it.
                    pen.composite = AlphaComposite.Clear
                    pen.fill(dot(radius * 1.3))
                    pen.composite = AlphaComposite.SrcOver
                    pen.color = Color(0xff, 0x6b, 0x2c)
                    pen.fill(dot(radius))
                }
                pen.dispose()
            }
        }.toTypedArray())
    }
}

/** The system's own entry that starts the app at login, without a window. */
internal class LoginEntry(
    private val program: String,
    private val os: Os = Os.now,
    home: Path = Path.of(System.getProperty("user.home")),
    config: Path? = System.getenv("XDG_CONFIG_HOME")?.takeIf { it.startsWith("/") }?.let(Path::of),
    /** Runs `reg` and gives how it ended. */
    private val reg: (List<String>) -> Int = ::runReg,
) {
    // Installed, it is the entry the app before this one made, so that there is only one.
    private val name = if (DesktopProduct.shipping) "zerohead" else DesktopProduct.ID

    /** Null on Windows, which keeps it in its registry. */
    val file: Path? = when (os) {
        Os.MAC -> home.resolve("Library/LaunchAgents/$name.plist")
        Os.LINUX -> (config ?: home.resolve(".config")).resolve("autostart/$name.desktop")
        Os.WINDOWS -> null
    }

    val on: Boolean get() = file?.let { Files.exists(it) } ?: (registry("query", "/v", name) == 0)

    fun set(wanted: Boolean) {
        val _ = runCatching {
            if (file == null) {
                if (wanted) registry("add", "/v", name, "/t", "REG_SZ", "/d", "\\\"$program\\\" $HIDDEN", "/f")
                else registry("delete", "/v", name, "/f")
            } else if (wanted) {
                Files.createDirectories(file.parent)
                Files.writeString(file, if (os == Os.MAC) plist(program) else entry(program))
            } else Files.deleteIfExists(file)
        }
    }

    private fun registry(what: String, vararg more: String): Int = reg(listOf(what, """HKCU\Software\Microsoft\Windows\CurrentVersion\Run""") + more)

    companion object {
        const val HIDDEN = "--hidden"

        /** Null in a run from source, which has no program that could be started. */
        fun find(): LoginEntry? = System.getProperty("jpackage.app-path")?.let { path ->
            LoginEntry(if (Os.now == Os.LINUX) ownAppImage(path)?.toString() ?: path else path).also {
                if (DesktopProduct.shipping && it.on) it.set(true)
            }
        }

        private fun runReg(said: List<String>): Int = runCatching {
            ProcessBuilder(listOf("reg") + said).redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start()
                .let { if (it.waitFor(5, TimeUnit.SECONDS)) it.exitValue() else -1 }
        }.getOrDefault(-1)

        internal fun plist(program: String) = """
            <?xml version="1.0" encoding="UTF-8"?>
            <!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
            <plist version="1.0"><dict>
              <key>Label</key><string>${DesktopProduct.ID}</string>
              <key>ProgramArguments</key><array><string>${program.replace("&", "&amp;").replace("<", "&lt;")}</string><string>$HIDDEN</string></array>
              <key>RunAtLoad</key><true/>
            </dict></plist>
        """.trimIndent() + "\n"

        internal fun entry(program: String): String {
            val quoted = program.replace("\\", "\\\\\\\\").replace("\"", "\\\\\"").replace("`", "\\\\`").replace("$", "\\\\$").replace("%", "%%")
            return "[Desktop Entry]\nType=Application\nName=${DesktopProduct.NAME}\nExec=\"$quoted\" $HIDDEN\nX-GNOME-Autostart-enabled=true\n"
        }
    }
}
