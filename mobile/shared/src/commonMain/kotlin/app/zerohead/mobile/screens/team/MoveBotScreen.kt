package app.zerohead.mobile.screens.team

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.data.*
import app.zerohead.mobile.desktop.HoldRestart
import app.zerohead.mobile.lib.*
import app.zerohead.mobile.model.HarnessInfo
import app.zerohead.mobile.parts.*
import app.zerohead.mobile.platform.KeepScreenPrivate
import app.zerohead.mobile.platform.rememberPhonePicker
import app.zerohead.mobile.platform.replyFileEndings
import app.zerohead.mobile.screens.settings.AgentToolsRoute
import app.zerohead.mobile.screens.settings.CopySetting
import app.zerohead.mobile.shared.Reading
import app.zerohead.mobile.shared.WholeChange
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.shell.Section
import app.zerohead.mobile.theme.Zh
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val NOT_MOVED = "Chats, files, sign-ins and app access don’t come over."

private class MoveChoice(val bot: MoveBot, val reading: Reading, checked: Boolean) {
    var add by mutableStateOf(checked)
    var name by mutableStateOf(bot.name)
}

private class MoveReview(val choices: List<MoveChoice>, val names: List<String>, val extra: Reading?) {
    var tool by mutableStateOf<String?>(null)

    fun nameProblem(choice: MoveChoice): String? {
        val name = choice.name.trim()
        return moveNameProblem(name) ?: when {
            names.any { it.equals(name, ignoreCase = true) } -> "An agent already has this name. Pick a new name or leave this bot out."
            choices.any { it !== choice && it.add && it.name.trim().equals(name, ignoreCase = true) } -> "Two selected bots have this name. Pick a new name or leave one out."
            else -> null
        }
    }
}

@Composable
internal fun MoveBotScreen(here: Here) {
    MoveBotSheet(here.api, here.levels, here.all.tools, here::back, openTools = {
        here.back(); here.sections.open(Section.SETTINGS, AgentToolsRoute)
    }, openApps = {
        here.back(); here.sections.open(Section.CONNECTORS)
    })
}

