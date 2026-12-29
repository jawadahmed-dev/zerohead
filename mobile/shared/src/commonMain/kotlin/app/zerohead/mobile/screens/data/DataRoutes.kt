package app.zerohead.mobile.screens.data

import androidx.navigation.NavGraphBuilder
import app.zerohead.mobile.lib.SettingEntry
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.shell.screen
import kotlinx.serialization.Serializable

/** Over the open screen (`desktop/Over.kt`). */
@Serializable data object SaveRoute

/** What is left to do after setting up from a file. */
@Serializable data object ChecklistRoute

fun NavGraphBuilder.dataScreens(here: Here) {
    screen<ChecklistRoute> { ChecklistScreen(here) }
}

/** For the search in Settings. The web app has none of these, so they are not in `settingsIndex`. */
internal val yourDataIndex = listOf(
    SettingEntry("general", "your-data", "Save everything to a file", "backup export copy move new computer keep password"),
    SettingEntry("general", "your-data", "Set up from a saved file", "restore import backup open new computer"),
    SettingEntry("general", "your-data", "Remove zerohead from this computer", "uninstall delete companies quit"),
)
