package app.zerohead.mobile.screens.connectors

import androidx.navigation.NavGraphBuilder
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.shell.notHere
import kotlinx.serialization.Serializable

@Serializable data object ConnectorsRoute
@Serializable data class ConnectorRoute(val id: String)

fun NavGraphBuilder.connectorScreens(here: Here) {
    notHere<ConnectorsRoute>(here, "Connectors")
    notHere<ConnectorRoute>(here, "Connector", "Connectors")
}
