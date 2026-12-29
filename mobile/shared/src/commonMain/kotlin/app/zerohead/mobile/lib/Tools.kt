package app.zerohead.mobile.lib

import app.zerohead.mobile.model.Agent
import app.zerohead.mobile.model.Connector
import app.zerohead.mobile.model.HarnessInfo
import app.zerohead.mobile.model.Trigger
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/* What agents need from the computer, as `web/src/lib/{harness,openrouter,triggers,appSignIn}.ts`. */

/** A program the owner named by its path. zerohead knows nothing about it. */
const val OTHER_PROGRAM = "acp_other"

/** Everything that runs agents but a web service or a script. */
fun isAgentTool(adapter: String): Boolean = adapter in ADAPTER_LABELS && adapter != "http" && adapter != "process"

/** The tools one adapter drives. They have the same few settings, and can ask before they do something. */
fun canAskFirst(adapter: String): Boolean = adapter.startsWith("acp_")

/** The tools with a mode in which they ask. Grok Build, GitHub Copilot and an unknown program ask only what they like. */
fun promisesToAsk(adapter: String): Boolean = adapter in setOf("acp_gemini", "acp_goose", "acp_qwen", "acp_kimi", "acp_vibe")

/** The tools to choose from: those everybody can have, and of the newer ones those that are connected, or [current]. */
fun toolsToOffer(tools: List<HarnessInfo>?, current: String? = null): List<String> = toolSpecs.keys.filter { kind ->
    !canAskFirst(kind) || kind == current || tools.orEmpty().any { it.harness == kind && it.state == "connected" }
}

/** A tool's name. A program the owner named goes by the name it gives itself. */
fun toolName(adapter: String, tools: List<HarnessInfo>?): String =
    (if (adapter == OTHER_PROGRAM) tools?.firstOrNull { it.harness == adapter }?.label else null) ?: adapterLabel(adapter)

/** The tool an agent waits for, or null. Unknown is not waiting. */
fun waitingFor(agent: Agent, tools: List<HarnessInfo>?): HarnessInfo? =
    tools?.takeIf { isAgentTool(agent.adapter) }?.firstOrNull { it.harness == agent.adapter }?.takeIf { it.state != "connected" }

/** The tools whose own words for a missing sign-in are known. The others run on keys. */
private val SIGNS_IN = setOf("claude_code", "codex", "cursor", "antigravity")
private val SIGNED_OUT = Regex(
    "not (logged|signed) in|not authenticated|authentication required|login required|run /login|agy login|(token|session) (has )?expired",
    RegexOption.IGNORE_CASE,
)

/** Whether a run failed because its tool is not signed in, by the words of the tool. */
fun saysSignedOut(adapter: String?, error: String?): Boolean = error != null && (adapter in SIGNS_IN || adapter?.let(::canAskFirst) == true) && SIGNED_OUT.containsMatchIn(error)

/** What to do about a tool that zerohead cannot sign him in to. */
fun signInAdvice(tool: HarnessInfo): String? = if (tool.check?.signIn != "not_signed_in") null
else if (tool.program.isEmpty()) "${tool.label} is not signed in, so your bots cannot answer with it yet. Sign in to it on the computer, the way its maker says. Then press Check again under Details."
else "${tool.label} is not signed in, so your bots cannot answer with it yet. On the computer, open a terminal, type ${tool.program} and sign in. Then press Check again under Details."

/** Whether the owner can be offered a sign-in: it is missing, or the tool cannot say. */
fun offersSignIn(tool: HarnessInfo): Boolean =
    tool.check?.signIn == "not_signed_in" || tool.canSignIn && canAskFirst(tool.harness) && tool.check?.signIn == "unknown"

/** What a tool can do, as far as it said. */
fun abilityWords(tool: HarnessInfo): String? = tool.abilities?.let {
    listOf(if (it.pictures) "It can look at pictures." else "It cannot look at pictures.",
        if (it.goesOn) "It can go on with a conversation of before." else "It begins each run anew. zerohead tells it what was said before.").joinToString(" ")
}

