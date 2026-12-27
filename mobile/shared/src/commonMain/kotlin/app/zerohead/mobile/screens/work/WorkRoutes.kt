package app.zerohead.mobile.screens.work

import androidx.navigation.NavGraphBuilder
import androidx.navigation.toRoute
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.shell.notHere
import app.zerohead.mobile.shell.screen
import kotlinx.serialization.Serializable

@Serializable data object GraphRoute
@Serializable data object ViewsRoute
@Serializable data class ViewRoute(val id: String)
@Serializable data object MediaRoute
@Serializable data object ProjectsRoute
@Serializable data object RoutinesRoute
@Serializable data class RoutineRoute(val id: String)
@Serializable data object ActivityRoute

/** What is under More about the work itself. */
fun NavGraphBuilder.workScreens(here: Here) {
    notHere<GraphRoute>(here, "Graph")
    notHere<ViewsRoute>(here, "Views")
    notHere<ViewRoute>(here, "View", "Views")
    notHere<MediaRoute>(here, "Media")
    screen<ProjectsRoute>("Projects") { ProjectsScreen(here) }
    screen<RoutinesRoute>("Routines") { RoutinesScreen(here) }
    screen<RoutineRoute>("Routines") { RoutineScreen(here, it.toRoute<RoutineRoute>().id) }
    screen<ActivityRoute>("Activity") { ActivityScreen(here) }
}
