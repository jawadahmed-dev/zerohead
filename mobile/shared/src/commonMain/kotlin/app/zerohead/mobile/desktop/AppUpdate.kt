package app.zerohead.mobile.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberUpdatedState
import app.zerohead.mobile.platform.SettingsStore

sealed interface AppUpdate {
    data class Package(val version: String, val download: () -> Unit, val later: () -> Unit) : AppUpdate
    data class Ready(val restart: () -> Unit) : AppUpdate
    data class Service(val version: String) : AppUpdate

    /** The app cannot put it in place itself. */
    data class ByHand(val version: String, val why: Why, val download: () -> Unit, val later: () -> Unit) : AppUpdate

    enum class Why {
        /** This account may not change the folder the app is in. */
        FOLDER,

        /** The disk cannot swap two files in one step. */
        DISK,

        /** Not the app that the updater knows. */
        COPY,

        /** It was tried [UpdateAttempts.MOST] times. */
        FAILED,
    }
}

/**
 * How often a version was tried. Fetching it is no try yet, however often a slow line or the end of the app
 * cuts that off. A try counts before it is made, so a crash or a lost answer counts too. One that never
 * works is given up, until there is a newer one.
 */
class UpdateAttempts(private val store: SettingsStore) {
    private val offered = mutableSetOf<String>()
    private var last: Pair<String, Long>? = null

    fun begin(version: String, now: Long): Boolean {
        if (version in offered || dismissed(version) || gaveUp(version)) return false
        if ((tries(version) + listOfNotNull(last?.takeIf { it.first == version }?.second)).any { now - it in 0..<HOUR }) return false
        last = version to now
        return true
    }

    /** It is fetched, and whether it opens here is tried now. */
    fun count(version: String, now: Long) {
        val before = tries(version)
        if (before.isEmpty()) store.forget(ATTEMPTS)
        store.set("$ATTEMPTS.$version", (before + now).joinToString(","))
    }

    /** One more, and it is given up. */
    fun isLast(version: String): Boolean = tries(version).size == MOST - 1

    fun gaveUp(version: String): Boolean = tries(version).size >= MOST && !dismissed(version)

    /** It opened, and waits for the end of the app. */
    fun takeBack(version: String) = store.set("$ATTEMPTS.$version", tries(version).dropLast(1).joinToString(",").ifEmpty { null })

    fun offer(service: String, version: String): Boolean {
        offered.add(service)
        return !dismissed(version)
    }

    fun later(version: String) = store.set(LATER, version)
    private fun dismissed(version: String) = store.get(LATER) == version
    private fun tries(version: String) = store.get("$ATTEMPTS.$version").orEmpty().split(',').mapNotNull { it.toLongOrNull() }

    companion object {
        const val MOST = 3
        private const val ATTEMPTS = "zerohead.app_update_attempts"
        private const val LATER = "zerohead.app_update_later"
        private const val HOUR = 3_600_000L
    }
}

/**
 * The zerohead services on this computer that this app was used with, and what they last ran. With one in
 * Windows and one in Linux the app is never newer than the older of the two. One that was not seen for a
 * month is not waited for.
 */
class UsedServices(private val store: SettingsStore) {
    fun saw(id: String, version: String, now: Long) = write(read().filterNot { it.id == id } + Seen(id, version, now))

    /** The oldest, or null when a version is not one. */
    fun oldest(now: Long): String? = read().filter { now - it.at < MONTH }.minWithOrNull { one, two -> compareVersions(one.version, two.version) }?.version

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
