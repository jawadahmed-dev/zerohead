package app.zerohead.mobile.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import app.zerohead.mobile.data.Computer
import app.zerohead.mobile.data.Levels
import app.zerohead.mobile.data.NOTICES_API_LEVEL
import app.zerohead.mobile.data.WireJson
import app.zerohead.mobile.data.install
import app.zerohead.mobile.data.settings
import app.zerohead.mobile.lib.safePath
import app.zerohead.mobile.platform.Pressed
import app.zerohead.mobile.rpc.ConnectionState
import app.zerohead.mobile.rpc.RpcClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.put
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds

/**
 * What the system around the window does for the app: the icon in the tray, which stays when the
 * window is closed, its notifications, and starting at login.
 */
@Stable
interface DeskSystem {
    /** The desktop's own clock, also when zerohead runs in Linux on Windows. */
    val timeZones: Flow<String> get() = emptyFlow()

    /**
     * A local service connected. True asks its own updater to catch up once. The app itself never gets newer
     * than the [oldest] of those it is used with, which is called [oldestName].
     */
    fun service(version: String, automatic: Boolean, oldest: String = version, oldestName: String = ""): Boolean = false
    val followsUpdates: Boolean get() = false
    val portableTrial: Boolean get() = false
    val appUpdate: AppUpdate? get() = null
    fun cancelAppUpdate() = Unit

    /** Opens the download when a part of the app is gone. Null when it is complete. */
    val repairApp: (() -> Unit)? get() = null

    /** What the agents are doing, on the icon. */
    fun say(board: BoardWords)

    /** A notification. [onPress] opens what it is about. */
    fun alert(title: String, body: String, onPress: () -> Unit)

    /** Whether the app starts at login. Null where that cannot be set, as in a run from source. */
    var startsAtLogin: Boolean?

    /** Brings the window to the front, also when it was closed. */
    fun open()

    /** Where the system lets notifications of a program through. */
    val notificationSettings: String

    /** For tests and the check: nothing around the window. */
    object None : DeskSystem {
        override fun say(board: BoardWords) = Unit
        override fun alert(title: String, body: String, onPress: () -> Unit) = Unit
        override var startsAtLogin: Boolean?
            get() = null
            set(value) = Unit
        override fun open() = Unit
        override val notificationSettings = "your system’s settings"
    }
}

/** `NoticePosted`: an alert, or what one company is doing now. */
@Serializable
internal data class NoticePosted(
    val kind: String,
    val title: String = "",
    val body: String = "",
    val navigate: String = "",
    @SerialName("company_id") val company: String? = null,
    val state: String? = null,
)

/** What the icon in the tray says, and whether it is marked. */
class BoardWords(val sentence: String, val needs: Boolean, internal val leads: Pressed?)

/** The state of every company of this computer, by the same rules as `desktop/src/notices.rs`. */
internal class Board {
    private val companies = mutableMapOf<String, NoticePosted>()

    fun set(notice: NoticePosted) {
        notice.company?.let { companies[it] = notice }
    }

    fun clear() = companies.clear()

    fun words(): BoardWords {
        val top = companies.values.maxByOrNull { weight(it) } ?: return BoardWords("Nothing needs you", false, null)
        val waiting = companies.values.count { weight(it) >= NEEDS }
        val sentence = when (weight(top)) {
            QUIET -> "Nothing needs you"
            WORKING -> clip(top.title, 80).ifEmpty { "Agents are at work" }
            NEEDS -> clip(top.title, 80).ifEmpty { "Something needs you" }
            else -> clip(top.title, 80).ifEmpty { "A company is stopped" }
        }
        val more = when (waiting) {
            0, 1 -> ""
            2 -> ", and one more company needs you"
            else -> ", and ${waiting - 1} more companies need you"
        }
        return BoardWords(sentence + more, weight(top) >= NEEDS, if (weight(top) == QUIET) null else Pressed(safePath(top.navigate), top.company))
    }

    private fun weight(notice: NoticePosted) = when (notice.state) {
        "working" -> WORKING
        "needs" -> NEEDS
        "stopped" -> STOPPED
        else -> QUIET
    }

    private companion object {
        const val QUIET = 0
        const val WORKING = 1
        const val NEEDS = 2
        const val STOPPED = 3
    }
}

/** Plain text for the system, of at most [most] letters. */
internal fun clip(text: String, most: Int, lines: Boolean = false): String {
    val plain = text.map { if (it == '\n' && lines) it else if (it.isISOControl()) ' ' else it }.joinToString("").trim()
    return if (plain.length <= most) plain else plain.take(most - 1) + "…"
}

