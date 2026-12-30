package app.zerohead.mobile.screens.chats

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.data.chats
import app.zerohead.mobile.data.rememberLive
import app.zerohead.mobile.desktop.Offer
import app.zerohead.mobile.desktop.Offers
import app.zerohead.mobile.desktop.offerKeys
import app.zerohead.mobile.desktop.pasteFiles
import app.zerohead.mobile.desktop.sendOnEnter
import app.zerohead.mobile.desktop.tabLeaves
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.insertDictation
import app.zerohead.mobile.lib.insertSlash
import app.zerohead.mobile.lib.slashToken
import app.zerohead.mobile.model.BotConversation
import app.zerohead.mobile.parts.corner
import app.zerohead.mobile.parts.Finger
import app.zerohead.mobile.parts.IconButton
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.Option
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.Trouble
import app.zerohead.mobile.shared.AddFilesButton
import app.zerohead.mobile.shared.DictateButton
import app.zerohead.mobile.shared.Files
import app.zerohead.mobile.shared.PickedFiles
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.theme.Zh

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
            val currentCommand = matches.value.orEmpty().any { it.command == command || it.qualifiedName == command }
            matches.value.orEmpty().filter {
                (!token.inline || (it.kind == "skill" && !currentCommand)) &&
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
            }
        }
        else -> emptyList()
    }
    val picking = choices.isNotEmpty()
    // The one that Enter takes. A new letter starts at the best one again.
    var at by remember(text) { mutableStateOf(0) }
    val length = text.count { !it.isLowSurrogate() }
    val ready = enabled && !files.busy && !files.failed && length <= 64_000 && (text.isNotBlank() || !files.empty)
    val shape = corner(10.dp)
    val colors = Zh.colors
    Column(Modifier.fillMaxWidth().background(colors.page).navigationBarsPadding().imePadding().padding(start = sides, end = sides, top = if (Zh.desk) 6.dp else 12.dp, bottom = if (Zh.desk) 20.dp else 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)) {
        PickedFiles(files)
        if (quote != null) Row(verticalAlignment = Alignment.CenterVertically) {
            Note("Replying to “$quote”", Modifier.weight(1f))
            IconButton(Lucide.X, "Remove reply") { clearQuote() }
        }
        if (offers.isNotEmpty()) {
            if (picking) Note("Choose $picker")
            Offers(offers, at) { it.take() }
        }
        if (length > 64_000) Trouble("Messages can be at most 64,000 characters.")
        Row(
            Modifier.fillMaxWidth().background(colors.raised, shape).border(1.dp, colors.fieldLine, shape).padding(horizontal = 5.dp, vertical = 4.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            AddFilesButton(files, enabled)
            BasicTextField(
                state = draft,
                modifier = Modifier.weight(1f).align(Alignment.CenterVertically).focusRequester(focus).pasteFiles(enabled, files::select)
                    .offerKeys(offers.size, at, { at = it }, { offers[at.coerceIn(offers.indices)].take() }) { dismissed = text }
                    // While a letter is still put together, Enter belongs to that.
                    .sendOnEnter { if (ready && draft.composition == null) send(draft.text.toString()) }.tabLeaves().semantics { contentDescription = label },
                enabled = enabled,
                textStyle = Zh.type.field.copy(color = colors.text),
                cursorBrush = SolidColor(colors.text),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = if (Zh.desk) 12 else 6),
                decorator = { inner ->
                    Box(Modifier.heightIn(min = Finger).padding(horizontal = 5.dp, vertical = if (Zh.desk) 6.dp else 9.dp), Alignment.CenterStart) {
                        if (draft.text.isEmpty()) Text(label, Modifier.semantics { hideFromAccessibility() }, Zh.type.field, colors.textMuted, maxLines = 1)
                        inner()
                    }
                },
            )
            DictateButton(here, enabled) {
                val (updated, caret) = insertDictation(draft.text.toString(), draft.selection.start, draft.selection.end, it)
                draft.edit { replace(0, this.length, updated); selection = TextRange(caret) }
                val _ = runCatching { focus.requestFocus() }
            }
            IconButton(Lucide.ArrowUp, "Send", Modifier.background(colors.action, corner(7.dp)),
                enabled = ready, color = colors.actionText) { send(draft.text.toString()) }
        }
    }
}
