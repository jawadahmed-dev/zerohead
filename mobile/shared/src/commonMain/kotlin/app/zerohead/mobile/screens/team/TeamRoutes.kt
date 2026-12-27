package app.zerohead.mobile.screens.team

import androidx.navigation.NavGraphBuilder
import androidx.navigation.toRoute
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.shell.screen
import kotlinx.serialization.Serializable

@Serializable data object TeamRoute
@Serializable data class AgentRoute(val id: String)
@Serializable data object NewAgentRoute

/** The team and one agent. An agent's own memory is `MemoryRoute(agent)`. */
fun NavGraphBuilder.teamScreens(here: Here) {
    screen<TeamRoute>("Team") { TeamScreen(here) }
    screen<AgentRoute>("Team") { AgentScreen(here, it.toRoute<AgentRoute>().id) }
    screen<NewAgentRoute>(null) { NewAgentScreen(here) }
}
