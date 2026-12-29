package app.zerohead.mobile.theme

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.zerohead.mobile.platform.SettingsStore

enum class ThemeChoice { SYSTEM, LIGHT, DARK }

/** The two looks (`LOOKS` in `web/src/lib/theme.ts`). */
enum class LookChoice(val label: String, val says: String) {
    ASHFALL("Ashfall", "Charcoal, ash and an ember."),
    PHOTOCOPY("Photocopy", "Black, bone and one red."),
}

/**
 * The look, and light, dark or as the phone has it, kept on this phone under the names the web app keeps
 * them in the browser. They are read before the first frame.
 */
@Stable
class Appearance(private val store: SettingsStore) {
    var theme by mutableStateOf(
        when (store.get(THEME)) {
            "light" -> ThemeChoice.LIGHT
            "dark" -> ThemeChoice.DARK
            else -> ThemeChoice.SYSTEM
        },
    )
        private set

    fun chooseTheme(choice: ThemeChoice) {
        theme = choice
        store.set(THEME, choice.name.lowercase().takeIf { choice != ThemeChoice.SYSTEM })
    }

    var look by mutableStateOf(if (store.get(LOOK) == "photocopy") LookChoice.PHOTOCOPY else LookChoice.ASHFALL)
        private set

    fun chooseLook(choice: LookChoice) {
        look = choice
        store.set(LOOK, choice.name.lowercase().takeIf { choice != LookChoice.ASHFALL })
    }

    /** How the list of tasks is grouped: "state", "agent" or "flat". */
    var tasksGrouping by mutableStateOf(store.get(GROUPING)?.takeIf { it == "agent" || it == "flat" } ?: "state")
        private set

    fun groupTasks(by: String) {
        tasksGrouping = by
        store.set(GROUPING, by.takeIf { it != "state" })
    }

    fun dark(system: Boolean): Boolean = when (theme) {
        ThemeChoice.SYSTEM -> system
        ThemeChoice.DARK -> true
        ThemeChoice.LIGHT -> false
    }

    private companion object {
        const val THEME = "zerohead.theme"
        const val LOOK = "zerohead.design"
        const val GROUPING = "zerohead.tasks_grouping"
    }
}
