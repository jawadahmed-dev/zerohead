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
    screen<GraphRoute>("Graph") { GraphScreen(here) }
    screen<ViewsRoute>("Views") { ViewsScreen(here) }
    screen<ViewRoute>("Views") { ViewsScreen(here, it.toRoute<ViewRoute>().id) }
    screen<MediaRoute>("Media") { MediaScreen(here) }
    notHere<ProjectsRoute>(here, "Projects")
    notHere<RoutinesRoute>(here, "Routines")
    notHere<RoutineRoute>(here, "Routine", "Routines")
    notHere<ActivityRoute>(here, "Activity")
}
