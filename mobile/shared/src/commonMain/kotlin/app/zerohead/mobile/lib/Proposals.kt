package app.zerohead.mobile.lib

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

/** The names of what a plan is about, by ID. One without a name is said by its ID, as in the web app. */
class ProposalNames(
    val agents: Map<String, String> = emptyMap(),
    val teams: Map<String, String> = emptyMap(),
    val tasks: Map<String, String> = emptyMap(),
    val routines: Map<String, String> = emptyMap(),
    val connectors: Map<String, String> = emptyMap(),
    val projects: Map<String, String> = emptyMap(),
)

/** Words that go into the company as they are, so the owner reads all of them. */
data class ProposedText(val label: String, val value: String, val clears: Boolean = false)

data class ProposedStep(val summary: String, val detail: String? = null, val texts: List<ProposedText> = emptyList())

/** Every field each step can have. A step with another one is not put into a sentence: the sentence would leave it out. */
private val FIELDS = mapOf(
    "save_lens" to setOf("title", "description", "sections"),
    "create_team" to setOf("name", "parent_team_id", "manager_agent_id"),
    "create_agent" to setOf("name", "role", "adapter", "model", "effort", "manager_agent_id", "team_id", "instructions", "paused"),
    "update_agent" to setOf("agent_id", "patch"),
    "create_task" to setOf("title", "description", "assignee_agent_id", "assignee_team_id", "project_id", "priority"),
    "update_task" to setOf("task_id", "status", "assignee_agent_id", "assignee_team_id"),
    "create_routine" to setOf("name", "schedule", "prompt", "assignee_agent_id", "notify"),
    "toggle_routine" to setOf("routine_id", "paused"),
    "set_budget" to setOf("scope", "target_id", "monthly_limit_cents"),
    "toggle_connector_tool" to setOf("connector_id", "tool_name", "disabled"),
    "update_company_policy" to setOf("field", "enabled"),
)
private val PATCH = setOf("name", "role", "instructions", "model", "effort", "team_id", "paused")
private val SCHEDULES = mapOf("daily" to setOf("at"), "weekdays" to setOf("days", "at"), "every_hours" to setOf("hours"))
private val SECTIONS = mapOf(
    "filtered_tasks" to setOf("status", "team_id", "limit"),
    "team_budget_summary" to setOf("team_ids"),
    "agent_roster" to setOf("filter"),
    "routine_schedule" to setOf("include_paused"),
    "spend_comparison" to setOf("days"),
)
private val NOTIFY = mapOf("each_time" to "notify each time", "only_when_needed" to "notify only when needed", "never" to "no routine notifications")
private val POLICIES = mapOf(
    "agents_edit_own_instructions" to "agents editing their own instructions",
    "granular_connector_access" to "granular connector access",
)

private fun JsonObject.onlyHas(known: Set<String>?, kind: String) = known != null && all { (name, value) -> name == kind || name in known || value == JsonNull }
private fun JsonObject.has(name: String) = this[name].let { it != null && it != JsonNull }
private fun JsonObject.flag(name: String): Boolean? = when (text(name)) { "true" -> true; "false" -> false; else -> null }
private fun JsonObject.list(name: String): List<JsonElement>? = this[name] as? JsonArray
private fun JsonElement.word(): String = (this as? JsonPrimitive)?.contentOrNull ?: toString()
private fun joined(bits: List<String?>) = bits.filterNot { it.isNullOrEmpty() }.joinToString(" · ").ifEmpty { null }
private fun changed(name: String, value: String) = "$name ${value.ifEmpty { "(empty)" }}"

/** "$1,250/mo". */
fun centsAMonth(cents: Long): String {
    val all = if (cents < 0) -cents else cents
    val dollars = (all / 100).toString().reversed().chunked(3).joinToString(",").reversed()
    val rest = (all % 100).toInt()
    return "${if (cents < 0) "-" else ""}$$dollars${if (rest == 0) "" else ".${rest.toString().padStart(2, '0')}"}/mo"
}

