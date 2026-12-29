package app.zerohead.mobile.shared

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.Alignment
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.data.*
import app.zerohead.mobile.desktop.LocalDesk
import app.zerohead.mobile.desktop.Shortcut
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.*
import app.zerohead.mobile.model.AgentModelCatalog
import app.zerohead.mobile.parts.*
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.screens.settings.SettingsRoute
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** A model with its level of effort. Null is the tool's default. */
data class ModelChoice(val model: String? = null, val effort: String? = null)

/** One press saves both settings through [onPick]. */
@Composable
fun ModelRow(here: Here, label: String, adapter: String, value: ModelChoice, enabled: Boolean = true, onPick: (ModelChoice) -> Unit) {
    var open by remember(here.company.id, adapter) { mutableStateOf(false) }
    val shown = modelName(value.model, adapter).let { if (value.model == null) "Default" else it }
    val effort = value.effort?.let(::effortWord)
    if (enabled) {
        ListRow(label, listOfNotNull(shown, effort).joinToString(" · "), { open = true }, noteLines = Int.MAX_VALUE, trailing = { Chevron() })
    } else Facts(listOf(Fact(label, listOfNotNull(shown, effort).joinToString(" · "))))
    if (open) ModelSheet(here, adapter, value, { open = false }, allowDefault = adapter != "openrouter", onPick = { open = false; onPick(it) })
}

private const val PINNED_MODELS = "zerohead.pinned_models"