@Composable
private fun MoveBotSheet(
    api: CompanyApi,
    levels: Levels,
    tools: Live<List<HarnessInfo>>,
    close: () -> Unit,
    openTools: () -> Unit,
    openApps: () -> Unit,
) {
    val savedKey = "move-bots/${api.id}"
    val reviewKey = "$savedKey/review"
    var reply by remember(api) { mutableStateOf("") }
    var fileCount by remember(api) { mutableIntStateOf(0) }
    var showMessage by remember { mutableStateOf(false) }
    var review by remember(api) { mutableStateOf(api.computer.kept.remove(reviewKey) as? MoveReview) }
    var batch by remember(api) { mutableStateOf(api.computer.kept[savedKey] as? MoveBatch) }
    val work = rememberWork { if (it is MoveReplyProblem) it.message.orEmpty() else "Couldn’t read from the computer. Try again." }
    HoldRestart { reply.isNotBlank() || review != null || batch?.finished == false }
    val picker = rememberPhonePicker(onTexts = { result ->
        if (review == null && batch == null && !work.busy) {
            work.error = null
            result.onFailure { work.error = "Couldn’t read those files. Choose TXT or MD files, up to 2 MiB in all." }
            result.getOrNull()?.let { files ->
                if (files.any { it.name.substringAfterLast('.', "").lowercase() !in replyFileEndings }) {
                    work.error = "Choose TXT or MD files."
                } else work.run {
                    val text = withContext(Dispatchers.Default) {
                        if (files.sumOf { it.bytes.size.toLong() } + files.size - 1 > MOVE_REPLY_BYTES) {
                            throw MoveReplyProblem("Those files are bigger than 2 MiB in all. Choose fewer files at a time.")
                        }
                        try {
                            files.joinToString("\n") { it.bytes.decodeToString(throwOnInvalidSequence = true).removePrefix("\uFEFF") }
                        } catch (_: Exception) {
                            throw MoveReplyProblem("Couldn’t read those words. Save the replies as plain text and try again.")
                        }
                    }
                    reply = text
                    fileCount = files.size
                }
            }
        }
    })
    val connected = tools.value.orEmpty().filter { it.state == "connected" && !it.missing && it.check?.signIn != "not_signed_in" && isAgentTool(it.harness) }
    val currentReview = review
    val currentBatch = batch
    val hasAppsToConnect = currentBatch?.let { move -> move.bots.withIndex().any { (i, it) -> it.bot.apps.isNotBlank() && move.hasAgent(i) } } == true
    val chosen = currentReview?.choices.orEmpty().filter { it.add }
    val harness = currentReview?.tool ?: connected.firstOrNull()?.harness
    val canImport = currentReview != null && harness != null && connected.any { it.harness == harness } && tools.error == null &&
        currentReview.extra?.done != false && chosen.isNotEmpty() && chosen.all { it.bot.problem == null && it.reading.done && currentReview.nameProblem(it) == null }
    val atTop = remember { BringIntoViewRequester() }
    val field = remember { FocusRequester() }
    fun dismiss() {
        if (currentBatch?.finished == true) api.computer.kept.remove(savedKey)
        close()
    }
    val title = when {
        currentBatch?.finished == true -> if (currentBatch.hasSkipped) "Move finished with gaps" else "Move complete"
        currentBatch != null -> "Moving your bots"
        currentReview != null -> "Review your bots"
        showMessage -> "Message to copy"
        else -> MOVE_BOT
    }
    Sheet(
        title,
        { if (showMessage) showMessage = false else dismiss() }, large = true, busy = work.busy,
        error = work.error ?: currentBatch?.problem,
        out = {
            val label = when {
                showMessage -> "Back"
                currentBatch?.finished == true -> "Done"
                currentBatch != null -> "Close"
                currentReview != null -> "Edit replies"
                else -> "Cancel"
            }
            PlainButton(label, enabled = !work.busy) {
                when {
                    showMessage -> showMessage = false
                    currentBatch != null -> dismiss()
                    currentReview != null -> { review = null; work.error = null }
                    else -> dismiss()
                }
            }
        },
        more = if (currentBatch?.problem != null && !work.busy) ({
            PlainButton("Skip this step") { currentBatch.skip() }
        }) else null,
        main = {
            when {
                showMessage -> CopySetting("Copy", moveMessage)
                currentBatch?.finished == true -> if (hasAppsToConnect) MainButton("Connect apps") {
                    api.computer.kept.remove(savedKey)
                    openApps()
                }
                currentBatch != null -> MainButton(if (work.busy) "Saving…" else if (currentBatch.uncertain) "Check and continue" else "Continue import", enabled = !work.busy) {
                    work.run { currentBatch.go(api) }
                }
                currentReview != null -> MainButton("Import paused", enabled = canImport && !work.busy) {
                    work.run {
                        val selectedTool = requireNotNull(harness)
                        val omitted = currentReview.choices.mapIndexedNotNull { index, choice ->
                            if (choice.add) null else choice.bot.name.ifBlank { "Bot ${index + 1}" }
                        }
                        val move = MoveBatch(chosen.map { ChosenBot(it.bot, it.name.trim(), selectedTool) }, omitted)
                        api.computer.kept[savedKey] = move
                        batch = move
                        // The approved batch holds only the chosen data. Do not keep the original reply here.
                        reply = ""
                        review = null
                        move.go(api)
                    }
                }
                else -> MainButton("Review replies", enabled = reply.isNotBlank() && !work.busy) {
                    work.run {
                        val zone = if (levels.hasTimeZone) api.computer.settings.limits().timeZone else null
                        val names = api.existingMoveNames()
                        val text = reply
                        val (previews, extra) = withContext(Dispatchers.Default) {
                            val parsed = readMoveReply(text, zone, levels.hasRoutineTimes)
                            parsed.bots.map { it to Reading.plain(it.preview()) } to parsed.extra.takeIf { it.isNotBlank() }?.let { Reading.plain(it) }
                        }
                        review = MoveReview(previews.map { (bot, reading) ->
                            MoveChoice(bot, reading, bot.problem == null && moveNameProblem(bot.name) == null && names.none { it.equals(bot.name, ignoreCase = true) })
                        }, names, extra)
                    }
                }
            }
        },
    ) {
        KeepScreenPrivate()
        Column(Modifier.bringIntoViewRequester(atTop), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val desk = Zh.desk
            LaunchedEffect(currentReview, currentBatch, showMessage) {
                if (currentReview != null || currentBatch != null || showMessage) atTop.bringIntoView() else if (desk) field.requestFocus()
            }
            when {
                showMessage -> Exact(moveMessage)
                currentBatch != null -> MoveResult(currentBatch)
                currentReview != null -> {
                    Note("Tick the bots you want. Read what will be saved. Agents and routines start paused.")
                    Label("What stays behind")
                    Note(NOT_MOVED)
                    if (currentReview.extra != null) {
                        Note("Text outside the bot sections will be left out.")
                        WholeChange(currentReview.extra, plain = true)
                    }
                    if (connected.isNotEmpty()) PickRow("Agent tool", connected.map { Option(it.harness, it.label) }, harness.orEmpty(), { currentReview.tool = it })
                    else if (!tools.settled) Loading("Checking your agent tools…")
                    else if (tools.error == null) {
                        Note("Connect an agent tool first, then come back to finish the move.")
                        OutlineButton("Open Agent tools") {
                            api.computer.kept[reviewKey] = currentReview
                            openTools()
                        }
                    }
                    if (tools.error != null) Failed("Couldn’t check your agent tools.", onRetry = tools::refresh)
                    currentReview.choices.forEachIndexed { index, choice -> key(index) {
                        Hairline()
                        val nameProblem = currentReview.nameProblem(choice)
                        Check(choice.bot.name.ifBlank { "Bot ${index + 1}" }, choice.add, { choice.add = it }, enabled = choice.bot.problem == null)
                        if (nameProblem != null || choice.name != choice.bot.name) Field("Name for bot ${index + 1}", error = nameProblem) {
                            Input(choice.name, { choice.name = it }, "Name for bot ${index + 1}")
                        }
                        Trouble(choice.bot.problem)
                        WholeChange(choice.reading, plain = true)
                    } }
                }
                else -> {
                    Label("1. Ask each bot for its setup")
                    Note("Copy this message and send it to each bot in Grok Bot.")
                    Actions {
                        CopySetting("Copy", moveMessage)
                        PlainButton("Read the message") { showMessage = true }
                    }
                    Label("2. Bring the replies here")
                    Note("Paste one or more full replies, or choose TXT or MD files.")
                    if (picker != null) OutlineButton("Choose files…", enabled = !work.busy) { picker.texts() }
                    if (fileCount > 0) Note(if (fileCount == 1) "1 file loaded." else "$fileCount files loaded.")
                    Field("Bot replies") {
                        Input(reply, {
                            fileCount = 0
                            if (it.length > MOVE_REPLY_BYTES) {
                                reply = ""
                                work.error = "This reply is bigger than 2 MiB. Bring over fewer bots at a time."
                            } else {
                                reply = it
                                work.error = null
                            }
                        }, "Bot replies",
                            Modifier.focusRequester(field), rows = 4, enabled = !work.busy)
                    }
                }
            }
        }
    }
}

