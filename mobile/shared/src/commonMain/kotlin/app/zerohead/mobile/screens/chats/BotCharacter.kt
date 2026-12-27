package app.zerohead.mobile.screens.chats

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.character.Character
import app.zerohead.mobile.character.CharacterLook
import app.zerohead.mobile.character.Fur
import app.zerohead.mobile.character.Shape
import app.zerohead.mobile.character.lookOf
import app.zerohead.mobile.data.chats
import app.zerohead.mobile.data.newKey
import app.zerohead.mobile.model.BotLook
import app.zerohead.mobile.model.BotRow
import app.zerohead.mobile.model.BotVoice
import app.zerohead.mobile.parts.Field
import app.zerohead.mobile.parts.Input
import app.zerohead.mobile.parts.Loading
import app.zerohead.mobile.parts.MainButton
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.Option
import app.zerohead.mobile.parts.OutlineButton
import app.zerohead.mobile.parts.PickRow
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.Sheet
import app.zerohead.mobile.parts.press
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.screens.settings.SettingsRoute
import app.zerohead.mobile.shared.ModelChoice
import app.zerohead.mobile.shared.ModelRow
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.shell.Section
import app.zerohead.mobile.theme.Zh
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

private val tones = listOf(Option("", "Its own way"), Option("warm", "Warm"), Option("cheerful", "Cheerful"),
    Option("dry", "Dry humour"), Option("direct", "Direct"))
private val lengths = listOf(Option("", "As long as it thinks"), Option("short", "Short"), Option("detailed", "Detailed"))

private val samples = mapOf(
    "warm" to ("It’s ready. I still need the price from you, whenever you have a minute." to
        "It’s ready, and I checked it on a phone and a computer so you don’t have to. One thing is left: the price on the last line. Tell me the number and I’ll put it in."),
    "cheerful" to ("Ready! Just give me the price and it can go out!" to
        "It’s ready and it looks great! I tried it on a phone and a computer, and both are happy. Just one gap: what price goes on the last line?"),
    "dry" to ("Ready. No price yet. A bold strategy." to
        "Ready. It works on a phone and a computer, which is more than most launch pages manage. It still has no price. That part is yours."),
    "direct" to ("Ready. I need the price." to
        "Ready. Tested on a phone and a computer. Price on the last line. Send me the number and I publish it."),
)