/** The words behind the path of a program: one for each space, and what is in quotes stays together. */
fun wordsBehind(text: String): List<String> =
    Regex("\"([^\"]*)\"|(\\S+)").findAll(text).map { it.groupValues[1].ifEmpty { it.groupValues[2] } }.filter(String::isNotBlank).toList()

/** The tool a first bot answers with: a connected one, and one known to be signed out only when there is no other. */
fun firstTool(tools: List<HarnessInfo>?): HarnessInfo? {
    val connected = tools.orEmpty().filter { it.state == "connected" && !it.missing }
    return connected.firstOrNull { it.check?.signIn != "not_signed_in" } ?: connected.firstOrNull()
}

class UnconnectedTool(val tool: HarnessInfo, val agents: List<Agent>)

/** The tools that active agents wait for, one entry each. */
fun unconnectedTools(agents: List<Agent>, tools: List<HarnessInfo>?): List<UnconnectedTool> =
    tools.orEmpty().filter { it.state != "connected" }.mapNotNull { tool ->
        agents.filter { it.status == "active" && it.adapter == tool.harness }.takeIf { it.isNotEmpty() }?.let { UnconnectedTool(tool, it) }
    }

/**
 * Who waits, and for how many runs: "Ada has 3 runs waiting for Claude Code. …", or without a count
 * "Ada waits for it and will not start a run." [whenWords] is what starts them.
 */
fun waitingWords(label: String, agents: List<Agent>, runs: Map<String, Int>, whenWords: String = "connect it"): String {
    val counted = agents.filter { (runs[it.id] ?: 0) > 0 }
    if (counted.isEmpty()) return "${nameList(agents.map { it.name })} ${if (agents.size == 1) "waits" else "wait"} for it and will not start a run."
    val parts = counted.map { agent -> runs.getValue(agent.id).let { "${agent.name} has $it ${if (it == 1) "run" else "runs"}" } }
    return "${nameList(parts)} waiting for $label. They start when you $whenWords; runs older than 7 days are dropped then."
}

private const val OPENROUTER = "openrouter/"

private fun text(config: JsonElement, key: String) = ((config as? JsonObject)?.get(key) as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

/** The OpenRouter model an agent runs on, or null when it does not use OpenRouter. */
fun openRouterModel(agent: Agent): String? {
    val model = text(agent.adapterConfig, "model")
    val named = model?.takeIf { it.startsWith(OPENROUTER) }?.removePrefix(OPENROUTER)
    return when (agent.adapter) {
        "pi" -> when (text(agent.adapterConfig, "provider")) {
            "openrouter" -> model.orEmpty()
            null -> named
            else -> null
        }
        "opencode" -> named
        else -> null
    }
}

/** Whether its runs need the computer's OpenRouter key. An agent's own key wins. */
fun needsInstallKey(agent: Agent): Boolean =
    openRouterModel(agent) != null && "OPENROUTER_API_KEY" !in ((agent.adapterConfig as? JsonObject)?.get("env") as? JsonObject).orEmpty()

/** The apps to sign in to again. One that is switched off can wait. */
fun connectorsToSignIn(connectors: List<Connector>): List<Connector> = connectors.filter { it.enabled && it.signIn?.needsSignIn == true }

/** Only a trigger that makes tasks and is not paused can be held. */
fun showsHold(trigger: Trigger): Boolean = trigger.held != null && trigger.rule == "create_task" && !trigger.paused

/** "Gmail: new email reached its limit of 30 tasks today". */
fun heldTriggerSentence(trigger: Trigger, app: String): String {
    val held = trigger.held?.let {
        "reached its limit of ${if (it.limit == 1) "1 task" else "${it.limit} tasks"} ${if (it.cap == "day") "today" else "this hour"}"
    }
    return "$app: ${trigger.name.replaceFirstChar(Char::lowercase)} ${held ?: "is held"}"
}
