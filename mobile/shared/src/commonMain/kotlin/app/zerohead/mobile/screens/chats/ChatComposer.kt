package app.zerohead.mobile.screens.chats

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.Dp
import app.zerohead.mobile.data.chats
import app.zerohead.mobile.data.rememberLive
import app.zerohead.mobile.desktop.Offer
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.insertSlash
import app.zerohead.mobile.lib.slashToken
import app.zerohead.mobile.model.BotConversation
import app.zerohead.mobile.parts.IconButton
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.Option
import app.zerohead.mobile.shared.Files
import app.zerohead.mobile.shell.Here

/** The command that the app itself does. It never goes to the computer. */
internal const val TASK = "task"

@Composable
internal fun ChatComposer(
    here: Here,
    chat: BotConversation?,
    label: String,
    draft: TextFieldState,
    files: Files,
    focus: FocusRequester,
    busy: Boolean,
    quote: String?,
    clearQuote: () -> Unit,
    sides: Dp,
    /** Opens the dialog for a task with these words in it. */
    task: (String) -> Unit,
    send: (String) -> Unit,
) {
    val enabled = chat != null && !busy
    val text = draft.text.toString()
    val token = if (draft.selection.collapsed) slashToken(text, draft.selection.end) else null
    var dismissed by remember { mutableStateOf<String?>(null) }
    val command = text.takeIf { it.startsWith('/') }?.substringBefore(' ')?.drop(1)
    val matches = rememberLive(here.computer, here.key("commands/${chat?.agentId}"),
        { it.name == "harness.commands_updated" || it.name.startsWith("skill.") || it.name.startsWith("agent.") },
        ask = (command != null || token != null) && chat != null) { here.api.chats.commands(checkNotNull(chat).agentId) }
    val picker = matches.value.orEmpty().find { it.command == command || it.qualifiedName == command }?.picker
        ?.takeIf { text.contains(' ') }
    val agent = here.all.agentList.firstOrNull { it.id == chat?.agentId }
    val adapter = chat?.adapterOverride ?: agent?.adapter
    val models = rememberLive(here.computer, here.key("slash-models/$adapter"), { it.name == "harness.commands_updated" },
        ask = adapter != null && picker in setOf("model", "effort")) { here.api.chats.commandModels(checkNotNull(adapter)) }
    val id = chat?.model?.model
    val selectedModel = models.value.orEmpty().firstOrNull {
        if (id.isNullOrBlank()) it.default else id == it.id || id == it.resolved || id.removePrefix("openrouter/") == it.id
    }
    val choices = when (picker) {
        "model" -> models.value.orEmpty().map { Option(it.id, it.label) }
        "effort" -> selectedModel?.efforts.orEmpty().map { Option(it, it.replaceFirstChar(Char::titlecase)) }
        "company" -> listOf(Option("off", "Independent")) + here.companies.map { Option(it.name, it.name) }
        "harness" -> here.all.tools.value.orEmpty().filter { it.state == "connected" && !it.missing }.map { Option(it.harness, it.label) }
        else -> emptyList()
    }.filter { "${it.label} ${it.value}".contains(text.substringAfter(' ', ""), ignoreCase = true) }
    val offers: List<Offer> = when {
        !enabled || dismissed == text -> emptyList()
        choices.isNotEmpty() -> choices.map { choice ->
            Offer(choice.label, choice.value.takeUnless { it == choice.label }) {
                val updated = "/$command ${choice.value}"
                draft.edit { replace(0, this.length, updated); selection = TextRange(updated.length) }
                dismissed = updated
            }
        }
        token != null -> {
            val given = here.all.nameOf(checkNotNull(chat).agentId)
            // The app's own. Whatever else is called so is reached by its long name.
            val own = Offer("/$TASK", "Create a task for $given") { task("") }.takeIf { !token.inline && (token.query.isEmpty() || TASK.startsWith(token.query, ignoreCase = true)) }
            val currentCommand = matches.value.orEmpty().any { it.command == command || it.qualifiedName == command }
            matches.value.orEmpty().filter {
                it.command != TASK && (!token.inline || (it.kind == "skill" && !currentCommand)) &&
                    listOf(it.command, it.label, it.description).any { words -> words.contains(token.query, ignoreCase = true) }
            }.sortedWith(compareByDescending<app.zerohead.mobile.model.ChatSlash> { it.command.equals(token.query, ignoreCase = true) }
                .thenByDescending { it.command.startsWith(token.query, ignoreCase = true) }).map { entry ->
                Offer("/${entry.command}", entry.description.ifBlank { entry.label }) {
                    if (!token.inline && entry.runsWithoutArgs && entry.picker == null && files.empty) send("/${entry.command}")
                    else {
                        val (updated, caret) = insertSlash(text, token, entry.command)
                        draft.edit { replace(0, this.length, updated); selection = TextRange(caret) }
                        dismissed = updated
                    }
                }
            }.let { all -> if (own == null) all else if (token.query.isEmpty()) all + own else listOf(own) + all }
        }
        else -> emptyList()
    }
    TalkBox(here, label, draft, files, focus, enabled, offers, { dismissed = text }, sides, picking = picker.takeIf { choices.isNotEmpty() }, task = { task(text) }, above = {
        if (quote != null) Row(verticalAlignment = Alignment.CenterVertically) {
            Note("Replying to “$quote”", Modifier.weight(1f))
            IconButton(Lucide.X, "Remove reply") { clearQuote() }
        }
    }, send = send)
}
