package app.zerohead.mobile.screens.data

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.zerohead.mobile.data.Computer
import app.zerohead.mobile.data.YourDataApi
import app.zerohead.mobile.data.YourDataChanges
import app.zerohead.mobile.data.words
import app.zerohead.mobile.data.yourData
import app.zerohead.mobile.desktop.LocalDesk
import app.zerohead.mobile.desktop.LocalPlaces
import app.zerohead.mobile.model.BackupStatus
import app.zerohead.mobile.rpc.ApiError
import app.zerohead.mobile.rpc.ConnectionState
import app.zerohead.mobile.rpc.LostError
import app.zerohead.mobile.shell.Section
import app.zerohead.mobile.shell.Sections
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** What goes on with somebody's data, for the whole window. It stays when a dialog or a screen is closed. */
@Stable
internal class DataDesk(val computer: ThisComputer) {
    private val places = androidx.compose.runtime.mutableStateMapOf<String, PlaceData>()
    val busy: Boolean get() = removal != null || places.values.any { it.saving?.going == true || it.settingUp?.going == true }

    fun of(place: String): PlaceData = places.getOrPut(place) { PlaceData() }

    /** The account's part. Null while there are no accounts. */
    var account by mutableStateOf<DataAccount?>(null)

    var removal by mutableStateOf<Removal?>(null)
}

/** The same for one zerohead. */
@Stable
internal class PlaceData {
    private var newest by mutableStateOf<Saving?>(null)
    private var finished by mutableStateOf<Saving?>(null)

    /** The save that goes on, or the last one since the app was opened. */
    var saving: Saving?
        get() = newest
        set(next) {
            // One that fails or is given up takes nothing from the file that is there.
            newest?.takeIf { it.done }?.let { finished = it }
            newest = next
        }

    /**
     * The last one that was finished since the app was opened. The app stays open in the tray for weeks,
     * so this is never called everything without a look at [Saving.savedAt] and at what was done since.
     */
    val saved: Saving? get() = newest?.takeIf { it.done } ?: finished

    var settingUp by mutableStateOf<SettingUp?>(null)
}

private const val WAITING = "waiting_for_runs"
private val SAVES = setOf(WAITING, "copying", "checking")
private val SETS_UP = setOf("restoring", "restart_needed")

private fun failed(why: String) = BackupStatus("failed", message = why)

/** The one before may still be stopping. */
internal suspend fun <T> whenFree(ask: suspend () -> T): T {
    repeat(20) {
        try {
            return ask()
        } catch (error: ApiError) {
            if ("already in progress" !in error.message.orEmpty()) throw error
            delay(500.milliseconds)
        }
    }
    return ask()
}

/** Asks [once] after every event about a file, and every two seconds, because an event can be missed. */
private suspend fun follow(computer: Computer, going: () -> Boolean, lost: (Boolean) -> Unit, once: suspend () -> Unit) = coroutineScope {
    val wake = Channel<Unit>(Channel.CONFLATED)
    val listener = launch {
        launch { computer.rpc.events.collect { if (YourDataChanges.status(it) != null) wake.trySend(Unit) } }
        computer.rpc.state.collect { lost(it !is ConnectionState.Connected) }
    }
    while (going()) {
        withTimeoutOrNull(2.seconds) { wake.receive() }
        try {
            once()
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            // It cannot be reached, or it is busy with the file. The next time says more.
        }
    }
    listener.cancel()
}

/**
 * One save to a file. The computer does it, so it goes on without this app, and all this does is
 * follow it. What was not said to be finished is never shown as if it were.
 */
@Stable
internal class Saving(
    /** Null for one that somebody else started, or this app before it was opened again. */
    val file: ChosenFile?,
    private var password: String? = null,
    first: BackupStatus = BackupStatus(WAITING),
) {
    var status by mutableStateOf(first)
        private set

    /** The connection is gone for now. The computer goes on. */
    var lost by mutableStateOf(false)
        private set

    val going: Boolean get() = status.phase in SAVES
    val waits: Boolean get() = status.phase == WAITING
    val done: Boolean get() = status.phase == "done"

    /** Why there is no file. Null while it goes on and when it is done. */
    val problem: String? get() = when {
        going || done -> null
        status.phase == "cancelled" -> "You stopped it. Nothing was saved."
        "Nothing was saved" in status.message || "nothing was saved" in status.message -> status.message
        else -> "${status.message.ifBlank { "It did not work." }} Nothing was saved."
    }

    /** Only while it waits, and only the app that has the password can start it again. */
    val mayStopWork: Boolean get() = waits && password != null

    /** The start was sent and nobody said yes, so the last save could be one from before. */
    private var unsure = false
    private var before: String? = null

    /** Goes up when a new one is started, so that an answer about the one before is not taken for it. */
    private var turn = 0
    private var startsOver = false
    private var since: TimeMark? = null
    private var from = 0L
    private var changed = Clock.System.now()

    /** When it was finished: what the file says about itself, or when this app heard of it. */
    val savedAt: Instant get() = status.report?.date?.let { runCatching { Instant.parse(it) }.getOrNull() } ?: changed

    /** Fails when the computer said no. Then nothing was started. */
    suspend fun begin(api: YourDataApi, stopWork: Boolean) {
        val target = checkNotNull(file)
        val word = checkNotNull(password)
        before = try {
            api.status().report?.date
        } catch (_: ApiError) {
            null
        }
        turn++
        try {
            show(whenFree { api.save(target.path, word, stopWork) })
        } catch (error: LostError) {
            if (!error.mayBeSaved) throw error
            unsure = true
            status = BackupStatus(WAITING)
        }
    }

    /** Ends the work that is waited for and saves at once: the computer has no other way than to start over. */
    suspend fun stopWork(api: YourDataApi) {
        turn++
        startsOver = true
        try {
            api.cancel()
            var now = api.status()
            while (now.phase in SAVES) {
                delay(300.milliseconds)
                now = api.status()
            }
            if (now.phase == "cancelled") begin(api, stopWork = true) else take(now, turn)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            status = failed("The work was not stopped and nothing was saved. ${error.words()}")
        } finally {
            startsOver = false
        }
    }

    suspend fun watch(computer: Computer) = follow(computer, { going }, { lost = it }) {
        val mine = turn
        if (!startsOver) take(computer.yourData.status(), mine)
    }

    private fun take(next: BackupStatus, mine: Int) {
        if (mine != turn) return
        if (next.phase in SAVES) unsure = false
        when {
            next.phase == "idle" || next.phase == "planning" -> status = failed(if (unsure) "zerohead did not start. Nothing was saved. Try again." else "zerohead stopped before the file was finished. Nothing was saved. Try again.")
            unsure && next.phase == "done" && next.report?.date == before -> status = failed("zerohead did not start. Nothing was saved. Try again.")
            else -> show(next)
        }
        if (!going) password = null
    }

    private fun show(next: BackupStatus) {
        // The files are counted first, and how long that took says nothing about the rest.
        val counted = status.totalBytes == 0L && next.totalBytes > 0
        if (next.phase != status.phase || counted) {
            since = TimeSource.Monotonic.markNow()
            changed = Clock.System.now()
            from = next.bytes
        }
        status = next
        if (!waits) password = null
    }

    /** How long this step still takes, once enough of it is done to know. */
    val left: Duration? get() {
        val gone = since?.elapsedNow() ?: return null
        val made = status.bytes - from
        if (gone < 4.seconds || made <= 0 || status.totalBytes <= status.bytes) return null
        return gone * ((status.totalBytes - status.bytes).toDouble() / made)
    }

    companion object {
        /** One that goes on already, or null. */
        fun found(status: BackupStatus): Saving? = if (status.phase in SAVES) Saving(null, first = status) else null
    }
}

