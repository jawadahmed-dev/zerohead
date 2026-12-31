package app.zerohead.mobile.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import app.zerohead.mobile.platform.SettingsStore
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.seconds

sealed interface AppUpdate {
    data class Package(val version: String, val download: () -> Unit, val later: () -> Unit) : AppUpdate

    /** It is fetched and tried beside the app, which goes on meanwhile. */
    data class Preparing(val version: String) : AppUpdate

    /** It was tried beside this one and closes the app for a moment. [quiet] says that nobody is using the app right now. */
    data class Ready(val quiet: () -> Boolean = { false }, val restart: () -> Unit) : AppUpdate

    /** It did not open here. It is tried again, and after [UpdateAttempts.MOST] times it is [Why.FAILED]. */
    data class Again(val version: String) : AppUpdate
    data class Service(val version: String) : AppUpdate

    /** The app cannot put it in place itself. */
    data class ByHand(val version: String, val why: Why, val download: () -> Unit, val later: () -> Unit) : AppUpdate

    /** The disk did not take it, usually because it is full. No fault of the version, and it is tried again in a day. */
    data class NoRoom(val version: String, val later: () -> Unit) : AppUpdate

    /** It opened here, and could not be put in place after the app was closed. */
    data class NotPlaced(val version: String, val later: () -> Unit) : AppUpdate

    /** Another zerohead on this computer, [name], still runs [version], and the app waits for it. */
    data class HeldBack(val name: String, val version: String, val later: () -> Unit) : AppUpdate

    enum class Why {
        /** This account may not change the folder the app is in. */
        FOLDER,

        /** Nobody can change anything there, as on the disk image that the app came in. */
        READ_ONLY,

        /** The disk cannot swap two files in one step. */
        DISK,

        /** Not the app that the updater knows. */
        COPY,

        /** It was tried [UpdateAttempts.MOST] times. */
        FAILED,
    }
}

/**
 * How often a version of the app was tried. Fetching it is no try yet, however often a slow line or the end of
 * the app cuts that off. A try counts before it is made, so a crash or a lost answer counts too. One that
 * never works is given up, until there is a newer one.
 *
 * [begin] and [offer] ask about the zerohead that the app follows. Its version can be newer than the app that
 * there is for it, so what is counted is the app's.
 */
class UpdateAttempts(private val store: SettingsStore) {
    private val offered = mutableSetOf<String>()
    private var last: Pair<String, Long>? = null

    fun begin(version: String, now: Long): Boolean {
        if (version in offered || dismissed(version) || gaveUp(version)) return false
        if (store.get(NO_ROOM)?.toLongOrNull()?.let { now - it in 0..<DAY } == true) return false
        if ((counted().second + listOfNotNull(last?.takeIf { it.first == version }?.second)).any { now - it in 0..<HOUR }) return false
        last = version to now
        return true
    }

    /** It is fetched, and whether it opens here is tried now. */
    fun count(version: String, now: Long) {
        store.set(NO_ROOM, null)
        keep(version, tries(version) + now)
    }

    /** One more, and it is given up. */
    fun isLast(version: String): Boolean = tries(version).size == MOST - 1

    fun gaveUp(version: String): Boolean = tries(version).size >= MOST && !dismissed(version)

    /** It opened, and waits for the end of the app. */
    fun takeBack(version: String) = keep(version, tries(version).dropLast(1))

    /** What the helper has to know: the version that is given up, or that has one try left. */
    fun before(): String? {
        val (version, tries) = counted()
        return if (tries.size >= MOST) "skip=$version" else if (isLast(version)) "last=$version" else null
    }

    /** The disk was full. */
    fun noRoom(now: Long) = store.set(NO_ROOM, now.toString())

    /** [version] could not be put in place when the app ended. False when the [running] one is not older any more. */
    fun notPlaced(version: String, running: String, now: Long): Boolean {
        if (versionNumbers(version) == null || compareVersions(version, running) <= 0) return false
        count(version, now)
        return true
    }

