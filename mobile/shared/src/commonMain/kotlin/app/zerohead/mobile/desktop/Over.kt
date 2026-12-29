package app.zerohead.mobile.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.zerohead.mobile.screens.data.SaveRoute
import app.zerohead.mobile.screens.data.SaveScreen
import app.zerohead.mobile.screens.search.CaptureRoute
import app.zerohead.mobile.screens.search.CaptureScreen
import app.zerohead.mobile.screens.search.OperatorRoute
import app.zerohead.mobile.screens.search.OperatorScreen
import app.zerohead.mobile.screens.search.SearchRoute
import app.zerohead.mobile.screens.search.SearchScreen
import app.zerohead.mobile.screens.tasks.NewTaskRoute
import app.zerohead.mobile.screens.tasks.NewTaskScreen
import app.zerohead.mobile.screens.team.NewAgentRoute
import app.zerohead.mobile.screens.team.NewAgentScreen
import app.zerohead.mobile.shell.Here

/**
 * The screens that are only a dialog. On a phone each is a place of its own, and in a window they
 * stand over what is open, which stays as it was. **A new one goes in both functions.**
 */
@Stable
class Over internal constructor() {
    internal var route by mutableStateOf<Any?>(null)

    internal fun takes(route: Any): Boolean = route is SearchRoute || route is CaptureRoute || route is OperatorRoute || route is NewTaskRoute || route is NewAgentRoute || route is SaveRoute
}

/** [inside] goes back by closing the dialog. */
@Composable
internal fun OverScreen(route: Any, inside: Here) = key(route) {
    when (route) {
        is SearchRoute -> SearchScreen(inside)
        is CaptureRoute -> CaptureScreen(inside)
        is OperatorRoute -> OperatorScreen(inside, route.text, route.submit)
        is NewTaskRoute -> NewTaskScreen(inside, route.title, route.assignee, route.parent, route.project)
        is NewAgentRoute -> NewAgentScreen(inside)
        is SaveRoute -> SaveScreen(inside)
    }
}
