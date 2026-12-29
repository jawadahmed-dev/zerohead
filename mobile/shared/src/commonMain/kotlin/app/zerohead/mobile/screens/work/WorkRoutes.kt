package app.zerohead.mobile.screens.work

import androidx.navigation.NavGraphBuilder
import androidx.navigation.toRoute
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.shell.screen
import kotlinx.serialization.Serializable

@Serializable data object GraphRoute
@Serializable data object ViewsRoute
@Serializable data class ViewRoute(val id: String)
@Serializable data object MediaRoute
@Serializable data class ProjectsRoute(val show: String? = null)
@Serializable data object RoutinesRoute
@Serializable data class RoutineRoute(val id: String)
@Serializable data object ActivityRoute

/** What is under More about the work itself. */
fun NavGraphBuilder.workScreens(here: Here) {
    screen<GraphRoute> { GraphScreen(here) }
    screen<ViewsRoute> { ViewsScreen(here) }
    screen<ViewRoute> { ViewsScreen(here, it.toRoute<ViewRoute>().id) }
    screen<MediaRoute> { MediaScreen(here) }
    screen<ProjectsRoute> { ProjectsScreen(here, it.toRoute<ProjectsRoute>().show) }
    screen<RoutinesRoute> { RoutinesScreen(here) }
    screen<RoutineRoute> { RoutineScreen(here, it.toRoute<RoutineRoute>().id) }
    screen<ActivityRoute> { ActivityScreen(here) }
}
