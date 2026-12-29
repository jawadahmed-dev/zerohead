package app.zerohead.mobile.data

import app.zerohead.mobile.model.*
import app.zerohead.mobile.rpc.ServerEvent
import kotlinx.serialization.json.*

fun CompanyApi.skills(personal: Boolean = false, agent: String? = null) = SkillsApi(this, personal, agent)

class SkillsApi internal constructor(private val company: CompanyApi, private val personal: Boolean, private val agent: String?) {
    private suspend fun read(comp: String, mine: String, fields: JsonObjectBuilder.() -> Unit = {}): JsonElement =
        if (personal) company.computer.read(mine, fields) else company.read(comp, fields)

    private suspend fun change(comp: String, mine: String, fields: JsonObjectBuilder.() -> Unit = {}): JsonElement =
        if (personal) company.computer.change(mine, fields) else company.change(comp, fields)

    suspend fun list(): List<SkillSummary> = read("skills.list", "personal_skills.list") {
        agent?.let { put("agent_id", it) }
        put("include_external", true)
    }.field("skills")

    suspend fun get(path: String): SkillDetail = read("skills.get", "personal_skills.get") {
        put("path", path)
        agent?.let { put("agent_id", it) }
    }.field("skill")

    suspend fun save(path: String, fields: SkillFrontmatter, body: String, revision: String, note: String) {
        change("skills.save", "personal_skills.save") {
            put("path", path)
            val frontmatter = Json { encodeDefaults = true; explicitNulls = false }
            put("frontmatter", frontmatter.encodeToJsonElement(SkillFrontmatter.serializer(), fields))
            put("body", body)
            put("base_revision", revision)
            if (note.isNotBlank()) put("message", note.trim())
            agent?.let { put("agent_id", it) }
        }
    }

    suspend fun delete(path: String, revision: String) {
        if (personal) company.computer.change("personal_skills.delete") {
            put("path", path)
            put("base_revision", revision)
        } else company.memory(agent).delete(path, revision)
    }

    suspend fun undo(id: String) {
        if (personal) company.computer.change("personal_skills.undo") { put("commit", id) }
        else company.memory(agent).undo(id)
    }

    suspend fun sources(): List<SkillSource> = read("skills.sources.list", "personal_skills.sources.list").field("sources")

    suspend fun scan(path: String, team: String): List<SkillScanEntry> = read("skills.scan", "personal_skills.scan") {
        put("source_path", path)
        if (!personal && team.isNotEmpty()) put("target_team_id", team)
    }.field("entries")

    suspend fun import(path: String, team: String, skills: Set<String>, overwrite: Boolean) {
        change("skills.import", "personal_skills.import") {
            put("source_path", path)
            if (!personal && team.isNotEmpty()) put("target_team_id", team)
            put("slugs", JsonArray(skills.sorted().map(::JsonPrimitive)))
            put("overwrite", overwrite)
        }
    }

    suspend fun link(path: String, name: String, team: String) {
        change("skills.sources.add", "personal_skills.sources.add") {
            put("path", path)
            put("name", name)
            if (!personal && team.isNotEmpty()) put("team_id", team)
        }
    }

    suspend fun unlink(id: String) {
        change("skills.sources.remove", "personal_skills.sources.remove") { put(if (personal) "id" else "source_id", id) }
    }

    suspend fun sync(id: String) {
        change("skills.sources.sync", "personal_skills.sources.sync") { put(if (personal) "id" else "source_id", id) }
    }

    suspend fun feedback(path: String, run: String, rating: String, note: String) {
        company.change("skills.feedback") {
            put("skill_path", path)
            put("run_id", run)
            put("rating", rating)
            put("skill_memory", if (agent == null) "company" else "mine")
            if (note.isNotBlank()) put("note", note.trim())
        }
    }

    /** With [assignee] only those that this agent can reach. */
    suspend fun commands(assignee: String? = null, surface: String = "home_dock"): List<SlashEntry> = company.read("slash.catalog") {
        put("surface", surface)
        assignee?.let { put("agent_id", it) }
    }.field("entries")

    /** What a command written to a task does. With `dispatch_ready` it did nothing: the words go on as a comment. */
    suspend fun execute(input: String, task: String, agent: String?, confirm: Boolean = false): JsonObject = company.change("slash.execute") {
        put("surface", "tasks")
        put("input", input)
        put("task_id", task)
        agent?.let { put("agent_id", it) }
        if (confirm) put("confirm_agent_update", true)
    }.whole()

    suspend fun refreshCommands() {
        company.computer.read("harness.commands") { put("refresh", true) }
    }
}

object SkillChanges {
    fun list(event: ServerEvent) = event.name.startsWith("memory.") || event.name.startsWith("skill.") ||
        event.name == "personal_skills.changed"

    fun commands(event: ServerEvent) = list(event) || event.name.startsWith("harness.")
}
