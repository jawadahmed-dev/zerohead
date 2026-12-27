package app.zerohead.mobile.screens.search

import androidx.navigation.NavGraphBuilder
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.shell.notHere
import kotlinx.serialization.Serializable

@Serializable data object SearchRoute
@Serializable data object CaptureRoute

/** Asks or plans with the operator. [text] is what was in the box already. */
@Serializable data class OperatorRoute(val text: String = "")

/** What the row at the top of a screen opens over it. */
fun NavGraphBuilder.searchScreens(here: Here) {
    notHere<SearchRoute>(here, "Search workspace", null)
    notHere<CaptureRoute>(here, "Quick capture", null)
    notHere<OperatorRoute>(here, "Ask or plan", null)
}
