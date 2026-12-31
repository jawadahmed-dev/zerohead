package app.zerohead.mobile.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.zerohead.mobile.lib.MoveBot
import app.zerohead.mobile.lib.MovePage
import app.zerohead.mobile.lib.MoveRoutine
import app.zerohead.mobile.lib.MoveSkill
import app.zerohead.mobile.lib.ScheduleDraft
import app.zerohead.mobile.model.Agent
import app.zerohead.mobile.rpc.ApiError
import app.zerohead.mobile.rpc.LostError
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal class ChosenBot(val bot: MoveBot, val name: String, val tool: String)

internal class MoveBatch(val bots: List<ChosenBot>, val notSelected: List<String>) {
    val steps = buildList {
        bots.forEachIndexed { index, choice ->
            add(MoveStep.Create(index, choice))
            choice.bot.pages.forEach { add(MoveStep.Page(index, it)) }
            choice.bot.skills.forEach { add(MoveStep.Skill(index, it)) }
            choice.bot.routines.forEach { add(MoveStep.Routine(index, it)) }
        }
    }

    val stepsByBot = steps.withIndex().groupBy { it.value.index }
    private val agents = mutableMapOf<Int, String>()
    var next by mutableStateOf(0)
        private set
    var uncertain by mutableStateOf(false)
        private set
    private var knownRoutines = emptySet<String>()
    private var skipped by mutableStateOf<Map<Int, Boolean>>(emptyMap())
    var problem by mutableStateOf<String?>(null)
        private set
    val finished get() = next == steps.size
    val savedCount get() = next - skipped.size
    val hasSkipped get() = skipped.isNotEmpty()

    fun status(at: Int): String = when {
        at == next && uncertain || skipped[at] == true -> "Not confirmed"
        at in skipped -> "Not saved"
        at < next -> "Saved"
        else -> "Not saved"
    }

    fun saved(at: Int) = at < next && at !in skipped

    fun hasAgent(index: Int) = index in agents
    val hasAgents get() = agents.isNotEmpty()

    fun skip() {
        if (finished || problem == null) return
        val step = steps[next]
        skipped += next to uncertain
        uncertain = false
        next++
        if (step is MoveStep.Create) {
            while (!finished && steps[next].index == step.index) {
                skipped += next to false
                next++
            }
        }
        problem = null
    }

    suspend fun go(api: CompanyApi) {
        problem = null
        while (!finished) {
            val step = steps[next]
            try {
                if (uncertain) {
                    if (!confirm(api, step)) {
                        problem = "The computer hasn’t confirmed this step. It won’t be sent again."
                        return
                    }
                } else {
                    when (step) {
                        is MoveStep.Create -> if (api.existingMoveNames().any { it.equals(step.choice.name, ignoreCase = true) }) {
                            problem = "An agent now has this name. Rename that agent or leave the rest of this bot out."
                            return
                        }
                        is MoveStep.Routine -> knownRoutines = api.projects.routines().filter { it.agentId == agent(step) }.map { it.id }.toSet()
                        else -> Unit
                    }
                    send(api, step)
                }
                uncertain = false
                next++
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (no: Exception) {
                problem = if (uncertain) "The computer hasn’t confirmed this step. Check what was saved before going on."
                    else "This step couldn’t be saved. You can try this step again."
                return
            }
        }
    }

    // Closing a screen can cancel the wait after a write. Remember that before the first suspension.
    private suspend fun send(api: CompanyApi, step: MoveStep) {
        uncertain = true
        try {
            when (step) {
                is MoveStep.Create -> {
                    val choice = step.choice
                    val made = api.agents.create(buildJsonObject {
                        put("name", choice.name)
                        put("title", choice.bot.title)
                        put("adapter", choice.tool)
                        put("instructions", choice.bot.instructions)
                        put("paused", true)
                    })
                    agents[step.index] = made.id
                }
                is MoveStep.Page -> api.memory(agent(step)).write(step.page.path, step.page.text, "absent", "")
                is MoveStep.Skill -> api.skills(agent = agent(step)).save(step.skill.path, step.skill.fields, step.skill.text, "absent", "")
                is MoveStep.Routine -> {
                    val routine = step.routine
                    val schedule = routine.schedule
                    val draft = ScheduleDraft(schedule.kind, schedule.at.orEmpty(), schedule.days, schedule.hours?.toString().orEmpty(),
                        mode = "choose", also = schedule.also)
                    api.projects.createRoutine(buildJsonObject {
                        put("agent_id", agent(step))
                        put("title", routine.title)
                        put("instructions", routine.text)
                        put("schedule", draft.wire())
                        put("time_zone", routine.zone)
                        put("paused", true)
                    })
                }
            }
        } catch (no: LostError) {
            uncertain = no.mayBeSaved
            throw no
        } catch (no: ApiError) {
            // A refusal to create an agent or routine happens before the write. A page conflict
            // might mean that the file was written before an earlier error was reported.
            uncertain = no.code !in setOf("invalid", "forbidden", "not_found", "unauthenticated") &&
                !(no.code == "conflict" && (step is MoveStep.Create || step is MoveStep.Routine))
            throw no
        }
    }

    private suspend fun confirm(api: CompanyApi, step: MoveStep): Boolean = when (step) {
        is MoveStep.Create -> {
            val named = api.agents.list().filter { it.name.equals(step.choice.name, ignoreCase = true) }.singleOrNull()
            val found = named?.takeIf { it.matches(step.choice) }
            if (found != null) agents[step.index] = found.id
            found != null
        }
        is MoveStep.Page -> api.memory(agent(step)).page(step.page.path).content == step.page.text
        is MoveStep.Skill -> {
            val found = api.skills(agent = agent(step)).get(step.skill.path)
            val expected = step.skill.fields
            found.body.removePrefix("\n") == step.skill.text && found.frontmatter.name == expected.name &&
                found.frontmatter.description == expected.description && found.frontmatter.whenToUse == expected.whenToUse
        }
        is MoveStep.Routine -> api.projects.routines().count {
            val routine = step.routine
            it.id !in knownRoutines && it.agentId == agent(step) && it.paused && it.title == routine.title &&
                it.instructions == routine.text && it.schedule == routine.schedule && it.timeZone == routine.zone
        } == 1
    }

    private fun agent(step: MoveStep) = agents.getValue(step.index)
}

internal sealed class MoveStep(val index: Int, val label: String) {
    class Create(index: Int, val choice: ChosenBot) : MoveStep(index, "Agent: ${choice.name}")
    class Page(index: Int, val page: MovePage) : MoveStep(index, page.label)
    class Skill(index: Int, val skill: MoveSkill) : MoveStep(index, skill.label())
    class Routine(index: Int, val routine: MoveRoutine) : MoveStep(index, routine.label())
}

private fun Agent.matches(choice: ChosenBot) = name == choice.name && status == "paused" &&
    title == choice.bot.title && instructions == choice.bot.instructions && adapter == choice.tool

internal suspend fun CompanyApi.existingMoveNames() = (agents.list() + agents.archived()).map(Agent::name)
