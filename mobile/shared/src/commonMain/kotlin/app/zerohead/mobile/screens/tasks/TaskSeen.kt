package app.zerohead.mobile.screens.tasks

import app.zerohead.mobile.platform.SettingsStore
import kotlinx.serialization.json.Json

/** Where each task was read to, so that one that is opened again stands where new things begin. Only IDs and times. */
internal class TaskSeen(private val settings: SettingsStore) {
    private fun all(): Map<String, Long> = settings.get(NAME)?.let { runCatching { Json.decodeFromString<Map<String, Long>>(it) }.getOrNull() }.orEmpty()

    fun of(task: String): Long? = all()[task]

    fun set(task: String, at: Long) {
        val before = all()
        if ((before[task] ?: 0) >= at) return
        // The one that was read last stands last, so the oldest go first.
        val next = (before - task).entries.toList().takeLast(MOST - 1).associate { it.key to it.value } + (task to at)
        settings.set(NAME, Json.encodeToString(next))
    }

    companion object {
        const val NAME = "zerohead.task_seen"
        private const val MOST = 300
    }
}
