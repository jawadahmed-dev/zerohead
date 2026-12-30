package app.zerohead.mobile.lib

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlin.math.abs

/* The steps of a plan in words, a port of `web/src/components/ui-blocks/format.ts`. */

/** Said instead of Approve or Apply where a request has something this app does not know. */
const val UPDATE_TO_ANSWER = "Update zerohead to answer this."

class PlanText(val label: String, val value: String, val clears: Boolean = false)

/** One step: what it does, the rest of it in a line, and every word that it would save. */
class PlanStep(val title: String, val detail: String? = null, val texts: List<PlanText> = emptyList())

/** The names behind the IDs of a plan. Null where one is not known. */
class PlanNames(
    val agent: (String) -> String? = { null },
    val team: (String) -> String? = { null },
    /** "#14 Fix the login redirect". */
    val task: (String) -> String? = { null },
    val routine: (String) -> String? = { null },
    val connector: (String) -> String? = { null },
    val project: (String) -> String? = { null },
)

private val POLICIES = mapOf(
    "agents_edit_own_instructions" to "agents editing their own instructions",
    "granular_connector_access" to "granular connector access",
)
private val NOTIFIES = mapOf("each_time" to "notify each time", "only_when_needed" to "notify only when needed", "never" to "no routine notifications")

/** A step or a part of one that this app cannot read whole. */
private class Unread : Exception()

/**
 * Reads one object and remembers what was read of it. What is left over at the end was not put into
 * words, so nobody may say yes to it.
 */
private class Reader(private val from: JsonObject) {
    private val read = mutableSetOf<String>()

    private fun at(name: String) = from[name].also { read += name }?.takeUnless { it == JsonNull }

    fun text(name: String): String? = at(name)?.let { (it as? JsonPrimitive)?.contentOrNull ?: throw Unread() }
    fun need(name: String): String = text(name) ?: throw Unread()
    fun flag(name: String): Boolean? = at(name)?.let { (it as? JsonPrimitive)?.booleanOrNull ?: throw Unread() }
    fun number(name: String): Long = (at(name) as? JsonPrimitive)?.longOrNull ?: throw Unread()
    fun part(name: String): Reader = Reader(at(name) as? JsonObject ?: throw Unread())
    fun parts(name: String): List<Reader> = (at(name) as? JsonArray ?: throw Unread()).map { Reader(it as? JsonObject ?: throw Unread()) }
    fun words(name: String): List<String>? = at(name)?.let { all ->
        (all as? JsonArray ?: throw Unread()).map { (it as? JsonPrimitive)?.contentOrNull ?: throw Unread() }
    }

    fun <T> done(value: T): T = if (from.any { (name, value) -> name !in read && value != JsonNull }) throw Unread() else value
}

/** Null when it has anything this app does not know: then the plan can only be dismissed. */
fun planStep(op: JsonObject, names: PlanNames): PlanStep? = try {
    val reader = Reader(op)
    reader.done(read(reader, names))
} catch (_: Unread) {
    null
}

private fun line(vararg parts: String?): String? = parts.filterNot { it.isNullOrEmpty() }.joinToString(" · ").ifEmpty { null }

private fun changed(what: String, value: String) = if (value.isEmpty()) "$what (empty)" else "$what $value"

