package app.zerohead.mobile.platform

/** Once per process, at the first frame with Today's data. Keep the two times on this device. */
class TrialNumbers(private val settings: SettingsStore, private val elapsed: () -> Long, private val memory: suspend () -> String) {
    private var measured = false

    fun ready() {
        if (measured) return
        measured = true
        val millis = elapsed().coerceAtLeast(0).toString()
        if (settings.get(FIRST) == null) settings.set(FIRST, millis)
        settings.set(LAST, millis)
    }

    suspend fun line(): String {
        fun time(key: String) = settings.get(key)?.let { "$it ms" } ?: "—"
        return "Today: first ${time(FIRST)}, latest ${time(LAST)}. App memory: ${memory()}."
    }

    private companion object {
        const val FIRST = "trial.first"
        const val LAST = "trial.last"
    }
}