    fun offer(service: String, version: String): Boolean {
        offered.add(service)
        return !dismissed(version)
    }

    fun later(version: String) = store.set(LATER, version)
    private fun dismissed(version: String) = store.get(LATER) == version
    private fun tries(version: String) = counted().takeIf { it.first == version }?.second.orEmpty()

    /** Only of one version. The next one starts afresh. */
    private fun counted(): Pair<String, List<Long>> {
        val words = store.get(ATTEMPTS).orEmpty().split(' ')
        return words[0] to words.getOrElse(1) { "" }.split(',').mapNotNull { it.toLongOrNull() }
    }

    private fun keep(version: String, tries: List<Long>) = store.set(ATTEMPTS, if (tries.isEmpty()) null else "$version ${tries.joinToString(",")}")

    companion object {
        const val MOST = 3
        private const val ATTEMPTS = "zerohead.app_update_attempts"
        private const val LATER = "zerohead.app_update_later"
        private const val NO_ROOM = "zerohead.app_update_no_room"
        private const val HOUR = 3_600_000L
        private const val DAY = 24 * HOUR
    }
}

/**
 * The zerohead services on this computer that this app was used with, and what they last ran. With one in
 * Windows and one in Linux the app is never newer than the older of the two. One that was not seen for a
 * month is not waited for.
 */
class UsedServices(private val store: SettingsStore) {
    fun saw(id: String, version: String, now: Long) = write(read().filterNot { it.id == id } + Seen(id, version, now))

    /** It was removed. */
    fun forget(id: String) = write(read().filterNot { it.id == id })

    /** The oldest, or null when there is none. */
    fun oldest(now: Long): String? = first(now)?.version

    /** The place it is in. */
    fun oldestId(now: Long): String? = first(now)?.id

    private fun first(now: Long) = read().filter { now - it.at < MONTH }.minWithOrNull { one, two -> compareVersions(one.version, two.version) }

    private class Seen(val id: String, val version: String, val at: Long)

    private fun read() = store.get(SEEN).orEmpty().lines().mapNotNull { line ->
        // An ID can have spaces, as the name of a Linux can.
        val words = line.split(' ', limit = 3)
        words.getOrNull(0)?.toLongOrNull()?.let { at -> words.getOrNull(2)?.let { Seen(it, words[1], at) } }
    }

    private fun write(all: List<Seen>) = store.set(SEEN, all.joinToString("\n") { "${it.at} ${it.version} ${it.id}" })

    private companion object {
        const val SEEN = "zerohead.services_seen"
        const val MONTH = 30 * 24 * 3_600_000L
    }
}

/** Three numbers, or null. */
fun versionNumbers(text: String): List<Int>? = text.split('.').takeIf { it.size == 3 }?.map { it.toIntOrNull() ?: return null }

/** What is no version counts as the oldest. */
fun compareVersions(one: String, two: String): Int {
    val left = versionNumbers(one).orEmpty()
    val right = versionNumbers(two).orEmpty()
    return left.zip(right).firstOrNull { it.first != it.second }?.let { it.first.compareTo(it.second) } ?: left.size.compareTo(right.size)
}

/** Puts a new app in place by itself, in a pause and only when nothing is lost by it. */
@Composable
internal fun RestartInAPause(desk: Desk) {
    val update = desk.system.appUpdate as? AppUpdate.Ready ?: return
    LaunchedEffect(update) {
        while (true) {
            if (desk.canRestart && update.quiet()) update.restart()
            delay(1.seconds)
        }
    }
}

/** Recheck at the press too, even if the button hasn't redrawn since a recording began. */
@Composable
internal fun HoldRestart(whileBusy: () -> Boolean) {
    val desk = LocalDesk.current ?: return
    val busy = rememberUpdatedState(whileBusy)
    DisposableEffect(desk) {
        val test = { busy.value() }
        desk.holds.add(test)
        onDispose { desk.holds.remove(test) }
    }
}
