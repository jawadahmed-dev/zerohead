package app.zerohead.mobile.screens.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import app.zerohead.mobile.data.Live
import app.zerohead.mobile.data.agentTools
import app.zerohead.mobile.data.rememberLive
import app.zerohead.mobile.data.settings
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.capitalize
import app.zerohead.mobile.lib.fallbackLabel
import app.zerohead.mobile.lib.isPaidFallback
import app.zerohead.mobile.lib.openRouterSlugProblem
import app.zerohead.mobile.model.CompanySettings
import app.zerohead.mobile.model.FallbackTarget
import app.zerohead.mobile.parts.*
import app.zerohead.mobile.shared.ModelChoice
import app.zerohead.mobile.shared.ModelRow
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.shell.Section

@Composable
internal fun DefaultFallbackCard(here: Here, settings: Live<CompanySettings>) {
    var draft by remember(here.company.id) { mutableStateOf<List<FallbackTarget>?>(null) }
    val work = rememberWork()
    SettingsCard("Default fallback models", Lucide.Repeat, head = {
        val saved = settings.value
        if (saved != null && draft == null) Button(if (saved.fallback.isEmpty()) "Set up" else "Edit") { draft = saved.fallback }
    }) {
        Note("Used automatically when an agent's primary tool hits a usage window, signs out, or is rate-limited. Agents return to their primary as soon as it recovers.")
        Loaded(settings, "Loading fallback models…") { saved ->
            val chain = draft
            if (chain == null) Text(saved.fallback.takeIf { it.isNotEmpty() }?.joinToString(" → ", transform = ::fallbackLabel)
                ?: "None — agents wait when their primary tool is unavailable.")
            else {
                FallbackChainEditor(here, chain, { draft = it }, work.busy)
                Trouble(work.error)
                Actions {
                    Button(if (work.busy) "Saving…" else "Save", enabled = !work.busy) {
                        work.run { settings.value = here.api.settings.saveFallback(chain); draft = null }
                    }
                    PlainButton("Cancel", enabled = !work.busy) { draft = null }
                }
            }
        }
    }
}

@Composable
private fun FallbackChainEditor(here: Here, chain: List<FallbackTarget>, onChain: (List<FallbackTarget>) -> Unit, busy: Boolean) {
    val tools = here.all.tools.value.orEmpty().filter { it.state == "connected" }
    var adding by remember { mutableStateOf<String?>(null) }
    if (chain.isEmpty()) Note("No default fallback models set.")
    chain.forEachIndexed { index, target ->
        val label = fallbackLabel(target)
        Text("${index + 1}. $label")
        Actions {
            IconButton(Lucide.ArrowUp, "Move $label up", enabled = !busy && index > 0) {
                onChain(chain.toMutableList().apply { add(index - 1, removeAt(index)) })
            }
            IconButton(Lucide.ArrowDown, "Move $label down", enabled = !busy && index < chain.lastIndex) {
                onChain(chain.toMutableList().apply { add(index + 1, removeAt(index)) })
            }
            IconButton(Lucide.Trash2, "Remove $label", enabled = !busy) {
                onChain(chain.filterIndexed { at, _ -> at != index })
            }
        }
    }
    val tool = adding
    if (tool == null) {
        if (chain.size < 5) Button("Add fallback model", enabled = !busy && tools.isNotEmpty()) {
            adding = tools.firstOrNull()?.harness
        }
        return
    }
    var router by remember(tool) { mutableStateOf(false) }
    var choice by remember(tool, router) { mutableStateOf(ModelChoice()) }
    var paid by remember(tool, router, choice) { mutableStateOf(false) }
    Field("Tool") { Select("Tool", tools.map { Option(it.harness, it.label) }, tool, { adding = it }, enabled = !busy) }
    if (tool in setOf("pi", "opencode")) Check("Use OpenRouter model (metered per token)", router, { router = it }, enabled = !busy)
    if (router) {
        val models = rememberLive(here.computer, "fallback-router-models", { false }) { here.computer.agentTools.openRouterModels() }
        val options = models.value.orEmpty().filterNot { it.secondary }
        if (options.isNotEmpty()) Select("OpenRouter model", listOf(Option("", "Choose a model")) + options.map { Option(it.id, it.label) },
            choice.model.orEmpty(), { choice = ModelChoice(model = it) }, enabled = !busy)
        Field("Model", error = choice.model?.takeIf { it.isNotBlank() }?.let(::openRouterSlugProblem)) {
            Input(choice.model.orEmpty(), { choice = ModelChoice(model = it) }, "Model", placeholder = "anthropic/claude-sonnet-4-5", enabled = !busy)
        }
        val levels = models.value.orEmpty().firstOrNull { it.id == choice.model }?.effortLevels.orEmpty()
        if (levels.isNotEmpty()) Field("Effort") {
            Select("Effort", listOf(Option("", "Default")) + levels.map { Option(it, capitalize(it)) },
                choice.effort.orEmpty(), { choice = choice.copy(effort = it.ifEmpty { null }) }, enabled = !busy)
        }
    } else ModelRow(here, "Model", tool, choice, enabled = !busy) { choice = it }
    val model = choice.model?.trim()?.ifEmpty { null }
    val candidate = FallbackTarget(tool, if (router && tool == "opencode" && model != null) "openrouter/$model" else model,
        if (router && tool == "pi") "openrouter" else null, choice.effort)
    val add: () -> Unit = { onChain(chain + candidate); adding = null }
    if (paid) {
        Text("If the primary tool hits its limit or signs out, runs will use ${fallbackLabel(candidate)}, which charges your OpenRouter balance. Your monthly budgets in zerohead still apply.")
        if (here.all.budgets.value?.budgets.orEmpty().none { it.scope == "company" && it.hardStop }) {
            Note("No hard-stop monthly budget is set yet.")
            TextLink("Set a monthly budget") { here.sections.open(Section.SPENDING) }
        }
        Actions {
            Button("Add paid fallback", enabled = !busy, onClick = add)
            PlainButton("Cancel", enabled = !busy) { paid = false }
        }
    } else Actions {
        Button("Add to list", enabled = !busy && (!router || openRouterSlugProblem(model.orEmpty()) == null)) {
            if (isPaidFallback(candidate)) paid = true else add()
        }
        PlainButton("Cancel", enabled = !busy) { adding = null }
    }
}
