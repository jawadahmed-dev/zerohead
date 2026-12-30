package app.zerohead.mobile.screens.tasks

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.data.NewTask
import app.zerohead.mobile.data.RunChanges
import app.zerohead.mobile.data.rememberLive
import app.zerohead.mobile.data.runs
import app.zerohead.mobile.data.tasks
import app.zerohead.mobile.desktop.HoldRestart
import app.zerohead.mobile.lib.text
import app.zerohead.mobile.parts.Actions
import app.zerohead.mobile.parts.Field
import app.zerohead.mobile.parts.Input
import app.zerohead.mobile.parts.MainButton
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.Option
import app.zerohead.mobile.parts.OutlineButton
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.Select
import app.zerohead.mobile.parts.TextLink
import app.zerohead.mobile.parts.Trouble
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.screens.memory.CompanySkillRoute
import app.zerohead.mobile.shared.DictateButton
import app.zerohead.mobile.shell.Here
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private fun skillSlug(title: String): String = title.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(48).ifEmpty { "new-skill" }

@Composable
fun RunFeedback(here: Here, run: String, agent: String?, title: String?, excerpt: String?, inbox: String? = null) {
    val live = rememberLive(here.computer, here.key("run-skill-context/$run"), RunChanges::feedback) { here.api.runs.skillContext(run) }
    val work = rememberWork()
    val context = live.value
    val skills = (context?.get("used_skills") as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
    var mode by remember(run) { mutableStateOf("") }
    var rating by remember(run) { mutableStateOf<String?>(null) }
    var selected by remember(run) { mutableStateOf<String?>(null) }
    var notice by remember(run) { mutableStateOf<String?>(null) }
    val active = rating ?: (context?.get("feedback") as? JsonObject)?.text("rating")
    val nameOfAgent = here.all.nameOf(agent)
    val independent = here.all.agentList.firstOrNull { it.id == agent }?.independent == true
    var name by remember(run, title) { mutableStateOf(title ?: "New skill") }
    var slug by remember(run, title) { mutableStateOf(skillSlug(title ?: "workflow")) }
    var whenToUse by remember(run, title) { mutableStateOf(title?.let { "When working on tasks like “$it”" }.orEmpty()) }
    var body by remember(run, title, excerpt) { mutableStateOf("# ${title ?: "Skill"}\n\n${excerpt?.trim() ?: "1. "}\n") }
    var correction by remember(run) { mutableStateOf("") }
    HoldRestart { mode == "save" || correction.isNotBlank() }
    val skill = skills.firstOrNull { it.text("id") == selected } ?: skills.firstOrNull()
    val path = skill?.text("skill_path")
    val fix = path != null && !path.startsWith("external/")
    fun place(use: JsonObject?): String? = if (use == null || use.text("legacy") == "true") null
        else if (use.text("memory_agent_id") == null) "company" else "mine"
    fun rate(next: String) = work.run {
        val first = skills.firstOrNull()
        here.api.runs.feedback(run, next, inbox, skill = first?.text("skill_path"), memory = place(first))
        rating = next
        live.refresh()
        if (inbox != null) here.all.inbox.refresh()
        if (next == "down" && skills.isNotEmpty()) mode = "fix"
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Note("How did this run go?")
        Actions {
            OutlineButton(if (active == "up") "Good ✓" else "Good", enabled = !work.busy) { rate("up") }
            OutlineButton(if (active == "down") "Needs work ✓" else "Needs work", enabled = !work.busy) { rate("down") }
            PlainButton("Save as skill", enabled = !work.busy) { mode = if (mode == "save") "" else "save" }
            if (skills.isNotEmpty()) PlainButton("Fix skill (${skills.size})", enabled = !work.busy) { mode = if (mode == "fix") "" else "fix" }
        }
        notice?.let { Note(it) }
        Trouble(work.error)
        if (mode == "save") {
            Note(if (independent) "Save as a skill only $nameOfAgent uses" else "Save as reusable company skill")
            Field("Name") { Input(name, { name = it }, "Name", enabled = !work.busy) }
            Field("Slug (skills/<slug>.md)") { Input(slug, { slug = it }, "Slug (skills/<slug>.md)", enabled = !work.busy) }
            Field("When to use") { Input(whenToUse, { whenToUse = it }, "When to use", enabled = !work.busy) }
            Field("Instructions (Markdown)", action = { DictateButton(here, !work.busy) { body = appendDictation(body, it) } }) {
                Input(body, { body = it }, "Instructions (Markdown)", rows = 5, enabled = !work.busy)
            }
            Actions {
                MainButton("Save skill", enabled = !work.busy && name.isNotBlank() && slug.isNotBlank()) {
                    work.run {
                        val target = "skills/${skillSlug(slug)}.md"
                        here.api.runs.saveSkill(target, buildJsonObject {
                            put("name", name.trim())
                            if (whenToUse.isNotBlank()) put("when_to_use", whenToUse.trim())
                            put("triggers", JsonArray(emptyList()))
                            put("applies_to", buildJsonObject {
                                put("teams", JsonArray(emptyList()))
                                put("agents", JsonArray(emptyList()))
                            })
                            put("required_connectors", JsonArray(emptyList()))
                        }, body, run, agent.takeIf { independent })
                        notice = "Saved to $target."
                        mode = ""
                    }
                }
                if (agent != null) OutlineButton("Ask $nameOfAgent to draft this skill", enabled = !work.busy) {
                    work.run {
                        here.api.tasks.create(NewTask("Draft skill: ${name.trim().ifEmpty { title ?: "workflow" }}",
                            "Turn the workflow from run $run (${title ?: "recent task"}) into a reusable skill under skills/${skillSlug(slug)}.md with name, when_to_use, and triggers frontmatter.", agent = agent))
                        notice = "Asked $nameOfAgent to draft this skill."
                        mode = ""
                    }
                }
                PlainButton("Cancel", enabled = !work.busy) { mode = "" }
            }
        }
        if (mode == "fix" && path != null) {
            val options = skills.mapNotNull { use -> use.text("id")?.let { Option(it, use.text("skill_path").orEmpty()) } }
            if (options.isNotEmpty()) Select("Skill read", options, skill.text("id").orEmpty(), { selected = it }, enabled = !work.busy)
            TextLink(if (fix) "Edit inline" else "View skill") { here.go(CompanySkillRoute(path, skill.text("memory_agent_id"))) }
            if (!fix) Note("Linked external skills are read-only. Edit the file on disk or import it into company memory to customize it.")
            if (fix && agent != null) {
                Field("Correction note", action = { DictateButton(here, !work.busy) { correction = appendDictation(correction, it) } }) {
                    Input(correction, { correction = it }, "Correction note", enabled = !work.busy)
                }
                MainButton("Ask $nameOfAgent to update skill", enabled = !work.busy) {
                    work.run {
                        if (correction.isNotBlank()) here.api.runs.feedback(run, "down", inbox, correction.trim(), path, place(skill))
                        val memory = place(skill).takeUnless { independent }?.let { " in ${if (it == "mine") "your own memory" else "company memory"} (scope `$it`)" }.orEmpty()
                        here.api.tasks.create(NewTask("Update skill $path",
                            "Based on run $run, update `$path`$memory with this correction:\n\n${correction.trim().ifEmpty { "Review what went wrong in the run and fix the skill." }}", agent = agent))
                        notice = "Asked $nameOfAgent to update $path."
                        correction = ""
                        mode = ""
                    }
                }
            }
            PlainButton("Close", enabled = !work.busy) { mode = "" }
        }
    }
}
