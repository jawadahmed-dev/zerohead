package app.zerohead.mobile.screens.team

import androidx.compose.runtime.*
import app.zerohead.mobile.data.*
import app.zerohead.mobile.lib.*
import app.zerohead.mobile.model.Agent
import app.zerohead.mobile.model.AgentFallback
import app.zerohead.mobile.parts.*
import app.zerohead.mobile.shared.ModelChoice
import app.zerohead.mobile.shared.ModelRow
import app.zerohead.mobile.shell.Here
import kotlinx.serialization.json.*

private fun fallbackLabel(target: AgentFallback): String {
    val paid = target.provider == "openrouter" || target.model?.startsWith("openrouter/") == true && target.adapter in listOf("pi", "opencode")
    val tool = if (paid) "OpenRouter" else adapterLabel(target.adapter)
    val details = listOfNotNull(target.model?.let { if (paid && target.provider == null) it.removePrefix("openrouter/") else it },
        target.effort?.let { effortLabels[it] ?: it })
    return if (details.isEmpty()) tool else "$tool (${details.joinToString(" · ")})"
}

@Composable
internal fun FallbackLine(here: Here, agent: Agent, defaults: List<AgentFallback>, retired: Boolean, saved: (Agent) -> Unit) {
    var open by remember(agent.id) { mutableStateOf(false) }
    val summary = when {
        agent.fallbackMode == "off" -> "Off"
        agent.fallbackMode == "custom" || agent.fallbackChain.isNotEmpty() -> agent.fallbackChain.joinToString(" → ", transform = ::fallbackLabel).ifEmpty { "None" }
        else -> "Follows company default (${defaults.joinToString(" → ", transform = ::fallbackLabel).ifEmpty { "none" }})"
    }
    Label("Fallback models")
    Text(summary)
    if (!retired) PlainButton("Edit fallback models") { open = true }
    if (open) FallbackSheet(here, agent, defaults, { open = false }, saved)
}

@Composable
private fun FallbackSheet(here: Here, agent: Agent, defaults: List<AgentFallback>, close: () -> Unit, saved: (Agent) -> Unit) {
    val work = rememberWork()
    val initial = agent.fallbackMode ?: if (agent.fallbackChain.isNotEmpty()) "custom" else "inherit"
    var mode by remember { mutableStateOf(initial) }
    var chain by remember { mutableStateOf(agent.fallbackChain.ifEmpty { defaults }) }
    var problem by remember { mutableStateOf<String?>(null) }
    val available = toolSpecs.keys.filterNot { it == "http" || it == "process" }
    val routerTool = listOf("pi", "opencode").firstOrNull { kind -> here.all.tools.value.orEmpty().any { it.harness == kind && it.state == "connected" } }
    val choices = available.map { Option(it, adapterLabel(it)) } + listOfNotNull(routerTool?.let { Option("openrouter", "OpenRouter") })
    Sheet("Fallback models", close, busy = work.busy, error = problem ?: work.error,
        out = { PlainButton("Cancel", enabled = !work.busy, onClick = close) },
        main = {
            MainButton("Save", enabled = !work.busy) {
                val targets = if (mode == "custom") chain else emptyList()
                val effective = targets.map { Triple(it.adapter, it.model.orEmpty().lowercase(), it.provider) }
                val primary = agent.adapterConfig as? JsonObject ?: JsonObject(emptyMap())
                problem = when {
                    mode == "custom" && targets.isEmpty() -> "Add a fallback model or choose another mode."
                    effective.distinct().size < effective.size -> "A fallback model is listed twice."
                    targets.any { it.adapter == agent.adapter && it.model.orEmpty().equals(primary.setting("model"), true) && it.provider.orEmpty() == primary.setting("provider") } ->
                        "A fallback must differ from the primary tool and model."
                    targets.any { it.provider == "openrouter" && slugProblem(it.model.orEmpty()) != null } -> "Choose an OpenRouter model."
                    else -> null
                }
                if (problem == null) {
                    if (mode == initial && targets == agent.fallbackChain) close() else work.run {
                        saved(here.api.agents.update(agent.id, buildJsonObject {
                            put("fallback_mode", mode)
                            put("fallback_chain", JsonArray(targets.map { target -> buildJsonObject {
                                put("adapter", target.adapter)
                                target.model?.let { put("model", it) }
                                target.provider?.let { put("provider", it) }
                                target.effort?.let { put("effort", it) }
                            } }))
                        }))
                        close()
                    }
                }
            }
        },
    ) {
        PickRow("Fallback models", listOf(Option("inherit", "Follow company default"), Option("custom", "Use a custom chain"), Option("off", "Off")),
            mode, { mode = it }, enabled = !work.busy)
        Note("If its tool is signed out, rate-limited or reaches its usage window, the next available model is tried.")
        if (mode == "custom") {
            chain.forEachIndexed { index, target ->
                fun update(value: AgentFallback) { chain = chain.toMutableList().apply { set(index, value) } }
                val slug = if (target.provider == "openrouter") target.model else target.model?.takeIf { it.startsWith("openrouter/") }?.removePrefix("openrouter/")
                val key = if (target.provider == "openrouter" || slug != null) "openrouter" else target.adapter
                PickRow("Tool ${index + 1}", choices, key, { kind ->
                    if (kind == "openrouter" && routerTool != null) update(AgentFallback(routerTool, provider = "openrouter"))
                    else update(AgentFallback(kind))
                }, enabled = !work.busy)
                ModelRow(here, "Model ${index + 1}", key, ModelChoice(if (key == "openrouter") slug else target.model, target.effort), !work.busy) { model ->
                    update(if (key != "openrouter" || target.adapter == "pi") target.copy(model = model.model, effort = model.effort)
                        else target.copy(model = model.model?.let { "openrouter/$it" }, provider = null, effort = model.effort))
                }
                Actions {
                    if (index > 0) PlainButton("Move up", enabled = !work.busy) {
                        chain = chain.toMutableList().apply { add(index - 1, removeAt(index)) }
                    }
                    if (index < chain.lastIndex) PlainButton("Move down", enabled = !work.busy) {
                        chain = chain.toMutableList().apply { add(index + 1, removeAt(index)) }
                    }
                    PlainButton("Remove fallback ${index + 1}", enabled = !work.busy) { chain = chain.filterIndexed { at, _ -> at != index } }
                }
                Hairline()
            }
            if (chain.size < 5) OutlineButton("Add fallback", enabled = !work.busy) {
                val kind = available.firstOrNull { candidate -> candidate != agent.adapter && chain.none { it.adapter == candidate } }
                    ?: available.first()
                chain = chain + AgentFallback(kind)
            }
        }
    }
}
