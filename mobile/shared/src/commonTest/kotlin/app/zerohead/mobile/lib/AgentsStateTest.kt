package app.zerohead.mobile.lib

import app.zerohead.mobile.model.Agent
import app.zerohead.mobile.model.AgentHold
import app.zerohead.mobile.model.Approval
import app.zerohead.mobile.model.Budget
import app.zerohead.mobile.model.Budgets
import app.zerohead.mobile.model.Connector
import app.zerohead.mobile.model.ConnectorComposio
import app.zerohead.mobile.model.ConnectorSignIn
import app.zerohead.mobile.model.HarnessInfo
import app.zerohead.mobile.model.MemoryAuthor
import app.zerohead.mobile.model.MemoryProposal
import app.zerohead.mobile.model.Run
import app.zerohead.mobile.model.SpendFault
import app.zerohead.mobile.model.Task
import app.zerohead.mobile.model.Team
import app.zerohead.mobile.model.Trigger
import app.zerohead.mobile.model.TriggerHold
import kotlinx.datetime.TimeZone
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A port of `web/src/lib/agentsState.test.ts`: the same cases with the same words. */
class AgentsStateTest {
    // 30 November 2026, 12:00 UTC.
    private val now = 1_796_040_000_000

    private fun agent(id: String, vararg holds: AgentHold, status: String = "active", adapter: String = "claude_code", config: String = "{}") = Agent(
        id, id.uppercase(), "Designer", status, adapter, Json.parseToJsonElement(config), holds = holds.toList(), createdAt = 1,
    )

    private fun run(id: String, agent: String, status: String, task: String? = null, purpose: String? = null, ago: Long = 60_000, finished: Long? = null, seen: Long? = null) = Run(
        id, agent, task, status, purpose = purpose, startedAt = now - ago, createdAt = now - 60_000, seenAt = seen,
        finishedAt = finished ?: if (status == "running" || status == "queued") null else now - 1_000,
    )

    private fun approval(id: String, agent: String, at: Long, kind: String = "risky_step") =
        Approval(id, kind, "Run the migration", agentId = agent, runId = "r", status = "pending", createdAt = at)

    private fun proposal(id: String, at: Long) = MemoryProposal(id, "policies/refunds.md", "# Refund policy", MemoryAuthor("agent:d", "D"), at)

    private val companyBudget = Budget("b-company", "company", limitE7 = 2_000_000_000, reservationE7 = 5_000_000)
    private val company = AgentHold("budget_reached", "company", "b-company")
    private val own = AgentHold("budget_reached", "agent", "b-own")
    private val team = AgentHold("budget_reached", "team", "b-team")
    private val reserved = AgentHold("budget_reserved", "company", "b-company")
    private val fault = AgentHold("spend_fault")
    private val usage = AgentHold("usage_exhausted", resetsAt = now + 3_600_000)

    private val two = listOf(agent("a"), agent("b"))

    private fun state(input: AgentsStateInput) = computeAgentsState(input)

    @Test
    fun quietAndWorking() {
        val quiet = state(AgentsStateInput(two))
        assertEquals(AgentsState.QUIET, quiet.state)
        assertTrue(quiet.needs.isEmpty())
        val working = state(AgentsStateInput(two, runs = listOf(run("r1", "a", "running"), run("r0", "b", "succeeded"))))
        assertEquals(AgentsState.WORKING, working.state)
        assertEquals(listOf("a"), working.runningAgentIds)
    }

    @Test
    fun stoppedBySpendThatCouldNotBeRecorded() {
        val result = state(
            AgentsStateInput(
                listOf(agent("a", fault), agent("b", fault)), listOf(approval("p1", "a", 1)), budgets = Budgets(fault = SpendFault(5, "disk full")),
                runs = listOf(run("r1", "a", "running")),
            ),
        )
        assertEquals(AgentsState.STOPPED, result.state)
        assertEquals(StoppedBy.SPEND_FAULT, result.stoppedBy)
        assertEquals(listOf("spend_fault", "approval:p1"), result.needs.map { it.key })
    }

    @Test
    fun stoppedOnlyWhenTheCompanyBudgetHoldsEverybody() {
        val result = state(AgentsStateInput(listOf(agent("a", company), agent("b", company, own)), budgets = Budgets(listOf(companyBudget))))
        assertEquals(StoppedBy.COMPANY_BUDGET, result.stoppedBy)
        assertEquals(Need.CompanyBudget(companyBudget), result.needs.first())
        assertEquals(AgentsState.QUIET, state(AgentsStateInput(listOf(agent("a", company), agent("b")))).state)
        assertEquals(AgentsState.QUIET, state(AgentsStateInput(emptyList())).state)
    }

