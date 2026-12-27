package app.zerohead.mobile.screens.settings

import androidx.navigation.NavGraphBuilder
import androidx.navigation.toRoute
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.shell.screen
import kotlinx.serialization.Serializable

/** [section] is the ID of a [SettingsSection]. */
@Serializable data class SettingsRoute(val section: String = "general", val card: String? = null)
@Serializable data object AgentToolsRoute

fun NavGraphBuilder.settingsScreens(here: Here) {
    screen<SettingsRoute>(null) {
        val route = it.toRoute<SettingsRoute>()
        SettingsScreen(here, route.section, route.card)
    }
    screen<AgentToolsRoute>(null) { AgentToolsScreen(here) }
}