private fun MoveBot.preview(): String = buildString {
    appendLine("Title: $title")
    appendLine("Instructions")
    appendLine(instructions.ifEmpty { "None in the reply." })
    pages.forEach { appendLine(); appendLine(it.label); appendLine(it.text) }
    skills.forEach {
        appendLine(); appendLine(it.label())
        it.fields.description?.let { text -> appendLine("Description: $text") }
        it.fields.whenToUse?.let { text -> appendLine("When to use: $text") }
        appendLine(it.text)
    }
    routines.forEach {
        appendLine(); appendLine(it.label()); appendLine(scheduleWords(it.schedule))
        appendLine("Time zone: ${it.zone}" + if (it.usesYourZone) " (your time zone)" else "")
        if (it.schedule.kind == "every_hours") appendLine("The interval starts from the save here.")
        appendLine(it.text)
    }
    if (apps.isNotBlank()) { appendLine(); appendLine("Apps to connect yourself"); appendLine(apps) }
    if (leftOut.isNotEmpty()) { appendLine(); appendLine("What stays behind"); leftOut.forEach { appendLine(it) } }
}.trimEnd()

@Composable
private fun MoveResult(batch: MoveBatch) {
    Note(if (batch.finished && !batch.hasSkipped) "Your agents were added paused. Nothing was started." else "${batch.savedCount} of ${batch.steps.size} steps saved.",
        Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    batch.bots.forEachIndexed { index, choice ->
        Label(choice.name, Modifier.padding(top = 8.dp))
        batch.stepsByBot[index].orEmpty().forEach { (at, step) -> Note("${step.label}: ${batch.status(at)}") }
        if (batch.finished && choice.bot.apps.isNotBlank() && batch.hasAgent(index)) {
            Note("Apps to connect:")
            Exact(choice.bot.apps)
        }
        if (batch.finished && batch.hasAgent(index)) choice.bot.leftOut.forEach { Note(it) }
    }
    batch.notSelected.forEach { Note("$it: Left out") }
    if (batch.finished && batch.hasAgents) {
        Label("What to do next", Modifier.padding(top = 8.dp))
        if (batch.bots.withIndex().any { (i, it) -> it.bot.apps.isNotBlank() && batch.hasAgent(i) }) Note("Choose each app under Connect apps and sign in.")
        Note("Open each agent in Team and choose Resume when you’re ready for it to work.")
        if (batch.steps.withIndex().any { (at, step) -> step is MoveStep.Routine && batch.saved(at) }) Note("For each routine, turn it off in Grok Bot before you turn it on in Routines here. Otherwise it can run twice.")
    } else if (batch.problem != null) Note("You can close this window and reopen Move from Grok Bot to see where you stopped while the app stays open.")
}
