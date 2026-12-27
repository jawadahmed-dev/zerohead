package app.zerohead.mobile.screens.team

import androidx.compose.runtime.*
import app.zerohead.mobile.data.*
import app.zerohead.mobile.model.AgentBotFile
import app.zerohead.mobile.model.AgentBotFiles
import app.zerohead.mobile.parts.*
import app.zerohead.mobile.rpc.ApiError
import app.zerohead.mobile.shell.Here

internal fun botFileState(state: String): String = when (state) {
    "saved" -> "Saved on the computer."
    "waiting" -> "Waiting to be saved on the computer."
    "changed" -> "Changed outside zerohead."
    "deleted" -> "Deleted outside zerohead."
    "unusable" -> "The file cannot be read."
    "too_large" -> "The file is too large to read."
    "unavailable" -> "The file is unavailable."
    else -> state
}

@Composable
internal fun BotFiles(here: Here, name: String, files: AgentBotFiles, readOnly: Boolean, changed: (String) -> Unit) {
    var reading by remember(files.agentId) { mutableStateOf<AgentBotFile?>(null) }
    var proposed by remember(files.agentId) { mutableStateOf(false) }
    for (file in files.files) {
        if (file.lookalikes.isNotEmpty()) Note("Other files with similar names: ${file.lookalikes.joinToString(", ")}.")
        file.problem?.let { Note(it) }
        if (file.long) Note("${file.path} is long. Its text is kept in full.")
        if (!readOnly && file.reviewId != null) {
            TextLink("Look at ${file.path}") { reading = file; proposed = false }
        }
        if (!readOnly && file.proposal != null) {
            TextLink("Review suggested change to ${file.path}") { reading = file; proposed = true }
        }
    }
    reading?.let { opened ->
        BotFileSheet(here, name, files, opened.path, proposed, { reading = null }) { answer ->
            reading = null
            changed(answer)
        }
    }
}

@Composable
private fun BotFileSheet(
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
    val use = review != null && (proposed || state == "deleted" || state == "changed" && file?.shortened == false &&
        (file.observed != null || file.diff != null))
    val restore = review != null && !proposed && (state == "deleted" || file?.observedHash != null)
    Sheet(title, close, large = true, busy = work.busy, error = work.error,
        out = { PlainButton(if (review == null) "Close" else "Not now", enabled = !work.busy, onClick = close) },
        main = {
            if (review != null) when {
                proposed -> {
                    PlainButton("Ignore", enabled = !work.busy) { decide("ignore") }
                    MainButton("Use it", enabled = !work.busy && use) { decide("use") }
                }
                state == "deleted" -> {
                    PlainButton("Leave it empty", enabled = !work.busy) { decide("use") }
                    MainButton("Put it back", enabled = !work.busy && restore) { decide("restore") }
                }
                use -> {
                    if (restore) PlainButton("Put it back", enabled = !work.busy) { decide("restore") }
                    MainButton("Use it", enabled = !work.busy) { decide("use") }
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
                Label("Saved text")
                Exact(file.approved)
                Label("Suggested text")
                Exact(file.proposal?.text.orEmpty())
                Note("$name uses the new text only after you say so.")
            }
            state == "deleted" -> {
                Note("The file is gone from the computer. $name keeps using the saved text until you decide.")
                Note("Put it back writes the saved text again. Leave it empty clears it from the next run on.")
                Exact(file.approved)
            }
            state == "unusable" || state == "too_large" -> {
                Note(file.problem ?: botFileState(state))
                Note("$name keeps using the saved text.")
                if (!restore) Note("zerohead cannot replace it. Move it away on the computer, then look again.")
                else Exact(file.approved)
            }
            file.shortened -> {
                Note("The change is too long to show here. Open $path on the computer before you decide.")
                if (restore) Exact(file.approved)
            }
            file.diff != null -> {
                Exact(file.diff)
                Note("− is what $name uses now, + is what the file holds. Put it back writes the saved text over the file.")
            }
            file.observed != null -> {
                Label("Saved text"); Exact(file.approved)
                Label("Text on the computer"); Exact(file.observed)
            }
            else -> Note("Look at the file on the computer before you decide.")
        }
    }
}
