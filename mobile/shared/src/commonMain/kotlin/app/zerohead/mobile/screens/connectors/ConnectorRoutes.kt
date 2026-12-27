package app.zerohead.mobile.screens.connectors

import androidx.navigation.NavGraphBuilder
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.shell.screen
import androidx.navigation.toRoute
import kotlinx.serialization.Serializable

@Serializable data object ConnectorsRoute
@Serializable data class ConnectorRoute(val id: String)

fun NavGraphBuilder.connectorScreens(here: Here) {
    screen<ConnectorsRoute>("Connectors") { ConnectorsScreen(here) }
    screen<ConnectorRoute>("Connectors") { ConnectorDetailScreen(here, it.toRoute<ConnectorRoute>().id) }
}