private fun read(op: Reader, names: PlanNames): PlanStep {
    fun agent(name: String) = op.text(name)?.let { names.agent(it) ?: it }
    fun team(name: String) = op.text(name)?.let { names.team(it) ?: it }
    return when (op.need("op")) {
        "create_team" -> PlanStep(
            "Create team ${op.need("name")}",
            line(team("parent_team_id")?.let { "inside $it" }, agent("manager_agent_id")?.let { "under $it" }),
        )
        "create_agent" -> PlanStep(
            "Hire agent ${op.need("name")}",
            line(
                op.need("role"), adapterLabel(op.need("adapter")), op.text("model")?.ifEmpty { "model (empty)" }, op.text("effort")?.let { "$it effort" },
                team("team_id")?.let { "team $it" }, agent("manager_agent_id")?.let { "reports to $it" }, "starts paused".takeIf { op.flag("paused") == true },
            ),
            listOf(PlanText("Instructions", op.need("instructions"))),
        )
        "update_agent" -> {
            val patch = op.part("patch")
            val instructions = patch.text("instructions")
            val step = PlanStep(
                "Update agent ${agent("agent_id") ?: throw Unread()}",
                line(
                    patch.text("name")?.let { changed("rename to", it) }, patch.text("role")?.let { changed("role", it) },
                    patch.text("model")?.let { changed("model", it) }, patch.text("effort")?.let { "$it effort" },
                    patch.text("team_id")?.let { "team ${names.team(it) ?: it}" }, patch.flag("paused")?.let { if (it) "pause" else "resume" },
                    instructions?.let { if (it.isEmpty()) "clear instructions" else "replace instructions" },
                ),
                listOfNotNull(instructions?.let { PlanText("Instructions", it, clears = true) }),
            )
            patch.done(step)
        }
        "create_task" -> {
            val who = agent("assignee_agent_id")
            val team = team("assignee_team_id")
            PlanStep(
                "Create task: ${op.need("title")}",
                line(
                    who?.let { "for $it" }, team?.let { "for team $it" }, op.text("project_id")?.let { "project ${names.project(it) ?: it}" },
                    op.text("priority")?.let { "$it priority" },
                ),
                listOfNotNull(op.text("description")?.let { PlanText("Description", it) }),
            )
        }
        "update_task" -> PlanStep(
            "Update task ${op.need("task_id").let { names.task(it) ?: "task $it" }}",
            line(
                op.text("status")?.let { "status ${taskStatus(it)}" }, agent("assignee_agent_id")?.let { "assign to $it" },
                team("assignee_team_id")?.let { "assign to team $it" },
            ),
        )
        "create_routine" -> {
            val schedule = op.part("schedule")
            val zone = op.text("time_zone") ?: "UTC"
            val whenWords = when (val kind = schedule.need("kind")) {
                "daily", "weekdays" -> {
                    val times = listOf(schedule.need("at")) + schedule.words("also").orEmpty()
                    if (timeProblem(times) != null) throw Unread()
                    val days = if (kind == "daily") "daily" else schedule.words("days")?.takeIf { it.isNotEmpty() }
                        ?.joinToString(", ") { weekdayWords[it] ?: throw Unread() } ?: throw Unread()
                    "$days at ${times.joinToString(", ")} $zone"
                }
                "every_hours" -> schedule.number("hours").let { if (it == 1L) "every hour" else "every ${it}h" }
                else -> throw Unread()
            }
            PlanStep(
                "Create routine ${op.need("name")}",
                line(schedule.done(whenWords), agent("assignee_agent_id") ?: throw Unread(), op.text("notify")?.let { NOTIFIES[it] ?: throw Unread() }),
                listOf(PlanText("Routine prompt", op.need("prompt"))),
            )
        }
        "toggle_routine" -> PlanStep(
            "${if (op.flag("paused") ?: throw Unread()) "Pause" else "Resume"} routine ${op.need("routine_id").let { names.routine(it) ?: it }}",
        )
        "set_budget" -> {
            val target = op.text("target_id")
            val whose = when (op.need("scope")) {
                "company" -> "company"
                "agent" -> target?.let { names.agent(it) ?: it } ?: "agent"
                "team" -> target?.let { names.team(it) ?: it } ?: "team"
                else -> throw Unread()
            }
            PlanStep("Set $whose budget to ${aMonth(op.number("monthly_limit_cents"))}")
        }
        "toggle_connector_tool" -> PlanStep(
            "${if (op.flag("disabled") ?: throw Unread()) "Disable" else "Enable"} tool ${op.need("tool_name")} on " +
                op.need("connector_id").let { names.connector(it) ?: it },
        )
        "save_lens" -> PlanStep(
            "Save view “${op.need("title")}”", op.text("description"),
            op.parts("sections").mapIndexed { i, section -> PlanText("Section ${i + 1}", section.done(lensSection(section, names))) },
        )
        "update_company_policy" -> PlanStep("${if (op.flag("enabled") ?: throw Unread()) "Enable" else "Disable"} ${POLICIES[op.need("field")] ?: throw Unread()}")
        else -> throw Unread()
    }
}

private fun lensSection(section: Reader, names: PlanNames): String = when (section.need("kind")) {
    "filtered_tasks" -> "Up to ${section.number("limit")} tasks · ${section.words("status").orEmpty().joinToString(", ", transform = ::taskStatus).ifEmpty { "All statuses" }} · " +
        (section.text("team_id")?.let { names.team(it) ?: it } ?: "All teams")
    "team_budget_summary" -> "Team budgets · ${section.words("team_ids")?.joinToString(", ") { names.team(it) ?: it } ?: "All teams"}"
    "agent_roster" -> "Agent roster · ${section.need("filter")}"
    "routine_schedule" -> if (section.flag("include_paused") ?: throw Unread()) "All routines" else "Active routines"
    "spend_comparison" -> "Compare agent spend over ${section.number("days")}-day periods"
    else -> throw Unread()
}

/** "$1,250/mo", with cents only where there are some. */
private fun aMonth(cents: Long): String {
    val whole = abs(cents)
    val rest = (whole % 100).toInt()
    return (if (cents < 0) "-" else "") + "$" + countTokens(whole / 100) + (if (rest == 0) "" else ".${rest.toString().padStart(2, '0')}") + "/mo"
}

/** What became of one step after a plan was applied. */
class PlanResult(val index: Int, val status: String, val approval: String?, val message: String?, val kind: String?, val id: String?) {
    val word: String get() = when (status) {
        "succeeded" -> if (approval != null) "Approval requested" else "Applied"
        "failed" -> "Failed"
        else -> "Skipped"
    }
}

fun planResults(resolution: JsonObject?): List<PlanResult> =
    resolution?.objectAt("result")?.objects("steps").orEmpty().map { step ->
        val entity = step.objectAt("entity")
        PlanResult(
            (step["index"] as? JsonPrimitive)?.intOrNull ?: 0, step.word("status").orEmpty(), step.word("approval_id"),
            step.word("message"), entity?.word("kind"), entity?.word("id"),
        )
    }

/** "Applied 2 changes · 1 approval requested". */
fun planSummary(results: List<PlanResult>): String {
    val asked = results.count { it.status == "succeeded" && it.approval != null }
    val applied = results.count { it.status == "succeeded" } - asked
    val failed = results.count { it.status == "failed" }
    return line(
        "Applied $applied ${if (applied == 1) "change" else "changes"}".takeIf { applied > 0 },
        "$asked ${if (asked == 1) "approval" else "approvals"} requested".takeIf { asked > 0 },
        "$failed failed".takeIf { failed > 0 },
    ) ?: "No changes applied"
}

/** What changed since a plan was written, a line for each. */
fun planDrift(drift: JsonObject): List<String> = drift.objects("entries").map {
    "${it.word("entity").orEmpty()} ${if (it.flag("missing")) "no longer exists" else "was updated"}"
}