    @Test
    fun needsTheOwnerOverWorking() {
        val result = state(AgentsStateInput(two, listOf(approval("p1", "a", 1, "external_action")), runs = listOf(run("r1", "b", "running"))))
        assertEquals(AgentsState.NEEDS, result.state)
        assertEquals(1, result.needs.size)
        assertEquals(listOf("b"), result.runningAgentIds)
        assertEquals(AgentsState.NEEDS, state(AgentsStateInput(two, proposals = listOf(proposal("m1", 1)))).state)
        assertEquals(listOf("held:a"), state(AgentsStateInput(listOf(agent("a", own), agent("b")))).needs.map { it.key })
    }

    @Test
    fun aHeldTeamIsSaidOnce() {
        val budget = companyBudget.copy(id = "b-team", scope = "team", teamId = "t-design")
        val design = Team("t-design", "Design")
        val result = state(AgentsStateInput(listOf(agent("a", team), agent("b", team), agent("c")), budgets = Budgets(listOf(budget)), teams = listOf(design)))
        assertEquals(listOf<Need>(Need.HeldTeam(design, budget)), result.needs)
    }

    @Test
    fun whatEndsByItselfNeedsNobody() {
        assertEquals(AgentsState.QUIET, state(AgentsStateInput(listOf(agent("a", usage), agent("b", usage)))).state)
        val waiting = state(AgentsStateInput(listOf(agent("a", reserved), agent("b")), runs = listOf(run("r1", "a", "queued"))))
        assertEquals(AgentsState.QUIET, waiting.state)
        assertTrue(waiting.running.isEmpty())
    }

    @Test
    fun aFailedRunUntilItIsSeen() {
        assertEquals(AgentsState.NEEDS, state(AgentsStateInput(two, unseenFailed = listOf(run("r1", "a", "failed")))).state)
        val seen = run("r1", "a", "failed", seen = now)
        assertEquals(AgentsState.QUIET, state(AgentsStateInput(two, unseenFailed = listOf(seen), runs = listOf(seen))).state)
    }

    @Test
    fun theOrderOfWhatNeedsTheOwner() {
        val result = state(
            AgentsStateInput(
                listOf(agent("a", own), agent("b")), listOf(approval("new", "b", 20), approval("old", "b", 10)), listOf(proposal("m2", 30), proposal("m1", 5)),
                unseenFailed = listOf(run("r1", "a", "failed")),
            ),
        )
        assertEquals(listOf("approval:old", "approval:new", "held:a", "proposal:m1", "proposal:m2", "run:r1"), result.needs.map { it.key })
    }

    private fun words(result: AgentsStateResult) = homeSentence(result, String::uppercase, now)

    @Test
    fun homesSentence() {
        assertEquals(listOf("one", "three", "twelve", "13"), listOf(1, 3, 12, 13).map(::countWord))
        val three = state(AgentsStateInput(two, listOf(approval("p1", "a", 1), approval("p2", "a", 2), approval("p3", "b", 3)), runs = listOf(run("r1", "b", "running"))))
        assertEquals(HomeSentence("", "Three things", " need you.", "B keeps working in the meantime."), words(three))
        assertEquals(HomeSentence("", "One thing", " needs you.", "No agent is working right now."), words(state(AgentsStateInput(two, proposals = listOf(proposal("m", 1))))))
        assertEquals("Two agents are at work.", words(state(AgentsStateInput(two, runs = listOf(run("r1", "a", "running"), run("r2", "b", "running"))))).before)
        assertEquals("One agent is at work.", words(state(AgentsStateInput(two, runs = listOf(run("r1", "a", "running"))))).before)
        assertEquals("All quiet.", words(state(AgentsStateInput(two))).before)
        assertEquals(
            HomeSentence("Everything is ", "stopped", ".", "November's $200.00 budget is spent, so no agent will start a run."),
            words(state(AgentsStateInput(listOf(agent("a", company)), budgets = Budgets(listOf(companyBudget))))),
        )
    }

    private val tasks = listOf(
        Task("login", 1, "Fix the login redirect", status = "todo"), Task("prices", 2, "Check the prices.", status = "todo", kind = "routine_run"),
        Task("chat", 3, "Main chat", status = "todo", kind = "chat"),
    ).associateBy { it.id }

    private fun context(runs: List<Run> = emptyList(), pending: Int = 0, waiting: HarnessInfo? = null) =
        AgentContext(runs, { tasks[it] }, pending, now, waiting, zone = TimeZone.UTC)