@Composable
internal fun NewBotSheet(here: Here, name: String, onName: (String) -> Unit, what: String, onWhat: (String) -> Unit, close: () -> Unit) {
    val work = rememberWork()
    val tools = here.all.tools.value?.filter { it.state == "connected" }
    val default = remember { lookOf(newKey()) }
    var picked by rememberSaveable { mutableStateOf("") }
    var model by rememberSaveable(picked) { mutableStateOf<String?>(null) }
    var shape by rememberSaveable { mutableStateOf(default.shape.id) }
    var fur by rememberSaveable { mutableStateOf(default.fur.id) }
    var tone by rememberSaveable { mutableStateOf("") }
    val tool = tools?.firstOrNull { it.harness == picked } ?: tools?.firstOrNull()
    Sheet("New bot", close, busy = work.busy, error = work.error,
        out = { PlainButton("Cancel", enabled = !work.busy, onClick = close) },
        main = {
            if (tools?.isEmpty() == true) MainButton("Open Agent tools") {
                close()
                here.sections.open(Section.SETTINGS, SettingsRoute("tools"))
            }
            else MainButton(if (work.busy) "Creating…" else "Create bot", enabled = tool != null && !work.busy) {
                val harness = tool?.harness ?: return@MainButton
                work.run {
                    check(name.isNotBlank()) { "Give the bot a name." }
                    check(what.isNotBlank()) { "Say what the bot should do." }
                    val agent = here.api.chats.createBot(name.trim(), what.trim(), harness, model)
                    var appearanceError = false
                    if (here.levels.hasBotCharacter) try {
                        here.api.chats.settings(agent.id) {
                            lookAndVoice(shape, fur, tone.takeIf(String::isNotBlank)?.let { BotVoice(tone = it) })
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        appearanceError = true
                    }
                    // The bot already exists if opening its chat fails. Never offer to make it twice.
                    onName("")
                    onWhat("")
                    close()
                    here.all.bots.refresh()
                    try {
                        val chat = here.api.chats.open(agent.id)
                        here.go(ChatRoute(chat.taskId, agent.name))
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        // It can be opened from the refreshed list.
                    }
                    if (appearanceError) here.all.bots.refresh()
                }
            }
        }) {
        when {
            tools?.isEmpty() == true -> Note("No tool is connected on this computer yet. A bot answers with a tool such as Claude Code or Codex, so connect one first.")
            else -> {
                Field("Name") { Input(name, onName, "Name", enabled = !work.busy) }
                Field("What should it do?") { Input(what, onWhat, "What should it do?", rows = 2, enabled = !work.busy) }
                if (here.levels.hasBotCharacter) {
                    LookFields(shape, fur, { shape = it }, { fur = it }, !work.busy)
                    PickRow("How it talks", tones, tone, { tone = it }, enabled = !work.busy)
                }
                when {
                    tool != null -> {
                        PickRow("Runs on", tools.orEmpty().map { Option(it.harness, it.label) }, tool.harness, { picked = it }, enabled = !work.busy)
                        ModelRow(here, "Model", tool.harness, ModelChoice(model), !work.busy) { model = it.model }
                    }
                    here.all.tools.error != null -> OutlineButton("Try again", onClick = here.all.tools::refresh)
                    else -> Loading("Checking your tools…")
                }
            }
        }
    }
}

@Composable
internal fun CharacterSheet(here: Here, bot: BotRow, close: () -> Unit, saved: () -> Unit) {
    val work = rememberWork()
    val before = remember(bot.agentId) { CharacterLook.of(bot.look, bot.agentId) }
    var shape by rememberSaveable(bot.agentId) { mutableStateOf(before.shape.id) }
    var fur by rememberSaveable(bot.agentId) { mutableStateOf(before.fur.id) }
    var tone by rememberSaveable(bot.agentId) { mutableStateOf(bot.voice?.tone.orEmpty()) }
    var length by rememberSaveable(bot.agentId) { mutableStateOf(bot.voice?.length.orEmpty()) }
    var words by rememberSaveable(bot.agentId) { mutableStateOf(bot.voice?.words.orEmpty()) }
    Sheet("Look and voice of ${bot.name}", close, busy = work.busy, error = work.error,
        out = { PlainButton("Cancel", enabled = !work.busy, onClick = close) },
        main = {
            MainButton(if (work.busy) "Saving…" else "Save", enabled = !work.busy) {
                work.run {
                    check(words.count { !it.isLowSurrogate() } <= 1000) { "Use at most 1000 characters for your own words." }
                    val voice = BotVoice(tone.ifBlank { null }, length.ifBlank { null }, words.trim())
                    here.api.chats.settings(bot.agentId) { lookAndVoice(shape, fur, voice) }
                    saved()
                    close()
                }
            }
        }) {
        LookFields(shape, fur, { shape = it }, { fur = it }, !work.busy)
        PickRow("How it talks", tones, tone, { tone = it }, enabled = !work.busy)
        PickRow("Its answers", lengths, length, { length = it }, enabled = !work.busy)
        Field("In your own words") {
            Input(words, { words = it }, "In your own words", placeholder = "Call me boss. Say so when you are not sure.", rows = 2, enabled = !work.busy)
        }
        samples[tone]?.let { Note("For example: “${if (length == "detailed") it.second else it.first}”") }
        Note("${bot.name} talks like this from its next answer. It changes nothing about what it may do.")
    }
}

private fun JsonObjectBuilder.lookAndVoice(shape: String, color: String, voice: BotVoice?) {
    putJsonObject("look") { put("shape", shape); put("color", color) }
    voice?.let {
        putJsonObject("voice") {
            put("words", it.words)
            it.tone?.let { tone -> put("tone", tone) }
            it.length?.let { length -> put("length", length) }
        }
    }
}

@Composable
private fun LookFields(shape: String, color: String, onShape: (String) -> Unit, onColor: (String) -> Unit, enabled: Boolean) {
    val look = CharacterLook.of(BotLook(shape, color), "")
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f), Alignment.Center) { Character(look, Modifier.size(116.dp)) }
        Column(Modifier.width(184.dp)) {
            Note("Shape")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(2.dp), maxItemsInEachRow = 4) {
                for (one in Shape.entries) LookOption(one.label, one.id == shape, enabled, { onShape(one.id) }) {
                    Character(CharacterLook(one, look.fur), Modifier.size(36.dp), small = true)
                }
            }
        }
    }
    Note("Colour")
    FlowRow(Modifier.fillMaxWidth(), maxItemsInEachRow = 5) {
        for (one in Fur.entries) LookOption(one.label, one.id == color, enabled, { onColor(one.id) }, Modifier.weight(1f)) {
            Box(Modifier.size(24.dp).background(Color.hsl(one.hue, one.saturation / 100f, one.light / 100f), CircleShape))
        }
    }
}

@Composable
private fun LookOption(label: String, on: Boolean, enabled: Boolean, choose: () -> Unit, size: Modifier = Modifier, content: @Composable () -> Unit) {
    val modifier = size.size(44.dp).press(enabled = enabled, onClick = choose)
        .semantics { contentDescription = label; selected = on }
    Box(if (on) modifier.border(2.dp, Zh.ink, RoundedCornerShape(7.dp)) else modifier, Alignment.Center) { content() }
}
