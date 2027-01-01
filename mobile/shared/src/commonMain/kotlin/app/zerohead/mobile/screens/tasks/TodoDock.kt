package app.zerohead.mobile.screens.tasks

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.data.NewTask
import app.zerohead.mobile.data.tasks
import app.zerohead.mobile.data.words
import app.zerohead.mobile.desktop.dropFiles
import app.zerohead.mobile.desktop.pasteFiles
import app.zerohead.mobile.desktop.rememberDraft
import app.zerohead.mobile.model.Task
import app.zerohead.mobile.parts.Beside
import app.zerohead.mobile.parts.Dock
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.TextLink
import app.zerohead.mobile.parts.Trouble
import app.zerohead.mobile.parts.WriteBox
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.screens.home.largeLetters
import app.zerohead.mobile.shared.AddFilesButton
import app.zerohead.mobile.shared.DictateButton
import app.zerohead.mobile.shared.PickedFiles
import app.zerohead.mobile.shared.rememberFiles
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.theme.Zh

/**
 * The box under Tasks: a todo for the owner himself, which never runs an agent. An agent's task is
 * started in its chat and nowhere else (`plan/63` §3a, [CreateTaskSheet]).
 */
@Composable
internal fun TodoDock(here: Here) {
    val files = rememberFiles(here, "new-todo")
    val words = rememberDraft(here, "new-todo")
    var draft by words
    var made by remember { mutableStateOf<Task?>(null) }
    val work = rememberWork { it.words("Could not add this todo.") }
    Dock {
        Trouble(work.error, Modifier.padding(start = 4.dp, end = 4.dp, bottom = 6.dp))
        made?.let { todo ->
            Beside(Modifier.padding(horizontal = 4.dp)) {
                Note("Personal todo #${todo.number} created.", Modifier.semantics { liveRegion = LiveRegionMode.Polite }, Zh.colors.textSecondary)
                TextLink("Open") { here.go(TaskRoute(todo.id)) }
            }
        }
        PickedFiles(files)
        WriteBox(
            draft, {
                draft = it
                made = null
                work.error = null
            },
            "Add a todo for yourself", if (!Zh.desk && largeLetters) "Add a todo" else "Add a todo for yourself", "Add todo",
            Modifier.pasteFiles(!work.busy, files::select).dropFiles(!work.busy, onFile = files::select),
            busy = work.busy || files.busy, enterSends = true, actions = {
                AddFilesButton(files, enabled = !work.busy)
                DictateButton(here, enabled = !work.busy) { draft = appendDictation(draft, it) }
            },
        ) {
            work.run {
                made = here.api.tasks.create(NewTask(draft.trim(), personal = true, files = files.ids))
                files.clear()
                words.clear()
                here.all.tasks.refresh()
            }
        }
    }
}
