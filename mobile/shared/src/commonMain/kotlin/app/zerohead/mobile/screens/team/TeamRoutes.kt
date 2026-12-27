package app.zerohead.mobile.screens.team

import androidx.navigation.NavGraphBuilder
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.shell.notHere
import kotlinx.serialization.Serializable

@Serializable data object TeamRoute
@Serializable data class AgentRoute(val id: String)
@Serializable data object NewAgentRoute

/** The team and one agent. An agent's own memory is `MemoryRoute(agent)`. */
fun NavGraphBuilder.teamScreens(here: Here) {
    notHere<TeamRoute>(here, "Team")
    notHere<AgentRoute>(here, "Agent", "Team")
    notHere<NewAgentRoute>(here, "New agent", null)
}
