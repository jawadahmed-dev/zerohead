package app.zerohead.mobile.lib

import app.zerohead.mobile.model.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ConnectorWordsTest {
    private fun app(rule: ConnectorRule, signIn: ConnectorSignIn? = null) = Connector(id = "k1", kind = "mcp", name = "Linear", enabled = true, approval = rule, signIn = signIn)
    private fun trigger(rule: String = "create_task", held: TriggerHold? = null, resume: String = "auto") = Trigger(
        id = "t1", connectorId = "k1", toolkit = "gmail", paused = false, name = "New email", rule = rule, perDay = 5, resume = resume, held = held, tasksToday = 2,
    )
    private fun event(outcome: String, task: String? = null, detail: String? = null) = TriggerEvent(id = "e1", summary = "A letter", outcome = outcome, taskId = task, detail = detail)

    @Test
    fun theRuleNamesTheTools() {
        assertEquals("Only these need your approval: send, delete.", approvalRule(app(ConnectorRule("only", listOf("send", "delete")))))
        assertEquals("No call needs your approval.", approvalRule(app(ConnectorRule("only"))))
        assertEquals("Everything needs your approval except: read.", approvalRule(app(ConnectorRule("all_except", listOf("read")))))
        assertEquals("Every call needs your approval.", approvalRule(app(ConnectorRule("something_new"))))
    }

    @Test
    fun theCompanyRuleGoesBeforeTheAppsOwn() {
        val strict = app(ConnectorRule("always"))
        assertEquals("They ask you first", whatBotsMay(strict, true).first().second)
        assertEquals("Allowed", whatBotsMay(strict, false).first().second)
        assertEquals("Your bots ask you before everything they do in it.", startingRule(strict, null))
    }

    @Test
    fun theDaysAllowance() {
        val rule = ConnectorRule("always")
        assertNull(dailyCalls(app(rule, ConnectorSignIn("linear", needsSignIn = false))))
        assertEquals("Your bots used Linear once in the last 24 hours. Linear's free plan allows 50.",
            dailyCalls(app(rule, ConnectorSignIn("linear", needsSignIn = false, callsLastDay = 1, freeCallsPerDay = 50))))
        assertEquals("Your bots used Linear 50 times in the last 24 hours. Linear's free plan allows 50, so on that plan it may refuse more for a while.",
            dailyCalls(app(rule, ConnectorSignIn("linear", needsSignIn = false, callsLastDay = 50, freeCallsPerDay = 50))))
    }

    @Test
    fun whyATestFailed() {
        assertEquals("Linear did not accept the sign-in or key it was given. Status 401.", testFailure(ConnectorTestError("unauthorized", "Status 401."), "Linear"))
        assertEquals("Could not connect to Linear.", testFailure(null, "Linear"))
        assertEquals("240 ms", tookWords(240))
        assertEquals("1.2 s", tookWords(1_250))
    }

    @Test
    fun aTriggerAndItsHold() {
        assertEquals("Creates a task for Ada · 2 of 5 tasks today · No event yet", triggerLine(trigger(), "Ada", 0))
        assertEquals("Records events · No event yet", triggerLine(trigger("record"), null, 0))
        assertNull(triggerHold(trigger()))
        assertEquals("Reached its limit of 5 tasks today. It records events and creates no task until you let it.",
            triggerHold(trigger(held = TriggerHold(cap = "day", limit = 5, since = 1), resume = "owner")))
        assertEquals("Reached its limit of 1 task this hour. It records events and creates tasks again within the hour.",
            triggerHold(trigger(held = TriggerHold(cap = "hour", limit = 1, since = 1))))
    }

    @Test
    fun whatBecameOfAnEvent() {
        val numbers: (String) -> Long? = { if (it == "a") 12 else null }
        assertEquals("Added to task #12", eventOutcome(event("added_to_task", "a"), numbers))
        assertEquals("Created a task", eventOutcome(event("created_task", "b"), numbers))
        assertEquals("Not handled: too old", eventOutcome(event("not_handled", detail = "too old"), numbers))
        assertEquals("Put aside", eventOutcome(event("put_aside"), numbers))
    }
}
