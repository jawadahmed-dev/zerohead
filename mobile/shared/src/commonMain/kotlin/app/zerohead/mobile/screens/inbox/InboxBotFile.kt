package app.zerohead.mobile.screens.inbox

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import app.zerohead.mobile.data.inbox
import app.zerohead.mobile.data.rememberLive
import app.zerohead.mobile.lib.FileQuestionKind
import app.zerohead.mobile.lib.fileQuestion
import app.zerohead.mobile.lib.text
import app.zerohead.mobile.lib.textDiff
import app.zerohead.mobile.model.InboxItem
import app.zerohead.mobile.parts.Actions
import app.zerohead.mobile.parts.Loaded
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.OutlineButton
import app.zerohead.mobile.parts.Trouble
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.rpc.ApiError
import app.zerohead.mobile.shared.Reading
import app.zerohead.mobile.shared.RestOfFile
import app.zerohead.mobile.shared.WholeChange
import app.zerohead.mobile.shell.Here
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

@Composable
internal fun InboxBotFile(here: Here, item: InboxItem) {
    val agent = item.agentId ?: return
    val question = fileQuestion(item) ?: return
    val path = question.path
    val live = rememberLive(here.computer, here.key("bot-files/inbox/$agent"), { it.name == "bot_files.changed" }) {
        here.api.inbox.botFiles(agent)
    }
    var saved by remember(item.id) { mutableStateOf<String?>(null) }
    val work = rememberWork()
    if (saved != null) {
        Note(checkNotNull(saved))
    } else Loaded(live, "Loading agent file…") { first ->
        // The file alone with all it holds, when it was too long to come with the other one.
        var alone by remember(first) { mutableStateOf<JsonObject?>(null) }
        val view = alone ?: first
        val file = (view["files"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().firstOrNull { it.text("path") == path }
        val proposal = file?.get("proposal") as? JsonObject
        val suggested = question.kind == FileQuestionKind.SUGGESTED
        val review = if (suggested) proposal?.text("review_id") else file?.text("review_id")
        val revision = view.text("revision")?.toLongOrNull()
        if (file == null || review == null || revision == null) {
            Note("Nothing about $path waits for you any more.")
        } else {
            val name = here.all.nameOf(agent)
            val before = file.text("approved").orEmpty()
            val observed = file.text("observed_hash").takeUnless { suggested }
            val state = file.text("state")
            val incoming = if (suggested) proposal?.text("text") else file.text("observed")
            val deleted = !suggested && state == "deleted"
            val unreadable = !suggested && state in listOf("unusable", "too_large", "unavailable")
            val change = remember(file, suggested) {
                if (deleted || unreadable) null else file.text("diff")?.takeUnless { suggested } ?: incoming?.let { textDiff(before, it) }
            }
            val read = remember(change) { change?.let { Reading(it) } }
            when {
                suggested -> proposal?.text("message")?.takeIf(String::isNotBlank)?.let { Note(it) }
                deleted -> Note("The file is gone from the computer. $name keeps using the saved text until you decide.")
                unreadable -> file.text("problem")?.let { Note(it) }
            }
            if (read != null) {
                WholeChange(read)
                Note(if (suggested) "− is taken out, + is added. $name uses the new text only after you say so."
                    else "− is what $name uses now, + is what the file holds. Put it back writes the saved text over the file.")
            } else if (!deleted && !unreadable) RestOfFile(observed) { alone = here.api.inbox.botFiles(agent, path) }
            if (deleted) Note("Put it back writes the saved text again. Leave it empty means $name has no saved text from its next run on.")
            if (unreadable && observed == null) Note("zerohead cannot replace it. Move it away on the computer, then look again.")
            fun decide(choice: String) = work.run {
                try {
                    here.api.inbox.resolveBotFile(agent, review, revision, observed, choice)
                    saved = when {
                        choice == "ignore" -> "The suggestion for $path is gone. Nothing changed."
                        choice == "restore" -> "The saved text is back in $path."
                        deleted -> "$path is empty now."
                        else -> "$name uses the new $path from its next run on."
                    }
                    here.all.inbox.refresh()
                    here.all.agents.refresh()
                } catch (error: ApiError) {
                    if (error.code == "conflict") live.refresh()
                    throw error
                }
            }
            Actions {
                if (read != null || deleted) OutlineButton(if (deleted) "Leave it empty" else "Use it", enabled = !work.busy && (deleted || read?.done == true)) { decide("use") }
                if (suggested) OutlineButton("Ignore", enabled = !work.busy) { decide("ignore") }
                else if (observed != null || deleted) OutlineButton("Put it back", enabled = !work.busy) { decide("restore") }
                else OutlineButton("Look again", enabled = !work.busy) { live.refresh() }
            }
            Trouble(work.error)
        }
    }
}
