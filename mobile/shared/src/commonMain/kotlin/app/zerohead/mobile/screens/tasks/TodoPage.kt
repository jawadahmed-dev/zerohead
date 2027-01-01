package app.zerohead.mobile.screens.tasks

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.data.TaskChanges
import app.zerohead.mobile.data.rememberLive
import app.zerohead.mobile.data.tasks
import app.zerohead.mobile.desktop.pasteFiles
import app.zerohead.mobile.desktop.rememberDraft
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.actorWords
import app.zerohead.mobile.lib.clockTime
import app.zerohead.mobile.lib.taskStatus
import app.zerohead.mobile.model.Task
import app.zerohead.mobile.parts.Actions
import app.zerohead.mobile.parts.Dock
import app.zerohead.mobile.parts.Label
import app.zerohead.mobile.parts.MarkdownText
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.OutlineButton
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.Raised
import app.zerohead.mobile.parts.Say
import app.zerohead.mobile.parts.Screen
import app.zerohead.mobile.parts.StateLine
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.Tone
import app.zerohead.mobile.parts.Trouble
import app.zerohead.mobile.parts.WriteBox
import app.zerohead.mobile.parts.live
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.shared.AddFilesButton
import app.zerohead.mobile.shared.AttachMedia
import app.zerohead.mobile.shared.DictateButton
import app.zerohead.mobile.shared.Gallery
import app.zerohead.mobile.shared.PickedFiles
import app.zerohead.mobile.shared.rememberFiles
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.theme.Zh

/** A todo of the owner himself. Nobody runs for it, so it is a page and no conversation. */
@Composable
internal fun TodoPage(here: Here, task: Task, changed: () -> Unit) {
    val id = task.id
    val api = here.api.tasks
    val comments = rememberLive(here.computer, here.key("comments/$id"), TaskChanges::comments) { api.comments(id) }
    val attachments = rememberLive(here.computer, here.key("task-files/$id"), { it.name.startsWith("attachment.") }) { api.attachments(id) }
    val all = here.all.tasks.value.orEmpty().filterNot { it.id == id } + task
    val work = rememberWork()
    val sending = rememberWork()
    val files = rememberFiles(here, "task-comment/$id")
    val draft = rememberDraft(here, "todo/$id")
    var text by draft
    val edit = rememberTaskEdit(id)
    var editing by rememberSaveable(id) { mutableStateOf(false) }
    val complete = rememberCompletion(here, task, all, work, changed)

    Screen(here.onBack, dock = {
        Dock {
            Trouble(sending.error)
            PickedFiles(files)
            WriteBox(text, { text = it }, "Write to this task", "Write a comment on this task", "Send",
                Modifier.pasteFiles(!sending.busy, files::select), busy = sending.busy || files.busy, actions = {
                    AddFilesButton(files, enabled = !sending.busy)
                    DictateButton(here, enabled = !sending.busy) { text = appendDictation(text, it) }
                }) {
                sending.run {
                    val _ = api.comment(id, text.trim(), files.ids)
                    draft.clear()
                    files.clear()
                    comments.refresh()
                    attachments.refresh()
                }
            }
        }
    }) {
        item {
            Note("Task ${task.number}")
            if (Zh.desk) Text(task.title, Modifier.padding(top = 2.dp).semantics { heading() }, Zh.type.ticketTitle) else Say(task.title)
            StateLine(Tone.NONE, taskStatus(task.status), listOfNotNull("You · Personal todo",
                here.all.projects.value.orEmpty().firstOrNull { it.id == task.projectId }?.name).joinToString(" · "))
            Actions(Modifier.padding(top = 10.dp)) {
                if (task.open) OutlineButton("Mark as done", enabled = !work.busy, icon = Lucide.Check) { complete() }
                else OutlineButton("Reopen", enabled = !work.busy) {
                    work.run {
                        val _ = api.setStatus(id, "todo")
                        changed()
                    }
                }
            }
            Trouble(work.error)
        }
        item {
            Column(Modifier.padding(top = 12.dp), Arrangement.spacedBy(10.dp)) {
                if (task.description.isNotBlank()) MarkdownText(task.description)
                Gallery(here, attachments.value.orEmpty().filter { it.commentId == null }.map { it.attachment }) { attachments.refresh() }
                AttachMedia(here, id) { attachments.refresh() }
            }
        }
        item { TaskRelations(here, task, all) }
        item {
            PlainButton("Details") { editing = !editing }
            if (editing) Raised { TaskEditor(here, task, all, edit, changed) }
        }
        if (comments.value.orEmpty().isNotEmpty()) item { Label("Comments") }
        live(comments, "Loading comments…") { written ->
            items(written, key = { "comment/${it.id}" }) { comment ->
                Column(Modifier.padding(vertical = 6.dp), Arrangement.spacedBy(6.dp)) {
                    Note("${actorWords(comment.author, here.all::nameOf)} · ${clockTime(comment.createdAt, here.all.now)}")
                    MarkdownText(comment.body)
                    Gallery(here, attachments.value.orEmpty().filter { it.commentId == comment.id }.map { it.attachment })
                }
            }
        }
    }
}
