package app.zerohead.mobile.screens.team

import androidx.compose.runtime.*
import app.zerohead.mobile.data.*
import app.zerohead.mobile.lib.*
import app.zerohead.mobile.model.Agent
import app.zerohead.mobile.model.AgentFallback
import app.zerohead.mobile.parts.*
import app.zerohead.mobile.screens.spending.SpendingRoute
import app.zerohead.mobile.shared.ModelChoice
import app.zerohead.mobile.shared.ModelRow
import app.zerohead.mobile.shell.Here
import kotlinx.serialization.json.*

private fun paidFallback(target: AgentFallback): Boolean =
    target.provider == "openrouter" || target.model?.startsWith("openrouter/") == true && target.adapter in listOf("pi", "opencode")

internal fun fallbackLabel(target: AgentFallback): String {
    val paid = paidFallback(target)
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
    val effective = when {
        agent.fallbackMode == "off" -> emptyList()
        agent.fallbackMode == "custom" || agent.fallbackChain.isNotEmpty() -> agent.fallbackChain
        else -> defaults
    }
    if (effective.isNotEmpty() && !retired) FallbackInUse(here, agent, effective.first())
    if (open) FallbackSheet(here, agent, defaults, { open = false }, saved)
}

@Composable
private fun FallbackInUse(here: Here, agent: Agent, target: AgentFallback) {
    val cooldowns = rememberLive(here.computer, "usage/cooldowns", SpendingChanges::cooldowns) { here.computer.usage.cooldowns() }
    val windows = rememberLive(here.computer, "usage/windows", SpendingChanges::windows) { here.computer.usage.windows() }
    val model = (agent.adapterConfig as? JsonObject)?.setting("model").orEmpty().trim().lowercase()
    val now = here.all.now
    val cooldown = cooldowns.value.orEmpty().filter {
        it.adapter == agent.adapter && (it.modelKey.isEmpty() || it.modelKey == model) && it.untilAt > now
    }.maxByOrNull { it.untilAt }
    val full = windows.value.orEmpty().firstOrNull { it.adapter == agent.adapter && (windowHoldEnd(it) ?: 0) > now }
    if (cooldown == null && full == null) return
    val label = adapterLabel(agent.adapter)
    val detail = if (cooldown != null) "$label is on cooldown until ${clockTime(cooldown.untilAt, now)}." else {
        val until = full?.resetsAt?.let { " until ${clockTime(it, now)}" }.orEmpty()
        "$label's usage window is full$until."
    }
    val work = rememberWork()
    Note("Using fallback: ${fallbackLabel(target)}. $detail")
    if (cooldown != null) {
        if (here.levels.hasRemoteSettings) TextLink("Try primary now") {
            work.run {
                here.computer.usage.clearCooldown(cooldown.adapter, cooldown.modelKey)
                cooldowns.refresh()
            }
        } else Note(ON_THE_COMPUTER)
        Trouble(work.error)
    }
}

@Composable
private fun FallbackSheet(here: Here, agent: Agent, defaults: List<AgentFallback>, close: () -> Unit, saved: (Agent) -> Unit) {
    val work = rememberWork()
    val initial = agent.fallbackMode ?: if (agent.fallbackChain.isNotEmpty()) "custom" else "inherit"
    var mode by remember { mutableStateOf(initial) }
    var chain by remember { mutableStateOf(agent.fallbackChain.ifEmpty { defaults }) }
    var problem by remember { mutableStateOf<String?>(null) }
    var confirmingPaid by remember { mutableStateOf<List<AgentFallback>?>(null) }
    suspend fun submit(targets: List<AgentFallback>) {
        saved(here.api.agents.update(agent.id, buildJsonObject {
            put("fallback_mode", mode)
            put("fallback_chain", JsonArray(targets.map { target ->
                buildJsonObject {
                    put("adapter", target.adapter)
                    target.model?.let { put("model", it) }
                    target.provider?.let { put("provider", it) }
                    target.effort?.let { put("effort", it) }
                }
            }))
        }))
        close()
    }
    val pending = confirmingPaid
    if (pending != null) {
        val names = pending.filter(::paidFallback).joinToString(", ", transform = ::fallbackLabel)
        val hasStop = here.all.budgets.value?.budgets.orEmpty().any {
            it.hardStop && (it.scope == "company" || it.agentId == agent.id || it.teamId != null && it.teamId == agent.teamId)
        }
        ConfirmSheet(
            "Add paid fallback?",
            "$names charges your OpenRouter balance. Your monthly budgets in zerohead still apply." +
                if (hasStop) "" else " No hard-stop monthly budget is set yet.",
            "Add paid fallback", { confirmingPaid = null },
        ) { submit(pending) }
        return
    }
    val asks = canAskFirst(agent.adapter) && (agent.adapterConfig as? JsonObject)?.setting("permission") == "ask"
    // An agent that asks first never goes on with a tool that cannot ask.
    val available = (toolsToOffer(here.all.tools.value, agent.adapter) + agent.fallbackChain.map { it.adapter }).distinct()
        .filter { isAgentTool(it) && (!asks || promisesToAsk(it)) }
    val routerTool = listOf("pi", "opencode").firstOrNull { kind -> here.all.tools.value.orEmpty().any { it.harness == kind && it.state == "connected" } }
    val choices = available.map { Option(it, toolName(it, here.all.tools.value)) } + listOfNotNull(routerTool?.let { Option("openrouter", "OpenRouter") })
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
                    when {
                        mode == initial && targets == agent.fallbackChain -> close()
                        agent.adapter in listOf("claude_code", "codex", "cursor", "antigravity") &&
                            targets.any { paidFallback(it) && it !in agent.fallbackChain } -> confirmingPaid = targets
                        else -> work.run { submit(targets) }
                    }
                }
            }
        },
    ) {
        PickRow("Fallback models", listOf(Option("inherit", "Follow company default"), Option("custom", "Use a custom chain"), Option("off", "Off")),
            mode, { mode = it }, enabled = !work.busy)
        Note("If its tool is signed out, rate-limited or reaches its usage window, the next available model is tried.")
        if (asks) Note("${agent.name} asks you before it does something. Only tools that promise to ask are tried in its place. Without one it waits for its own.")
        if (chain.any(::paidFallback)) TextLink("Set a monthly budget") { close(); here.go(SpendingRoute) }
        if (mode == "custom") {
            if (chain.any { it.adapter != agent.adapter }) Note("Settings of ${adapterLabel(agent.adapter)}, such as blocked tools, do not carry over to another tool.")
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
