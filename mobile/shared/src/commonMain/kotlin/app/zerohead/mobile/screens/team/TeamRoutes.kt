package app.zerohead.mobile.screens.team

import androidx.navigation.NavGraphBuilder
import androidx.navigation.toRoute
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.shell.screen
import kotlinx.serialization.Serializable

@Serializable data object TeamRoute
@Serializable data class AgentRoute(val id: String)
@Serializable data object NewAgentRoute
@Serializable data object MoveBotRoute

/** The team and one agent. An agent's own memory is `MemoryRoute(agent)`. */
fun NavGraphBuilder.teamScreens(here: Here) {
    screen<TeamRoute> { TeamScreen(here) }
    screen<AgentRoute> { AgentScreen(here, it.toRoute<AgentRoute>().id) }
    screen<NewAgentRoute> { NewAgentScreen(here) }
    screen<MoveBotRoute> { MoveBotScreen(here) }
}