/** Setting this computer up from a file. zerohead starts again in the middle of it. */
@Stable
internal class SettingUp(first: BackupStatus = BackupStatus("restoring")) {
    var status by mutableStateOf(first)
        private set

    var lost by mutableStateOf(false)
        private set

    val going: Boolean get() = status.phase in SETS_UP
    val restarts: Boolean get() = status.phase == "restart_needed"
    val done: Boolean get() = status.phase == "done"
    val problem: String? get() = when {
        going || done -> null
        status.phase == "cancelled" -> "You stopped it. This computer is as it was."
        else -> status.message.ifBlank { "It did not work. This computer is as it was." }
    }

    /** Fails when the computer said no. Then nothing was changed. */
    suspend fun begin(api: YourDataApi, file: ChosenFile, password: String, replace: Boolean) {
        try {
            status = whenFree { api.setUp(file.path, password, replace) }
        } catch (error: LostError) {
            if (!error.mayBeSaved) throw error
        }
    }

    suspend fun watch(computer: Computer) = follow(computer, { going }, { lost = it }) {
        val next = computer.yourData.status()
        // After its new start zerohead knows of no job any more, and its list says how it went.
        status = if (next.phase in SETS_UP || next.phase == "failed" || next.phase == "cancelled") next else {
            val list = computer.yourData.checklist()
            when {
                list.problem != null -> failed("Setting up did not finish. What was here before is back in its place.")
                list.computer.isNotEmpty() -> BackupStatus("done")
                else -> failed("zerohead did not start with it. This computer is as it was. Try again.")
            }
        }
    }

    companion object {
        fun found(status: BackupStatus): SettingUp? = if (status.phase in SETS_UP) SettingUp(status) else null
    }
}

/** What to do with zerohead on this computer, and what became of it. */
@Stable
internal class Removal(
    /** The `id` of the place it is about. */
    val place: String,
    /** The system removes the app itself after this. */
    val bySystem: Boolean,
    /** It was removed before this app was opened, and only what was left is shown once more. */
    val again: Boolean = false,
) {
    enum class Step { ASK, SURE, ACCOUNT, WORKING, DONE }

    var step by mutableStateOf(Step.ASK)

    /** The folder with the companies, as the person is shown it. Only this one may be deleted. */
    var home by mutableStateOf<String?>(null)

    /** The companies too. Never ticked for anybody. */
    var data by mutableStateOf(false)
    var problem by mutableStateOf<String?>(null)
    var result by mutableStateOf<Removed?>(null)

    /** The account could not be told, and still names this computer. */
    var accountLeft by mutableStateOf<String?>(null)

    /** That part is over, so a second try does not do it again. */
    var accountDone = false

    /** Whoever waits for the end is told once whether it was removed. */
    val waiting = mutableListOf<(Boolean) -> Unit>()

    fun end(removed: Boolean) {
        waiting.toList().also { waiting.clear() }.forEach { it(removed) }
    }
}

/** Follows what goes on for the zerohead in the window, also while no dialog about it is open. */
@Composable
internal fun FollowData(computer: Computer, sections: Sections, inCompany: Boolean) {
    val data = LocalDesk.current?.data ?: return
    val mine = data.of(LocalPlaces.current?.now?.id ?: return)
    val saving = mine.saving
    LaunchedEffect(saving, saving?.going) { saving?.watch(computer) }
    // Its first company can be here before anybody knows that setting up is over.
    val setting = mine.settingUp
    LaunchedEffect(setting, setting?.going) { setting?.watch(computer) }
    val open = inCompany && setting?.done == true
    LaunchedEffect(open) {
        if (!open) return@LaunchedEffect
        sections.start(Section.SETTINGS, ChecklistRoute)
        mine.settingUp = null
    }
}