/**
 * Passes on what the zerohead on this computer says, on a connection of its own: it goes on while
 * the window shows another computer or is closed. Nothing is decided here and nobody is woken.
 */
@Composable
internal fun ListenToNotices(place: Place, desk: Desk, others: () -> List<Place>, show: (Place) -> Unit) = LaunchedEffect(place.id, desk) {
    val rpc = RpcClient { place.open() }
    val board = Board()
    fun go(to: Pressed?) {
        show(place)
        if (to != null) desk.pressed.value = to
        desk.system.open()
    }
    coroutineScope {
        // One local connection stays open even in the tray. A reconnect gets the current name again.
        if (place.here) launch {
            rpc.state.collectLatest { state ->
                if (state !is ConnectionState.Connected || !Levels(state.server.apiLevel).hasTimeZone) return@collectLatest
                val settings = Computer(rpc).settings
                desk.system.timeZones.distinctUntilChanged().collect { name ->
                    try {
                        settings.desktopTimeZone(name)
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        // Keep the last known zone until the next change or connection.
                    }
                }
            }
        }
        launch {
            rpc.events.collect { event ->
                if (event.name != "notice.posted") return@collect
                val notice = runCatching { WireJson.decodeFromJsonElement<NoticePosted>(event.data["notice"] as? JsonObject ?: event.data) }.getOrNull() ?: return@collect
                when (notice.kind) {
                    "alert" -> desk.system.alert(clip(notice.title, 200).ifEmpty { "zerohead" }, clip(notice.body, 600, lines = true)) { go(Pressed(safePath(notice.navigate))) }
                    "live" -> {
                        board.set(notice)
                        desk.say(board.words(), { go(it) })
                    }
                }
            }
        }
        launch {
            rpc.state.collectLatest { state ->
                when (state) {
                    is ConnectionState.Connected -> {
                        board.clear()
                        if (state.server.apiLevel < NOTICES_API_LEVEL) desk.say(BoardWords("zerohead is too old for notices", false, null), { go(it) })
                        else try {
                            Computer(rpc).change("notices.listen")
                            desk.say(board.words(), { go(it) })
                            val version = state.server.version
                            if (place.here && version != null && desk.system.followsUpdates) {
                                val install = Computer(rpc).install
                                val used = UsedServices(desk.settings)
                                fun now() = Clock.System.now().toEpochMilliseconds()
                                // Only once: to ask a Linux that was shut down meanwhile would start it.
                                for (other in others()) versionOf(other)?.let { used.saw(other.id, it, now()) }
                                while (true) {
                                    used.saw(place.id, version, now())
                                    val automatic = install.updates().mode == "auto"
                                    val oldest = used.oldestId(now()).orEmpty()
                                    // One that was shut down is in no list now, and its ID ends with its name.
                                    val name = others().firstOrNull { it.id == oldest }?.name ?: oldest.substringAfter('/')
                                    if (desk.system.service(version, automatic, used.oldest(now()) ?: version, name) && automatic) install.update()
                                    // A download can have been cut off, and the app can come out later than zerohead itself.
                                    delay(2.hours)
                                }
                            }
                        } catch (error: CancellationException) {
                            throw error
                        } catch (_: Exception) {
                            // The next connection asks again.
                        }
                    }
                    is ConnectionState.Waiting, is ConnectionState.Blocked -> desk.say(BoardWords("zerohead does not answer", false, null), { go(it) })
                    ConnectionState.Connecting -> Unit
                }
            }
        }
        rpc.run()
    }
}

/** What another zerohead on this computer runs, such as one in Linux on Windows. Null when it does not answer now. */
private suspend fun versionOf(place: Place): String? = coroutineScope {
    val rpc = RpcClient { place.open() }
    val running = launch { rpc.run() }
    try {
        withTimeoutOrNull(10.seconds) { rpc.state.filterIsInstance<ConnectionState.Connected>().first().server.version }
    } finally {
        running.cancel()
    }
}

/** `NoticesStatus`: whether this app gets the alerts. What the agents do now comes either way. */
@Serializable
internal data class NoticesStatus(val alerts: Boolean = true, val listening: Boolean = false)

internal class NoticesApi(private val computer: Computer) {
    suspend fun status(): NoticesStatus = WireJson.decodeFromJsonElement(computer.read("notices.status"))
    suspend fun setAlerts(on: Boolean): NoticesStatus = WireJson.decodeFromJsonElement(computer.change("notices.update") { put("alerts", on) })
    suspend fun test() {
        computer.change("notices.test")
    }
}
