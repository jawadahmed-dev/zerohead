package app.zerohead.mobile.screens.tasks

import androidx.navigation.NavGraphBuilder
import androidx.navigation.toRoute
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.shell.notHere
import app.zerohead.mobile.shell.screen
import kotlinx.serialization.Serializable

@Serializable data object TasksRoute
@Serializable data class TaskRoute(val id: String)

/** [title] and [assignee] are what the box on Home had. The second is an agent's ID, or as `Assignee.key`. */
@Serializable data class NewTaskRoute(val title: String = "", val assignee: String = "")
@Serializable data object RunsRoute
@Serializable data class RunRoute(val id: String)

/** Tasks, and the runs that work on them. */
fun NavGraphBuilder.taskScreens(here: Here) {
    screen<TasksRoute>("Tasks") { TasksScreen(here) }
    screen<TaskRoute>("Tasks") { TaskScreen(here, it.toRoute<TaskRoute>().id) }
    screen<NewTaskRoute>(null) { entry -> entry.toRoute<NewTaskRoute>().let { NewTaskScreen(here, it.title, it.assignee) } }
    notHere<RunsRoute>(here, "Runs", "Tasks")
    notHere<RunRoute>(here, "Run", "Tasks")
}
