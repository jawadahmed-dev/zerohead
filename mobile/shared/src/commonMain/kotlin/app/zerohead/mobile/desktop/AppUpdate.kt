package app.zerohead.mobile.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberUpdatedState
import app.zerohead.mobile.platform.SettingsStore

sealed interface AppUpdate {
    data class Package(val version: String, val download: () -> Unit, val later: () -> Unit) : AppUpdate
    data class Ready(val restart: () -> Unit) : AppUpdate
    data class Service(val version: String) : AppUpdate
}

/** Count attempts before launching, so a crash or a lost answer counts too. */
class UpdateAttempts(private val store: SettingsStore) {
    private val offered = mutableSetOf<String>()

    fun begin(version: String, now: Long): Boolean {
        if (version in offered || dismissed(version)) return false
        val key = "$ATTEMPTS.$version"
        val recent = store.get(key).orEmpty().split(',').mapNotNull { it.toLongOrNull() }
            .filter { now - it < 24 * HOUR }
        if (recent.size >= 3 || recent.any { now - it < HOUR }) return false
        store.set(key, (recent + now).joinToString(","))
        return true
    }

    fun offer(service: String, version: String): Boolean {
        offered.add(service)
        return !dismissed(version)
    }

    fun later(version: String) = store.set(LATER, version)
    private fun dismissed(version: String) = store.get(LATER) == version

    private companion object {
        const val ATTEMPTS = "zerohead.app_update_attempts"
        const val LATER = "zerohead.app_update_later"
        const val HOUR = 3_600_000L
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
