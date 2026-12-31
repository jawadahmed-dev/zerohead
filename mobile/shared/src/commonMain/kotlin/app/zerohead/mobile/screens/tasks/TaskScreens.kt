package app.zerohead.mobile.screens.tasks

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import app.zerohead.mobile.data.TaskChanges
import app.zerohead.mobile.data.rememberLive
import app.zerohead.mobile.data.tasks
import app.zerohead.mobile.parts.Screen
import app.zerohead.mobile.parts.live
import app.zerohead.mobile.screens.inbox.MarkInboxTarget
import app.zerohead.mobile.shell.Here

/** A conversation has all of the phone and leaves room for its edges itself. */
private val OutsideTheBars = Modifier.statusBarsPadding().navigationBarsPadding().imePadding()

/** One task: a conversation, or the page of a todo of the owner himself. */
@Composable
fun TaskScreen(here: Here, id: String) {
    val task = rememberLive(here.computer, here.key("task/$id"), { TaskChanges.one(it, id) }) { here.api.tasks.get(id) }
    val shown = task.value
    if (shown != null) MarkInboxTarget(here, task = id, resultAt = shown.updatedAt.takeIf { shown.kind == "work" || shown.kind == "routine_run" })
    LaunchedEffect(shown?.kind) {
        if (shown?.kind == "chat") {
            here.back()
            val agent = shown.assigneeAgentId ?: here.all.chatOf(id)?.agentId
            if (agent != null) here.openChat(id, here.all.nameOf(agent))
        }
    }
    val changed = { task.refresh(); here.all.tasks.refresh() }
    when (shown?.kind) {
        null, "chat" -> Box(OutsideTheBars) { Screen(here.onBack) { live(task, "Loading task…", "task") {} } }
        "personal" -> Box(OutsideTheBars) { TodoPage(here, shown, changed) }
        else -> TaskTalk(here, shown, changed)
    }
}
