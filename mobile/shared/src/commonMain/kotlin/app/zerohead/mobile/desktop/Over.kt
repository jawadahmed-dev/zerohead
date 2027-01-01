package app.zerohead.mobile.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.data.newKey
import app.zerohead.mobile.screens.chats.ChatRoute
import app.zerohead.mobile.screens.data.SaveRoute
import app.zerohead.mobile.screens.data.SaveScreen
import app.zerohead.mobile.screens.search.CaptureRoute
import app.zerohead.mobile.screens.search.CaptureScreen
import app.zerohead.mobile.screens.search.OperatorRoute
import app.zerohead.mobile.screens.search.OperatorScreen
import app.zerohead.mobile.screens.search.SearchRoute
import app.zerohead.mobile.screens.search.SearchScreen
import app.zerohead.mobile.screens.team.MoveBotRoute
import app.zerohead.mobile.screens.team.MoveBotScreen
import app.zerohead.mobile.screens.team.NewAgentRoute
import app.zerohead.mobile.screens.team.NewAgentScreen
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.shell.Section

/**
 * The screens that are only a dialog. On a phone each is a place of its own, and in a window they
 * stand over what is open, which stays as it was. **A new one goes in both functions.**
 */
@Stable
class Over internal constructor() {
    internal var route by mutableStateOf<Any?>(null)

    /** The chat the owner opened at the right of the window. It stays while the sections change. */
    internal var talk by mutableStateOf<Talk?>(null)

    /** There is room for it beside the list that is open. */
    internal var fits by mutableStateOf(false)

    /** The sections whose list is hidden, so that what is open in them has all the room. */
    internal val whole = mutableStateMapOf<Section, Boolean>()

    /** The chat that stands at the right because nothing of the section is open: [talk], or else the lead's. */
    internal var resting by mutableStateOf<String?>(null)

    /** How much of the window what is open at the right takes from the bar. */
    internal var taken by mutableStateOf(0.dp)

    /** The whole team is open over the bar. */
    internal var everybody by mutableStateOf(false)

    /** From which side the next screen at the right comes (`LocalWay`). */
    internal var way = 1

    /** Nothing stands at the right, and there is no place for it. */
    internal fun nothing() {
        fits = false
        resting = null
        taken = 0.dp
    }

    internal fun takes(route: Any): Boolean = route is SearchRoute || route is CaptureRoute || route is OperatorRoute || route is NewAgentRoute || route is SaveRoute || route is MoveBotRoute
}

/** A chat at the right of the window, and the one it was opened from. */
internal class Talk(val route: ChatRoute, val under: Talk? = null) {
    /** What it remembers is kept under this. */
    val id = newKey()
}

/** [inside] goes back by closing the dialog. */
@Composable
internal fun OverScreen(route: Any, inside: Here) = key(route) {
    when (route) {
        is SearchRoute -> SearchScreen(inside)
        is CaptureRoute -> CaptureScreen(inside)
        is OperatorRoute -> OperatorScreen(inside, route.text, route.submit)
        is NewAgentRoute -> NewAgentScreen(inside)
        is MoveBotRoute -> MoveBotScreen(inside)
        is SaveRoute -> SaveScreen(inside)
    }
}
