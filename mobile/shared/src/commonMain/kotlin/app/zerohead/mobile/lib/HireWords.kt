package app.zerohead.mobile.lib

import app.zerohead.mobile.model.FallbackTarget
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Any value as words. A secret is only `{"set": true}` here already. */
fun plainValue(value: JsonElement): String = when (value) {
    is JsonObject -> value.entries.joinToString("\n") { (key, inner) -> "${key.replace('_', ' ')}: ${plainValue(inner)}" }
    is JsonArray -> value.joinToString(", ") { plainValue(it) }
    is JsonPrimitive -> when (val text = value.contentOrNull) {
        "true" -> "On"
        "false" -> "Off"
        null -> "none"
        else -> text
    }
}

/** "Every 30 min". */
fun heartbeatWords(seconds: Long): String = "Every " + when {
    seconds == 3600L -> "hour"
    seconds % 3600 == 0L -> "${seconds / 3600} h"
    seconds % 60 == 0L -> "${seconds / 60} min"
    else -> "$seconds s"
}

private val SAID = setOf("name", "title", "adapter", "model", "team_id", "team_name", "heartbeat_interval_s", "trust", "instructions", "reason", "agent_id",
    "can_edit_own_instructions", "use_all_connectors", "fallback_mode", "fallback_chain", "workspace_mode", "paused", "project_ids", "default_project_id", "adapter_config")

/**
 * The new agent an agent asks for, a line for each thing (`web/src/lib/hiring.ts`). Its first
 * instructions and the reason go apart. What this app has no words for is under its own name, so
 * nothing is left out.
 */
fun hireLines(hire: JsonObject, projectName: (String) -> String?): List<Pair<String, String>> = buildList {
    val adapter = hire.text("adapter").orEmpty()
    add("Name" to hire.text("name").orEmpty())
    add("Role" to hire.text("title").orEmpty())
    add("Tool" to adapterLabel(adapter) + hire.text("model")?.let { ", model $it" }.orEmpty())
    (hire.text("team_name") ?: hire.text("team_id"))?.let { add("Team" to it) }
    val standard = hire.text("default_project_id")
    val projects = hire.words("project_ids")
    if (projects.isNotEmpty()) add("Projects" to projects.joinToString(", ") { (projectName(it) ?: it) + if (it == standard) " (default)" else "" })
    else standard?.let { add("Default project" to (projectName(it) ?: it)) }
    hire.millis("heartbeat_interval_s")?.let { add("Wakes" to heartbeatWords(it)) }
    hire.text("trust")?.let { add("Memory trust" to if (it == "trusted") "Trusted" else "Low") }
    hire["can_edit_own_instructions"].said()?.let { add("Can change its own instructions" to it) }
    hire["use_all_connectors"].said()?.let { add("Uses every connector" to it) }
    val chain = hire.objects("fallback_chain").map {
        fallbackLabel(FallbackTarget(it.text("adapter").orEmpty(), it.text("model"), it.text("provider"), it.text("effort")))
    }.joinToString(" → ")
    when (val mode = hire.text("fallback_mode")) {
        null -> if (chain.isNotEmpty()) add("Fallback" to chain)
        "off" -> add("Fallback" to "Off")
        "custom" -> add("Fallback" to chain.ifEmpty { "None" })
        "inherit" -> add("Fallback" to "Follows company default" + if (chain.isEmpty()) "" else " ($chain)")
        else -> add("Fallback" to listOf(mode, chain).filter(String::isNotEmpty).joinToString(": "))
    }
    hire.text("workspace_mode")?.let { add("Workspace" to (workspaceWords[it] ?: it)) }
    if (hire.flag("paused")) add("Starts paused" to "Yes")
    hire.objectAt("adapter_config")?.let { config ->
        val spec = toolSpecs[adapter]
        for ((key, value) in config) {
            if (key == "model" || value == JsonNull || value == JsonPrimitive("")) continue
            if (key == "env" || key == "headers") {
                val secrets = (value as? JsonObject)?.keys.orEmpty().sorted()
                if (secrets.isNotEmpty()) add((if (key == "env") "Environment" else "Headers") to secrets.joinToString(", "))
            } else add((spec?.fields?.firstOrNull { it.key == key }?.label ?: capitalize(key.replace('_', ' '))) to plainValue(value))
        }
    }
    for ((key, value) in hire) if (key !in SAID && value != JsonNull) add(capitalize(key.replace('_', ' ')) to plainValue(value))
}

private fun JsonElement?.said(): String? = this?.takeUnless { it == JsonNull }?.let(::plainValue)
