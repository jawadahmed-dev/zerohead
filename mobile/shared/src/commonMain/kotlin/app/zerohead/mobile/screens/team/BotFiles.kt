package app.zerohead.mobile.screens.team

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.data.*
import app.zerohead.mobile.lib.*
import app.zerohead.mobile.model.AgentBotFile
import app.zerohead.mobile.model.AgentBotFiles
import app.zerohead.mobile.parts.*
import app.zerohead.mobile.rpc.ApiError
import app.zerohead.mobile.shared.Reading
import app.zerohead.mobile.shared.RestOfFile
import app.zerohead.mobile.shared.WholeChange
import app.zerohead.mobile.shell.Here

/** The files that wait for the owner, over everything else of the agent. */
@Composable
internal fun FileQuestions(here: Here, name: String, files: AgentBotFiles, changed: (String) -> Unit) {
    val questions = fileQuestions(files)
    if (questions.isNotEmpty()) Raised(Modifier.padding(top = 12.dp)) {
        Text(name + questionWords(questions))
        Note(untilDecided(name, questions))
        BotFiles(here, name, files, readOnly = false, changed)
    }
}

@Composable
internal fun BotFiles(here: Here, name: String, files: AgentBotFiles, readOnly: Boolean, changed: (String) -> Unit) {
    var reading by remember(files.agentId) { mutableStateOf<AgentBotFile?>(null) }
    var proposed by remember(files.agentId) { mutableStateOf(false) }
    for (file in files.files) {
        if (!readOnly && file.reviewId != null) {
            OutlineButton("Look at ${file.path}") { reading = file; proposed = false }
        }
        if (!readOnly && file.proposal != null) {
            OutlineButton("Look at the change to ${file.path}") { reading = file; proposed = true }
        }
    }
    reading?.let { opened ->
        AgentFileSheet(here, name, files, opened.path, proposed, { reading = null }) { answer ->
            reading = null
            changed(answer)
        }
    }
}

/** One question about a file. **Use it** is there once all of the change was read. */
@Composable
internal fun AgentFileSheet(
    here: Here, name: String, initial: AgentBotFiles, path: String, proposed: Boolean,
    close: () -> Unit, changed: (String) -> Unit,
) {
    var shown by remember { mutableStateOf(initial) }
    var refreshed by remember { mutableStateOf(false) }
    val work = rememberWork()
    val file = shown.files.find { it.path == path }
    val review = if (proposed) file?.proposal?.reviewId else file?.reviewId
    val state = if (proposed) "suggested" else file?.state
    val title = when (state) {
        "suggested" -> "$name suggests a change to $path"
        "deleted" -> "$name's $path was deleted"
        "unusable", "too_large" -> "$name's $path cannot be read"
        else -> "$name's $path was changed"
    }
    suspend fun lookAgain() {
        shown = here.api.agents.files(shown.agentId)
        refreshed = true
    }
    fun decide(decision: String) {
        if (review == null) return
        work.run {
            try {
                here.api.agents.resolveFile(shown.agentId, shown.revision, review, file?.observedHash?.takeUnless { proposed }, decision)
                changed(when {
                    decision == "ignore" -> "The suggestion for $path is gone. Nothing changed."
                    decision == "restore" -> "The saved text is back in $path."
                    state == "deleted" -> "$path is empty now."
                    else -> "$name uses the new $path from its next run on."
                })
            } catch (error: ApiError) {
                if (error.code == "conflict") lookAgain() else throw error
            }
        }
    }
    val change = remember(file, proposed) {
        when {
            file == null -> null
            proposed -> file.proposal?.let { textDiff(file.approved, it.text) }
            state == "changed" -> file.diff ?: file.observed?.let { textDiff(file.approved, it) }
            else -> null
        }
    }
    val read = remember(change) { change?.let { Reading(it) } }
    val use = review != null && read != null
    val restore = review != null && !proposed && (state == "deleted" || file?.observedHash != null)
    Sheet(title, close, if (path == SOUL_FILE) "$name's instructions, read in every run." else "What $name always remembers, read in every run.", large = true, busy = work.busy, error = work.error,
        out = { PlainButton(if (review == null) "Close" else "Not now", enabled = !work.busy, onClick = close) },
        main = {
            if (review != null) when {
                proposed -> {
                    PlainButton("Ignore", enabled = !work.busy) { decide("ignore") }
                    MainButton("Use it", enabled = !work.busy && read?.done == true) { decide("use") }
                }
                state == "deleted" -> {
                    PlainButton("Leave it empty", enabled = !work.busy) { decide("use") }
                    MainButton("Put it back", enabled = !work.busy && restore) { decide("restore") }
                }
                use -> {
                    if (restore) PlainButton("Put it back", enabled = !work.busy) { decide("restore") }
                    MainButton("Use it", enabled = !work.busy && read?.done == true) { decide("use") }
                }
                restore -> OutlineButton("Put it back", enabled = !work.busy) { decide("restore") }
                else -> OutlineButton("Look again", enabled = !work.busy) { work.run { lookAgain() } }
            }
        },
    ) {
        if (refreshed) Note("This changed in the meantime. Here is how it is now.")
        when {
            review == null || file == null -> Note("Nothing about $path waits for you any more. Your answer changed nothing.")
            proposed -> {
                file.proposal?.message?.takeIf(String::isNotBlank)?.let { Facts(listOf(Fact("Why", it, long = true))) }
                read?.let { WholeChange(it, Modifier.padding(top = 10.dp)) }
                Note("− is taken out, + is added. $name uses the new text only after you say so.")
            }
            state == "deleted" -> {
                Note("The file is gone from the computer. $name keeps using the saved text until you decide.")
                Note("Put it back writes the saved text again. Leave it empty means $name has no ${if (path == SOUL_FILE) "instructions" else "notes"} from its next run on.")
                Exact(file.approved)
            }
            state == "unusable" || state == "too_large" -> {
                Note(unusableWords(file))
                Note("$name keeps using the saved text.")
                if (!restore) Note("zerohead cannot replace it. Move it away on the computer, then look again.")
                else Exact(file.approved)
            }
            read != null -> {
                WholeChange(read, Modifier.padding(top = 10.dp))
                Note("− is what $name uses now, + is what the file holds. Put it back writes the saved text over the file.")
            }
            else -> RestOfFile(file.observedHash) { shown = here.api.agents.files(shown.agentId, path) }
        }
    }
}
