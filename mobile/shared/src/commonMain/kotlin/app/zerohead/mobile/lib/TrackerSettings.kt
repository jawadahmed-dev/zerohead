package app.zerohead.mobile.lib

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.math.roundToInt

internal data class TrackerProvider(val id: String, val name: String, val container: String, val credential: String, val webhookHeader: String)

internal val trackerProviders = listOf(
    TrackerProvider("linear", "Linear", "Team or project", "Personal API key (lin_api_…) or OAuth access token.", "Linear-Signature"),
    TrackerProvider("clickup", "ClickUp", "List", "Personal API token (pk_…) or OAuth access token.", "X-Signature"),
)

internal val trackerStatuses = linkedMapOf(
    "backlog" to "Backlog", "todo" to "Todo", "in_progress" to "In progress",
    "in_review" to "In review", "blocked" to "Blocked", "done" to "Done",
)

internal fun trackerContainerPath(container: JsonObject): String =
    (container.objects("parents").mapNotNull { it.word("name") } + container.word("name").orEmpty())
        .filter(String::isNotBlank).joinToString(" / ")

internal fun trackerPollSeconds(value: String, minutes: Boolean): Int? {
    val parsed = value.trim().toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 } ?: return null
    return (if (minutes) parsed * 60 else parsed).roundToInt().takeIf { it in 30..3600 }
}

internal fun trackerWebhookPath(result: JsonObject): String? =
    result.word("webhook_path")?.takeIf { it.startsWith("/api/webhooks/trackers/") && '…' !in it }

internal fun trackerSyncWords(report: JsonObject): String {
    val metrics = mapOf(
        "pulled_created" to "new", "pulled_updated" to "updated", "pushed_count" to "pushed",
        "queued_approvals" to "queued for approval", "skipped_echoes" to "echoes skipped",
    )
    return metrics.mapNotNull { (field, label) -> report.number(field)?.takeIf { it > 0 }?.let { "$it $label" } }
        .joinToString(" · ").ifEmpty { "No changes on last pass." }
}

internal data class TrackerStateChoice(val id: String, val name: String, val type: String?, val label: String = name)

internal fun trackerStateChoices(containers: List<JsonObject>, saved: List<JsonObject>): List<TrackerStateChoice> {
    val options = containers.flatMap { container ->
        container.objects("states").mapNotNull {
            val id = it.word("id") ?: return@mapNotNull null
            val name = it.word("name") ?: id
            TrackerStateChoice(id, name, it.word("state_type"), if (containers.size > 1) "$name — ${trackerContainerPath(container)}" else name)
        }
    }
    val previous = saved.mapNotNull {
        val id = it.word("external_state_id") ?: return@mapNotNull null
        TrackerStateChoice(id, it.word("external_state_name") ?: id, it.word("external_state_type"))
    }
    return (options + previous).distinctBy { it.id }
}

internal fun trackerMappedState(rows: List<JsonObject>, status: String, target: TrackerStateChoice?): List<JsonObject> {
    val others = rows.filter { it.word("task_status") != status && it.word("external_state_id") != target?.id }
    if (target == null) return others
    return others + buildJsonObject {
        put("task_status", status)
        put("external_state_id", target.id)
        put("external_state_name", target.name)
        target.type?.let { put("external_state_type", it) }
    }
}

internal fun trackerSameStatusRows(left: List<JsonObject>, right: List<JsonObject>): Boolean =
    left.sortedBy { it.word("task_status") } == right.sortedBy { it.word("task_status") }

internal fun trackerMappingInput(mapping: JsonObject): JsonObject = buildJsonObject {
    for (key in listOf("external_container_id", "external_container_name", "external_container_kind", "project_id",
        "assignee_agent_id", "assignee_team_id", "default_priority", "status_map_override")) {
        mapping[key]?.takeUnless { it == kotlinx.serialization.json.JsonNull }?.let { put(key, it) }
    }
}

internal fun trackerSameMappings(left: List<JsonObject>, right: List<JsonObject>): Boolean {
    if (left.size != right.size) return false
    return left.zip(right).all { (before, after) ->
        before - "status_map_override" == after - "status_map_override" &&
            trackerSameStatusRows(before.objects("status_map_override"), after.objects("status_map_override"))
    }
}
