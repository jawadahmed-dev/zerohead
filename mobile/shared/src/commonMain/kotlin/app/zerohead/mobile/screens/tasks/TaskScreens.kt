package app.zerohead.mobile.screens.tasks

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import app.zerohead.mobile.data.TaskChanges
import app.zerohead.mobile.data.rememberLive
import app.zerohead.mobile.data.tasks
import app.zerohead.mobile.parts.Screen
import app.zerohead.mobile.parts.live
import app.zerohead.mobile.screens.inbox.MarkInboxTarget
import app.zerohead.mobile.shell.Here

/** One task: a conversation, or the page of a todo of the owner himself. */
@Composable
fun TaskScreen(here: Here, id: String) {
    val task = rememberLive(here.computer, here.key("task/$id"), { TaskChanges.one(it, id) }) { here.api.tasks.get(id) }
    val shown = task.value
    MarkInboxTarget(here, task = id)
    LaunchedEffect(shown?.kind) {
        if (shown?.kind == "chat") {
            here.back()
            val agent = shown.assigneeAgentId ?: here.all.chatOf(id)?.agentId
            if (agent != null) here.openChat(id, here.all.nameOf(agent))
        }
    }
    val changed = { task.refresh(); here.all.tasks.refresh() }
    when (shown?.kind) {
        null, "chat" -> Screen(here.onBack) { live(task, "Loading task…", "task") {} }
        "personal" -> TodoPage(here, shown, changed)
        else -> TaskTalk(here, shown, changed)
    }
}