    private fun <T> orders(items: List<T>): List<List<T>> =
        if (items.size < 2) listOf(items) else items.indices.flatMap { at -> orders(items.filterIndexed { i, _ -> i != at }).map { listOf(items[at]) + it } }

    private fun say(vararg runs: Run): String = orders(runs.toList()).map { list ->
        agentLine(agent("a"), context(list)).also {
            assertEquals(Ring.WORKING, it.ring)
            assertTrue(it.text.endsWith(it.more))
        }.text
    }.distinct().single()

    @Test
    fun severalRunsOfOneAgent() {
        fun going(id: String, task: String? = null, purpose: String? = null, ago: Long = 60_000) = run(id, "a", "running", task, purpose, ago)
        val login = going("r1", "login", ago = 300_000)
        val prices = going("r2", "prices", ago = 200_000)
        val talk = going("r3", "not-loaded", "chat", 1_000)
        assertEquals("Fix the login redirect", say(login))
        assertEquals("Fix the login redirect · also answering", say(login, talk))
        assertEquals("Working · also answering", say(going("r4"), talk))
        assertEquals("Answering", say(talk, going("r6", "chat")))
        assertEquals("Check the prices and 1 more", say(login, prices))
        assertEquals("Check the prices and 2 more · also answering", say(login, prices, talk, going("r0", ago = 400_000)))
        assertEquals("Check the prices and 1 more", say(login, going("r9", "prices", ago = 300_000)))
        assertEquals("Working", say(going("r7", "not-loaded")))
        assertEquals("Working on two things", say(login, going("r7", "not-loaded", ago = 1_000)))
        assertEquals("Working on three things · also answering", say(login, prices, talk, going("r7", "not-loaded", ago = 500)))
        val summary = going("r8", "chat", "summary", 100)
        assertEquals("Working", say(summary))
        assertEquals("Fix the login redirect", say(summary, login))

        // What needs the owner comes first, whatever runs.
        val both = listOf(login, talk)
        assertEquals(AgentLine("Held, budget used up", true, Ring.YOU), agentLine(agent("a", own), context(both)))
        assertEquals("Waiting on you", agentLine(agent("a"), context(both, pending = 1)).text)
        assertEquals("Fix the login redirect · also answering", agentLine(agent("a", reserved), context(both)).text)
        for (runs in orders(listOf(login, prices, talk, run("r0", "a", "succeeded")))) {
            val result = state(AgentsStateInput(two, runs = runs))
            assertEquals(listOf("r3", "r2", "r1"), result.running.map { it.id })
            assertEquals("One agent is at work.", words(result).before)
        }
    }

    @Test
    fun anAgentsLine() {
        fun line(one: Agent, context: AgentContext = context()) = agentLine(one, context)
        assertEquals("Held, company budget used up", line(agent("a", company)).text)
        assertEquals(AgentLine("Held, team budget used up", true, Ring.YOU), line(agent("a", team)))
        assertEquals("Held until you acknowledge", line(agent("a", fault)).text)
        assertEquals(AgentLine("Paused until 13:00, usage window full"), line(agent("a", usage)))
        assertEquals(AgentLine("Waiting for room in the budget"), line(agent("a", reserved)))
        assertEquals(AgentLine("Designer, idle", short = "Idle"), line(agent("a")))
        assertEquals("Designer, paused", line(agent("a", status = "paused")).text)
        val tool = HarnessInfo("claude_code", "Claude Code", "not_connected")
        assertEquals(AgentLine("Claude Code is not connected", true, Ring.YOU), line(agent("a"), context(waiting = tool)))
    }

    @Test
    fun finishedTodayNewestFirstAtMostFive() {
        val today = now - now % 86_400_000
        val runs = listOf(run("yesterday", "a", "succeeded", finished = today - 1), run("going", "a", "running")) +
            (0..5).map { run("r$it", "a", if (it == 2) "failed" else "succeeded", finished = today + it * 1000) }
        assertEquals(listOf("r5", "r4", "r3", "r2", "r1"), finishedToday(runs, now, zone = TimeZone.UTC).map { it.id })
    }

    @Test
    fun theFirstSteps() {
        assertEquals(3, setupSteps(0, 0, 0).count { !it.second })
        assertEquals(listOf(SetupStep.TASK), setupSteps(2, 0, 1).filter { !it.second }.map { it.first })
    }

