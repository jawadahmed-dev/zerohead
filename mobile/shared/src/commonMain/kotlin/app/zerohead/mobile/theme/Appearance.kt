package app.zerohead.mobile.theme

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.zerohead.mobile.platform.SettingsStore

enum class Design { CLASSIC, ALPINE }

enum class ThemeChoice { SYSTEM, LIGHT, DARK }

/** Chats or Workspace: which of the two the app opens with. */
enum class ViewChoice { CHATS, WORKSPACE }

/**
 * How the owner wants the app to look, kept on this phone under the names the web app keeps it in
 * the browser. It is read before the first frame.
 */
@Stable
class Appearance(private val store: SettingsStore) {
    var design by mutableStateOf(if (store.get(DESIGN) == "alpine") Design.ALPINE else Design.CLASSIC)
        private set
    var theme by mutableStateOf(
        when (store.get(THEME)) {
            "light" -> ThemeChoice.LIGHT
            "dark" -> ThemeChoice.DARK
            else -> ThemeChoice.SYSTEM
        },
    )
        private set
    var view by mutableStateOf(if (store.get(VIEW) == "chats") ViewChoice.CHATS else ViewChoice.WORKSPACE)
        private set

    fun chooseDesign(choice: Design) {
        design = choice
        store.set(DESIGN, "alpine".takeIf { choice == Design.ALPINE })
    }

    fun chooseTheme(choice: ThemeChoice) {
        theme = choice
        store.set(THEME, choice.name.lowercase().takeIf { choice != ThemeChoice.SYSTEM })
    }

    fun chooseView(choice: ViewChoice) {
        view = choice
        store.set(VIEW, "chats".takeIf { choice == ViewChoice.CHATS })
    }

    fun dark(system: Boolean): Boolean = when (theme) {
        ThemeChoice.SYSTEM -> system
        ThemeChoice.DARK -> true
        ThemeChoice.LIGHT -> false
    }

    private companion object {
        const val DESIGN = "zerohead.design"
        const val THEME = "zerohead.theme"
        const val VIEW = "zerohead.view"
    }
}