/**
 * One step of a plan in words (`describeProposedAction` of the web app). Null when this app does not
 * know every part of it: then the step is shown as it came, because it is about to be approved.
 */
fun describeStep(step: JsonObject, names: ProposalNames): ProposedStep? {
    val op = step.text("op") ?: return null
    if (!step.onlyHas(FIELDS[op], "op")) return null
    fun need(name: String) = step.text(name)
    fun agent(id: String?) = id?.let { names.agents[it] ?: it }
    fun team(id: String?) = id?.let { names.teams[it] ?: it }
    return when (op) {
        "create_team" -> ProposedStep(
            "Create team ${need("name") ?: return null}",
            joined(listOf(team(need("parent_team_id"))?.let { "inside $it" }, agent(need("manager_agent_id"))?.let { "under $it" })),
        )
        "create_agent" -> ProposedStep(
            "Hire agent ${need("name") ?: return null}",
            joined(listOf(
                need("role"), need("adapter")?.let(::adapterLabel), need("model")?.let { it.ifEmpty { "model (empty)" } }, need("effort")?.let { "$it effort" },
                team(need("team_id"))?.let { "team $it" }, agent(need("manager_agent_id"))?.let { "reports to $it" }, "starts paused".takeIf { step.flag("paused") == true },
            )),
            listOf(ProposedText("Instructions", need("instructions") ?: return null)),
        )
        "update_agent" -> {
            val patch = step["patch"] as? JsonObject ?: return null
            if (!patch.onlyHas(PATCH, "op")) return null
            val instructions = patch.text("instructions")
            ProposedStep(
                "Update agent ${agent(need("agent_id")) ?: return null}",
                joined(listOf(
                    patch.text("name")?.let { changed("rename to", it) }, patch.text("role")?.let { changed("role", it) }, patch.text("model")?.let { changed("model", it) },
                    patch.text("effort")?.let { "$it effort" }, team(patch.text("team_id"))?.let { "team $it" }, patch.flag("paused")?.let { if (it) "pause" else "resume" },
                    instructions?.let { if (it.isEmpty()) "clear instructions" else "replace instructions" },
                )),
                listOfNotNull(instructions?.let { ProposedText("Instructions", it, clears = true) }),
            )
        }
        "create_task" -> ProposedStep(
            "Create task: ${need("title") ?: return null}",
            joined(listOf(
                agent(need("assignee_agent_id"))?.let { "for $it" } ?: team(need("assignee_team_id"))?.let { "for team $it" },
                need("project_id")?.let { "project ${names.projects[it] ?: it}" }, need("priority")?.let { "$it priority" },
            )),
            listOfNotNull(need("description")?.let { ProposedText("Description", it) }),
        )
        "update_task" -> {
            val task = need("task_id") ?: return null
            ProposedStep(
                "Update task ${names.tasks[task] ?: "task $task"}",
                joined(listOf(
                    need("status")?.let { "status ${taskStatus(it)}" },
                    agent(need("assignee_agent_id"))?.let { "assign to $it" } ?: team(need("assignee_team_id"))?.let { "assign to team $it" },
                )),
            )
        }
        "create_routine" -> ProposedStep(
            "Create routine ${need("name") ?: return null}",
            joined(listOf(schedule(step["schedule"] as? JsonObject) ?: return null, agent(need("assignee_agent_id")), need("notify")?.let { NOTIFY[it] ?: it })),
            listOf(ProposedText("Routine prompt", need("prompt") ?: return null)),
        )
        "toggle_routine" -> {
            val routine = need("routine_id") ?: return null
            ProposedStep("${if (step.flag("paused") ?: return null) "Pause" else "Resume"} routine ${names.routines[routine] ?: "routine $routine"}")
        }
        "set_budget" -> {
            val whose = when (need("scope")) {
                "company" -> "company"
                "agent" -> agent(need("target_id")) ?: "agent"
                "team" -> team(need("target_id")) ?: "team"
                else -> return null
            }
            ProposedStep("Set $whose budget to ${centsAMonth((step["monthly_limit_cents"] as? JsonPrimitive)?.longOrNull ?: return null)}")
        }
        "toggle_connector_tool" -> {
            val connector = need("connector_id") ?: return null
            ProposedStep("${if (step.flag("disabled") ?: return null) "Disable" else "Enable"} tool ${need("tool_name") ?: return null} on ${names.connectors[connector] ?: "connector $connector"}")
        }
        "save_lens" -> ProposedStep(
            "Save view “${need("title") ?: return null}”", need("description")?.ifEmpty { null },
            (step.list("sections") ?: return null).mapIndexed { at, section -> ProposedText("Section ${at + 1}", section(section as? JsonObject, ::team) ?: return null) },
        )
        "update_company_policy" -> ProposedStep("${if (step.flag("enabled") ?: return null) "Enable" else "Disable"} ${POLICIES[need("field")] ?: return null}")
        else -> null
    }
}

