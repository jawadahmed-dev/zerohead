package app.zerohead.mobile.screens.search

import androidx.navigation.NavGraphBuilder
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.shell.screen
import androidx.navigation.toRoute
import kotlinx.serialization.Serializable

@Serializable data object SearchRoute
@Serializable data object CaptureRoute

/** Asks or plans with the operator. [text] is what was in the box already. */
@Serializable data class OperatorRoute(val text: String = "")

/** What the row at the top of a screen opens over it. */
fun NavGraphBuilder.searchScreens(here: Here) {
    screen<SearchRoute>(null) { SearchScreen(here) }
    screen<CaptureRoute>(null) { CaptureScreen(here) }
    screen<OperatorRoute>(null) { OperatorScreen(here, it.toRoute<OperatorRoute>().text) }
}