    @Test
    fun aToolThatIsNotConnected() {
        val tools = listOf(HarnessInfo("claude_code", "Claude Code", "not_connected"))
        val result = state(AgentsStateInput(two, listOf(approval("ap1", "a", 5)), tools = tools))
        assertEquals(listOf("tool:claude_code", "approval:ap1"), result.needs.map { it.key })
        assertEquals(listOf("a", "b"), (result.needs[0] as Need.ToolNotConnected).agents.map { it.id })
        assertEquals("Two things", words(result).underlined)
        fun needs(one: Agent, tools: List<HarnessInfo>?) = state(AgentsStateInput(listOf(one), tools = tools)).needs
        assertTrue(needs(agent("a", status = "paused"), tools).isEmpty())
        assertTrue(needs(agent("a", adapter = "http"), tools).isEmpty())
        assertTrue(needs(agent("a"), null).isEmpty())
    }

    @Test
    fun anOpenRouterKeyThatIsNotSet() {
        fun pi(id: String, status: String = "active", config: String = """{"provider":"openrouter","model":"a/b"}""") = agent(id, adapter = "pi", config = config, status = status)
        val result = state(
            AgentsStateInput(
                listOf(pi("ada"), agent("bo", adapter = "opencode", config = """{"model":"openrouter/a/b"}"""), agent("cy")), listOf(approval("ap1", "cy", 5)),
                openRouterKeySet = false, openRouterWaiting = mapOf("ada" to 3),
            ),
        )
        assertEquals(listOf("openrouter", "approval:ap1"), result.needs.map { it.key })
        assertEquals(listOf("ada", "bo"), (result.needs[0] as Need.OpenRouterKey).agents.map { it.id })
        fun needs(one: Agent, set: Boolean?) = state(AgentsStateInput(listOf(one), openRouterKeySet = set)).needs
        assertTrue(needs(pi("ada"), true).isEmpty())
        assertTrue(needs(pi("ada"), null).isEmpty())
        assertTrue(needs(pi("ada", config = """{"provider":"openrouter","model":"a/b","env":{"OPENROUTER_API_KEY":{"set":true}}}"""), false).isEmpty())
        assertTrue(needs(pi("ada", status = "paused"), false).isEmpty())
        assertTrue(needs(pi("ada", config = """{"model":"a/b"}"""), false).isEmpty())
    }

    @Test
    fun appsToSignInToAgainAndHeldTriggers() {
        fun composio(id: String, status: String, enabled: Boolean = true) = Connector(id, "composio", id, enabled, ConnectorComposio(id.lowercase(), status))
        val accounts = listOf(composio("Gmail", "expired"), composio("Slack", "active"), composio("Linear", "pending"), composio("GitHub", "failed"), composio("Notion", "expired", false))
        assertEquals(listOf("composio:Gmail"), state(AgentsStateInput(two, connectors = accounts)).needs.map { it.key })
        fun app(id: String, needs: Boolean, enabled: Boolean = true) = Connector(id, "mcp", id, enabled, signIn = ConnectorSignIn(id, needsSignIn = needs))
        assertEquals(
            listOf("app:Notion"),
            state(AgentsStateInput(two, connectors = listOf(app("Notion", true), app("Linear", false), app("ClickUp", true, false)))).needs.map { it.key },
        )
        fun trigger(id: String, held: Boolean = true, paused: Boolean = false, rule: String = "create_task") =
            Trigger(id, "Gmail", "gmail", "New email", rule, "owner", paused, TriggerHold("day", 30).takeIf { held })
        val held = state(
            AgentsStateInput(
                two, connectors = listOf(composio("Gmail", "active")),
                triggers = listOf(trigger("t1"), trigger("t2", held = false), trigger("t3", paused = true), trigger("t4", rule = "record")),
            ),
        ).needs.single() as Need.TriggerHeld
        assertEquals("t1", held.trigger.id)
        assertEquals("Gmail: new email reached its limit of 30 tasks today", heldTriggerSentence(held.trigger, held.app))
    }

    @Test
    fun tasksOfATeamWithNobodyToAsk() {
        val teams = listOf(Team("t1", "Design"), Team("t2", "Web", parentAgentId = "a"), Team("t3", "Copy", parentTeamId = "t2"))
        fun task(id: String, team: String, asked: String? = null, status: String = "todo") = Task(id, 1, id, status = status, assigneeTeamId = team, askedAgentId = asked)
        val waiting = teamTasksWaiting(listOf(task("x", "t1"), task("y", "t3", "a"), task("z", "t3"), task("done", "t1", status = "done")), two, teams)
        assertEquals(listOf("x", "z"), waiting.map { it.task.id })
        assertEquals("Web › Copy", teamPath(teams[2], teams))
        assertNull(agentAboveTeam("t1", teams))
    }
}