private fun schedule(schedule: JsonObject?): String? {
    val kind = schedule?.text("kind") ?: return null
    if (!schedule.onlyHas(SCHEDULES[kind], "kind")) return null
    // The computer works these out in UTC when a plan makes the routine.
    return when (kind) {
        "daily" -> "daily at ${schedule.text("at") ?: return null} UTC"
        "weekdays" -> "${schedule.list("days").orEmpty().joinToString(", ") { capitalize(it.word()) }.ifEmpty { "weekdays" }} at ${schedule.text("at") ?: return null} UTC"
        else -> when (val hours = schedule.text("hours") ?: return null) { "1" -> "every hour"; else -> "every ${hours}h" }
    }
}

private fun section(section: JsonObject?, team: (String?) -> String?): String? {
    val kind = section?.text("kind") ?: return null
    if (!section.onlyHas(SECTIONS[kind], "kind")) return null
    return when (kind) {
        "filtered_tasks" -> listOf(
            "Up to ${section.text("limit") ?: return null} tasks",
            section.list("status").orEmpty().joinToString(", ") { taskStatus(it.word()) }.ifEmpty { "All statuses" }, team(section.text("team_id")) ?: "All teams",
        ).joinToString(" · ")
        "team_budget_summary" -> "Team budgets · ${section.list("team_ids")?.joinToString(", ") { team(it.word()).orEmpty() } ?: "All teams"}"
        "agent_roster" -> "Agent roster · ${section.text("filter") ?: return null}"
        "routine_schedule" -> if (section.flag("include_paused") ?: return null) "All routines" else "Active routines"
        else -> "Compare agent spend over ${section.text("days") ?: return null}-day periods"
    }
}

/** What became of a plan: "Applied 2 changes · 1 failed" (`summarizeProposalResult` of the web app). */
fun planResult(result: JsonObject?): String {
    val steps = result?.list("steps").orEmpty().filterIsInstance<JsonObject>()
    val (asked, applied) = steps.filter { it.text("status") == "succeeded" }.partition { it.has("approval_id") }
    val failed = steps.count { it.text("status") == "failed" }
    return listOfNotNull(
        "Applied ${applied.size} ${if (applied.size == 1) "change" else "changes"}".takeIf { applied.isNotEmpty() },
        "${asked.size} ${if (asked.size == 1) "approval" else "approvals"} requested".takeIf { asked.isNotEmpty() },
        "$failed failed".takeIf { failed > 0 },
    ).joinToString(" · ").ifEmpty { "No changes applied" }
}

/** What each step said about itself, with the number it has in the plan. */
fun planMessages(result: JsonObject?): List<String> = result?.list("steps").orEmpty().filterIsInstance<JsonObject>()
    .mapNotNull { step -> step.text("message")?.ifBlank { null }?.let { "Step ${(step.text("index")?.toIntOrNull() ?: 0) + 1}: $it" } }

/** What changed since the plan was written. */
fun planDrift(drift: JsonElement?): List<String> = ((drift as? JsonObject)?.list("entries")).orEmpty().filterIsInstance<JsonObject>()
    .map { "${it.text("entity") ?: "Something"} ${if (it.flag("missing") == true) "no longer exists" else "was updated"}" }

const val PLAN_CHANGED = "Some referenced records changed since this proposal was prepared."
