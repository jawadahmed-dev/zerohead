package app.zerohead.mobile.removal

import app.zerohead.mobile.desktop.DesktopHelpers
import app.zerohead.mobile.desktop.DesktopPlatform
import app.zerohead.mobile.desktop.DesktopState
import app.zerohead.mobile.desktop.DesktopWindow
import app.zerohead.mobile.desktop.Os
import app.zerohead.mobile.desktop.MacTrial
import app.zerohead.mobile.desktop.THIS_SYSTEM
import app.zerohead.mobile.desktop.dataFolder
import app.zerohead.mobile.screens.data.ChosenFile
import app.zerohead.mobile.screens.data.RemoveFailed
import app.zerohead.mobile.screens.data.Removed
import app.zerohead.mobile.screens.data.ThisComputer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.awt.Desktop
import java.awt.FileDialog
import java.awt.GraphicsEnvironment
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** The computer the desktop app runs on. [quit] ends the app. */
class DesktopComputer internal constructor(
    private val platform: DesktopPlatform,
    private val runner: Runner,
    private val os: Os,
    /** Shows a folder, and says whether it could. A test gives another one, so that nothing opens. */
    private val show: (Path) -> Boolean = ::showFolder,
    private val quit: () -> Unit,
) : ThisComputer {
    constructor(platform: DesktopPlatform, quit: () -> Unit) : this(platform, Runner.Real, Os.now, quit = quit)

    override suspend fun target(place: String, name: String): ChosenFile? {
        val _ = distribution(place)
        val chosen = ask("Save everything to a file", FileDialog.SAVE, name) ?: return null
        // A dialog can give a name without its ending, and then the file could not be told from others.
        val file = if (chosen.fileName.toString().endsWith(".zerohead")) chosen else chosen.resolveSibling("${chosen.fileName}.zerohead")
        return chosenFile(place, file)
    }

    override suspend fun source(place: String): ChosenFile? {
        val _ = distribution(place)
        return ask("Choose the saved file", FileDialog.LOAD, null)?.let { chosenFile(place, it) }
    }

    internal suspend fun chosenFile(place: String, file: Path): ChosenFile {
        val inside = distribution(place)?.let { WslPaths(it, runner).inside(file.toString()) } ?: file.toString()
        return withContext(Dispatchers.IO) {
            // A folder of the network may not say how much room it has.
            val free = runCatching { Files.getFileStore(file.toAbsolutePath().parent).usableSpace }.getOrNull()?.takeIf { it > 0 }
            ChosenFile(file.toString(), inside, free, Files.exists(file))
        }
    }

    /** The system's own dialog, on the window's thread, where everything of the app runs. */
    private fun ask(title: String, mode: Int, name: String?): Path? {
        val dialog = FileDialog(DesktopWindow.frame, title, mode)
        if (name != null) dialog.file = name
        dialog.isVisible = true
        val chosen = dialog.files.firstOrNull()
        dialog.dispose()
        return chosen?.toPath()
    }

    override suspend fun home(place: String): String? {
        val distribution = distribution(place)
        if (distribution != null) return Service(emptyList(), distribution, runner).home(30.seconds)?.let { WslPaths.outside(distribution, it) }
        return program()?.let { Service(listOf(it.toString()), null, runner).home(30.seconds) } ?: dataFolder(os = os)?.toString()
    }

    override suspend fun remove(place: String, data: Boolean, home: String?): Removed {
        MacTrial.here?.let { if (home != null && home != it.data.toString()) throw RemoveFailed("Only the trial can be removed here.") }
        val distribution = distribution(place)
        // The program of Windows knows nothing of a service in Linux, so there its own is used.
        val service = if (distribution != null) Service(emptyList(), distribution, runner) else {
            val program = program() ?: throw RemoveFailed("This app has lost the program that removes zerohead. Install the app again, and then remove it.")
            Service(listOf(program.toString()), null, runner)
        }
        // It waits for agents to stop, and a large folder takes a while to delete.
        val folder = if (distribution == null || home == null) home else WslPaths(distribution, runner).inside(home)
        val removed = service.uninstall(data, folder, 10.minutes)
        return if (distribution == null) removed else Removed(removed.home?.let { WslPaths.outside(distribution, it) }, removed.left)
    }

    /** The one packed with the app. On a Mac and Linux an installed one can remove itself too, and Windows deletes no program that runs. */
    private fun program(): Path? = Service.program(
        DesktopHelpers.find("zerohead"),
        MacTrial.here?.bin?.resolve("zerohead") ?: Path.of(System.getProperty("user.home"), ".local", "bin", "zerohead").takeIf { os != Os.WINDOWS },
    )

    override suspend fun stillThere(home: String, names: List<String>): List<String>? = withContext(Dispatchers.IO) {
        runCatching {
            val folder = Path.of(home)
            when {
                // The person deleted it, or its whole disk is not there now.
                !Files.isDirectory(folder) -> if (folder.toAbsolutePath().parent?.let { Files.isDirectory(it) } == true) emptyList() else null
                DATABASE !in names && Files.exists(folder.resolve(DATABASE)) -> emptyList()
                // A name that this system cannot write is taken to be there.
                else -> names.filter { name -> '\uFFFD' in name || runCatching { !Files.notExists(folder.resolve(name), LinkOption.NOFOLLOW_LINKS) }.getOrDefault(true) }
            }
        }.getOrNull()
    }

    override suspend fun openFolder(home: String) = withContext(Dispatchers.IO) {
        val folder = Path.of(home)
        // A file would be started with its program.
        check(Files.isDirectory(folder)) { "This folder is not there any more." }
        check(show(folder)) { "This computer could not show the folder. It is $home." }
    }

    override fun forget(place: String, data: Boolean, keys: Boolean) {
        if (distribution(place) != null) return
        AppRecord.forget(platform.settings, dataFolder(os = os))
        DesktopState.forget(platform.settings, place)
        if (data) platform.forget(keys)
    }

    override val lastStep: String? by lazy {
        if (MacTrial.here != null) return@lazy "Quit zerohead trial and move zerohead trial from Applications to the Bin."
        when (AppRecord.find(os)?.kind) {
            "mac_app" -> "To remove this app too, quit it and move zerohead from Applications to the Bin."
            "appimage" -> "To remove this app too, quit it and delete its file, ${AppRecord.find(os)?.path}."
            "deb", "rpm" -> "To remove this app too, quit it and remove zerohead in your system's software program."
            else -> if (os == Os.WINDOWS) "To remove this app too, quit it, open Windows Settings, Apps, and choose zerohead." else null
        }
    }

    override fun quit() = quit.invoke()

    /**
     * The Linux it runs in, or null for this system itself. Another computer of the account is neither:
     * what is asked about it must never be done to this one.
     */
    private fun distribution(place: String): String? {
        if (place == THIS_SYSTEM) return null
        require(MacTrial.here == null) { "Only the trial can be removed here." }
        require(place.startsWith(WSL)) { "Do this in zerohead on that computer." }
        return place.removePrefix(WSL)
    }

    private companion object {
        /** As `LocalFinder` names them. */
        const val WSL = "wsl/"

        /** Only a folder that zerohead uses has it. */
        const val DATABASE = "instance.sqlite"
    }
}

private fun showFolder(folder: Path): Boolean {
    val shown = runCatching {
        !GraphicsEnvironment.isHeadless() && Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.OPEN) && Desktop.getDesktop().open(folder.toFile()).let { true }
    }.getOrDefault(false)
    // Java knows only some of the desktops of Linux.
    if (shown || Os.now != Os.LINUX) return shown
    return runCatching {
        val builder = ProcessBuilder("xdg-open", folder.toString()).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD)
        for (name in Runner.Real.ours) builder.environment().remove(name)
        val process = builder.start()
        // On some desktops it stays for as long as the folder is open.
        !process.waitFor(3, TimeUnit.SECONDS) || process.exitValue() == 0
    }.getOrDefault(false)
}