@Composable
internal fun ModelSheet(
    here: Here, adapter: String, value: ModelChoice, close: () -> Unit, allowDefault: Boolean = true,
    saving: Boolean = false,
    saveProblem: String? = null,
    onPick: (ModelChoice) -> Unit,
) {
    val catalogs = rememberLive(here.computer, "team/model-catalogs", AgentChanges::models, ask = adapter != "openrouter") { here.computer.models.catalogs() }
    val router = rememberLive(here.computer, "team/openrouter-models", AgentChanges::models, ask = adapter == "openrouter") { here.computer.models.openRouter() }
    val refresh = rememberWork()
    var refreshed by remember { mutableStateOf<AgentModelCatalog?>(null) }
    val current = refreshed ?: if (adapter == "openrouter") router.value else catalogs.value?.find { it.harness == adapter }
    val available = current?.models?.takeIf { it.isNotEmpty() } ?: fallbackModels(adapter)
    val toolLabel = if (adapter == "openrouter") "OpenRouter" else if (adapter == "claude_code") "Claude" else adapterLabel(adapter)
    val store = here.phone.account.phoneSettings
    var pins by remember(store) {
        mutableStateOf(runCatching {
            (Json.parseToJsonElement(store.get(PINNED_MODELS) ?: "[]") as? JsonArray).orEmpty()
                .mapNotNull { (it as? JsonPrimitive)?.takeIf { item -> item.isString }?.contentOrNull }.distinct()
        }.getOrDefault(emptyList()))
    }
    fun key(model: String) = "$adapter:$model"
    val pressing = remember { mutableMapOf<Shortcut, () -> Unit>() }
    var tab by remember { mutableStateOf(adapter) }
    var query by remember { mutableStateOf("") }
    var older by remember { mutableStateOf(false) }
    var tools by remember { mutableStateOf(false) }
    var picked by remember { mutableStateOf(value.model.orEmpty()) }
    var effort by remember { mutableStateOf(value.effort) }
    var custom by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val saved = modelOf(picked, available)
    val selected = saved?.first ?: if (picked.isBlank()) available.find { it.isDefault } else null
    val levels = levelsOf(picked, available)
    val shownEffort = effort ?: saved?.second
    val term = query.trim()
    fun choose(id: String) {
        if (picked == id && !custom) return
        custom = false
        picked = id
        if (effort !in levelsOf(id, available)) effort = null
        problem = null
    }
    val pinned = pins.filter { it.startsWith("$adapter:") }.mapNotNull { pin -> available.find { key(it.id) == pin } }
    for ((index, shortcut) in listOf(Shortcut.MODEL_1, Shortcut.MODEL_2, Shortcut.MODEL_3, Shortcut.MODEL_4).withIndex()) {
        pressing[shortcut] = { pinned.getOrNull(index)?.let { choose(it.id) } }
    }
    val filtered = findModels(if (tab == "pinned") pinned else available, term, adapter)
    val showOlder = older || term.isNotEmpty() || tab == "pinned"
    val busy = refresh.busy || saving
    Sheet(
        "Select model", close, tone = SheetTone.PICKER, busy = busy, keys = pressing, error = problem ?: saveProblem ?: refresh.error,
        out = { PlainButton("Cancel", enabled = !busy, onClick = close) },
        main = {
            MainButton("Save", enabled = !busy) {
                val model = picked.trim()
                problem = when {
                    model.isEmpty() && (!allowDefault || custom) -> "Type the model, or choose one from the list."
                    adapter == "openrouter" -> slugProblem(model)
                    else -> null
                }
                if (problem == null) onPick(ModelChoice(model.ifBlank { null }, effort))
            }
        },
    ) {
        Actions {
            Chip("Pinned", tab == "pinned", icon = Lucide.Pin) { tab = "pinned" }
            Chip(toolLabel, tab == adapter) { tab = adapter }
            PlainButton("Tools", icon = Lucide.Plus) { tools = !tools }
        }
        if (tools) {
            TextLink("Connect more agent tools") { close(); here.go(SettingsRoute("tools")) }
            Note(catalogWords(adapter, current, here.all.now))
            current?.problem?.let { Note(it) }
            if (here.levels.hasRemoteSettings) OutlineButton(if (refresh.busy) "Refreshing…" else "Refresh models", enabled = !busy) {
                refresh.run {
                    refreshed = if (adapter == "openrouter") here.computer.models.openRouter(refresh = true)
                    else here.computer.models.catalogs(refresh = true).find { it.harness == adapter }
                }
            } else Note(ON_THE_COMPUTER)
        }
        Field("Search models") {
            Input(query, { query = it }, "Search models", placeholder = "Filter models…")
        }
        if (allowDefault && tab == adapter && term.isEmpty()) Choice("Default", available.find { it.isDefault }?.label, picked.isEmpty() && !custom) { choose("") }
        for (model in filtered.filter { showOlder || !it.secondary || it.id == selected?.id }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.foundation.layout.Box(Modifier.weight(.8f)) {
                    val place = pinned.indexOf(model).takeIf { it in 0..3 }
                    val key = place?.let { LocalDesk.current?.keys?.words(Shortcut.entries[Shortcut.MODEL_1.ordinal + it]) }
                    Choice(model.label, listOfNotNull(modelExplained(model, adapter), contextWords(model.contextWindow)?.let { "$it context" }, model.subscriptionNote, key).joinToString(" · ").ifEmpty { null },
                        selected?.id == model.id && picked.isNotEmpty() && !custom) { choose(model.id) }
                }
                IconButton(Lucide.Pin, if (key(model.id) in pins) "Unpin ${model.label}" else "Pin ${model.label}") {
                    val k = key(model.id)
                    pins = if (k in pins) pins - k else pins + k
                    store.set(PINNED_MODELS, JsonArray(pins.map(::JsonPrimitive)).toString())
                }
            }
        }
        if (filtered.isEmpty()) Note(if (term.isEmpty() && tab == "pinned") "No pinned models." else "No matching models.")
        if (!showOlder && filtered.any { it.secondary && it.id != selected?.id }) PlainButton("Show older models") { older = true }
        if (tab == adapter) PlainButton("Other model…") { custom = true }
        if (custom || picked.isNotEmpty() && selected == null) Field("Other model") {
            Input(picked, { picked = it; problem = null; if (it != value.model) effort = null }, "Other model", mono = true)
        }
        Hairline(Modifier.padding(top = 8.dp))
        Label("Reasoning", top = 10.dp)
        if (levels.isEmpty()) {
            effort?.let { Note("The saved level ${effortWord(it)} is not supported by this model.") }
            Note("This model does not support effort levels.")
        } else {
            val standard = selected?.defaultEffort
            Filters(listOf(Filter<String?>(null, standard?.let { "Default (${effortWord(it)})" } ?: "Default")) + levels.map { Filter(it, effortWord(it)) }, shownEffort, { effort = it })
            Note(effortExplained(shownEffort, standard))
        }
    }
}
