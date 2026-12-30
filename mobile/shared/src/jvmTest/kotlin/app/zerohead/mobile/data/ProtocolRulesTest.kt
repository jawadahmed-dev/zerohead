package app.zerohead.mobile.data

import app.zerohead.mobile.model.*
import app.zerohead.mobile.repo
import app.zerohead.mobile.rpc.ApiError
import app.zerohead.mobile.rpc.ServerEvent
import app.zerohead.mobile.screens.approvals.canApprove
import kotlinx.serialization.json.*
import kotlin.test.*

class ProtocolRulesTest {
    @Test
    fun everyServerMethodHasExactlyOneReplayRule() {
        val contract = repo.resolve("contract")
        val generated = contract.resolve("generated/Methods.ts").readText()
        val methods = Regex("\"([a-z_]+(?:\\.[a-z_]+)+)\": MethodDef").findAll(generated).map { it.groupValues[1] }.toSet()
        assertTrue(methods.size > 60 && "connectors.set_credential" in methods)
        val kinds = contract.resolve("methodKinds.ts").readText()
        fun names(set: String) = Regex("\"([a-z_.]+)\"").findAll(kinds.substringAfter("export const $set:").substringBefore("]);"))
            .map { it.groupValues[1] }.toSet()
        val changes = names("MUTATING_METHODS")
        val reads = names("READING_METHODS")
        assertEquals(emptySet(), changes intersect reads)
        assertEquals(methods, changes + reads)
        for (method in listOf("connectors.create", "connectors.update", "connectors.set_credential", "connectors.delete",
            "connectors.set_tool_approval", "connectors.grant", "connectors.revoke", "lenses.create", "lenses.update", "lenses.delete",
            "personal_skills.save", "personal_skills.delete", "personal_skills.undo", "personal_skills.import", "personal_skills.sources.add",
            "personal_skills.sources.remove", "personal_skills.sources.sync", "slash.execute", "trackers.create", "trackers.update",
            "trackers.delete", "trackers.sync_now", "trackers.test", "voice.configure", "voice.install", "voice.install_cancel",
            "capture.audio_start", "capture.audio_chunk", "capture.audio_finish", "capture.audio_abort", "capture.create")) {
            assertContains(changes, method)
        }
        for (method in listOf("connectors.presets", "connectors.list", "connectors.grants", "connectors.calls", "lenses.list",
            "lenses.evaluate", "personal_skills.list", "personal_skills.get", "personal_skills.scan", "personal_skills.sources.list",
            "harness.commands", "slash.catalog", "trackers.list", "trackers.get", "trackers.discover", "trackers.links_list",
            "voice.status", "voice.test", "people.resolve")) assertContains(reads, method)
    }

    @Test
    fun anOlderComputerIsAskedOnlyForWhatItKnows() {
        for (level in 78..91) with(Levels(level)) {
            assertEquals(level >= 79, hasBotCharacter)
            assertEquals(level >= 80, hasRemoteSettings)
            assertEquals(level >= 82, hasTelemetry)
            assertEquals(level >= 83, hasReactions)
            assertEquals(level >= 86, hasAgentOrder)
            assertEquals(level >= 87, hasTimeLimit)
            assertEquals(level >= 88, hasDocumentAttachments)
            assertEquals(level >= 89, hasSteps)
            assertEquals(level >= 90, hasTimeZone)
        }
    }

    @Test
    fun oneChangeReachesTheListsAndOnlyItsOwnDetail() {
        fun event(name: String, data: String = "{}") = ServerEvent(name, "c", Json.parseToJsonElement(data).jsonObject)
        val decision = event("approval.decided", """{"approval":{"id":"ap1"}}""")
        assertTrue(ApprovalChanges.list(decision) && InboxChanges.list(decision) && TaskChanges.list(decision))
        assertTrue(ApprovalChanges.one(decision, "ap1"))
        assertFalse(ApprovalChanges.one(decision, "ap2"))
        assertTrue(ApprovalChanges.one(event("approval.updated", """{"approval_id":"ap1"}"""), "ap1"))
        val task = event("task.updated", """{"task":{"id":"t"}}""")
        assertTrue(TaskChanges.one(task, "t"))
        assertFalse(TaskChanges.one(task, "other"))
        val chat = event("bot_chat.changed", """{"task_id":"t"}""")
        assertFalse(BotChatChanges.one(chat, "other"))
        assertTrue(BotChatChanges.one(event("bot_chat.changed"), "other"))
        val memory = event("memory.changed", """{"agent_id":"a"}""")
        assertTrue(MemoryChanges.pages(memory, "a"))
        assertFalse(MemoryChanges.pages(memory, null))
        assertFalse(MemoryChanges.pages(memory, "b"))
        assertTrue(MemoryChanges.pages(event("memory.changed"), null))
        val finished = event("run.finished")
        assertTrue(SpendingChanges.costs(finished) && SpendingChanges.windows(finished))
        assertTrue(SpendingChanges.incidents(event("budget.incident")))
        assertTrue(AgentChanges.list(event("fallback.changed")))
        assertTrue(ConnectorChanges.grants(event("connector.revoked")))
        assertFalse(InboxChanges.list(event("newer.event")))
    }

    @Test
    fun aSummaryDoesNotAuthorizeAnOutsideCall() {
        val action = ExternalAction("github", "GitHub", "create_issue", "cut…")
        val request = Approval("ap1", "external_action", "Send", status = "pending", createdAt = 1, external = action)
        val words = "  All **done**.\n`user_sessions`\n"
        val exact = Live<ApprovalPayload>(null)
        assertFalse(canApprove(request, null))
        assertFalse(canApprove(request, exact))
        val payload = ApprovalPayload(listOf(ApprovalPayloadPart(text = words)))
        exact.value = payload.copy(more = true)
        assertFalse(canApprove(request, exact))
        exact.value = payload
        assertTrue(canApprove(request, exact))
        assertEquals(words, exact.value?.parts?.single()?.text)
        // Something is missing, and he may still say yes. Or he may not, because it was cut.
        exact.value = payload.copy(missing = "It did not say which tool this is.")
        assertTrue(canApprove(request, exact))
        exact.value = payload.copy(missing = "It did not say all of it.", onlyNo = true)
        assertFalse(canApprove(request, exact))
        exact.value = payload
        exact.error = "Connection lost."
        assertFalse(canApprove(request, exact))
        for (kind in listOf("external_action", "ask_bot", "hire_agent", "delete_agent", "tracker_write")) {
            assertFalse(canApprove(request.copy(kind = kind, external = null), null), kind)
        }
    }

    @Test
    fun aRefusalKeepsItsReasonAndANewerErrorIsReadable() {
        assertEquals("Action not allowed: only here", ApiError("forbidden", " only here ").words())
        assertEquals("You do not have permission to perform this action.", ApiError("forbidden", "").words())
        assertEquals("Try tomorrow.", ApiError("new_reason", " Try tomorrow. ").words())
        assertEquals("Try again.", ApiError("new_reason", "").words("Try again."))
    }
}
