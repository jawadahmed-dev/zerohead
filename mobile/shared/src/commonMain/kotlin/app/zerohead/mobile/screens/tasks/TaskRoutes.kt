package app.zerohead.mobile.screens.tasks

import androidx.navigation.NavGraphBuilder
import androidx.navigation.toRoute
import app.zerohead.mobile.shell.Here

import app.zerohead.mobile.shell.screen
import kotlinx.serialization.Serializable

@Serializable data object TasksRoute
@Serializable data class TaskRoute(val id: String)

/** On a phone. In a window the week is a page of Tasks. */
@Serializable data object WeekRoute

@Serializable data object RunsRoute
@Serializable data class RunRoute(val id: String, val raw: Boolean = false)

/** Tasks, and the runs that work on them. */
fun NavGraphBuilder.taskScreens(here: Here) {
    screen<TasksRoute> { TasksScreen(here) }
    screen<WeekRoute> { WeekView(here) { WeekTitle() } }
    screen<TaskRoute>(whole = true) { TaskScreen(here, it.toRoute<TaskRoute>().id) }
    screen<RunsRoute> { RunsScreen(here) }
    screen<RunRoute> { it.toRoute<RunRoute>().let { route -> RunScreen(here, route.id, route.raw) } }
}
