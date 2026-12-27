package app.zerohead.mobile.lib

import app.zerohead.mobile.model.ReleaseNoteEntry
import app.zerohead.mobile.model.UpdatePhase
import app.zerohead.mobile.model.UpdateStatus
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SettingsRulesTest {
    @Test
    fun validatesLimitsAndOperatorModelNames() {
        assertEquals(64, runLimitValue(" 64 ", 1, 64))
        assertNull(runLimitValue("65", 1, 64))
        assertNull(runLimitValue("1e1", 1, 64))
        assertNull(runLimitValue("+4", 1, 64))
        assertTrue(validOperatorModel("openrouter/anthropic/claude-sonnet-4-5"))
        assertFalse(validOperatorModel("openrouter/openrouter/auto"))
        assertFalse(validOperatorModel("openrouter/anthropic/model/extra"))
        assertNull(openRouterSlugProblem("openrouter/auto"))
    }

    @Test
    fun updateWordsFollowThePhaseAndReleaseOrder() {
        val status = UpdateStatus("notify", "0.34", "0.35", UpdatePhase("waiting", "0.35"), runsGoing = 2, canUpdate = true)
        assertEquals("Updating to 0.35: waiting for 2 runs to end.", status.line(0))
        assertFalse(status.canApply())
        assertTrue(status.copy(phase = UpdatePhase("idle")).canApply())
        assertEquals("What's new in 0.34–0.35", whatsNewHeading(listOf(ReleaseNoteEntry("0.35", notes = "A"), ReleaseNoteEntry("0.34", notes = "B"))))
    }

    @Test
    fun folderCrumbsFollowTheComputersPathSyntax() {
        assertEquals(listOf("/", "/home", "/home/studio"), folderCrumbs("/home/studio/").map { it.path })
        assertEquals(listOf("C:\\", "C:\\Users", "C:\\Users\\Studio"), folderCrumbs("c:/Users/Studio").map { it.path })
        assertEquals(listOf("\\\\server\\share", "\\\\server\\share\\sources"), folderCrumbs("\\\\server\\share\\sources").map { it.path })
        assertFalse(looksAbsoluteFolder("C:relative"))
    }

    @Test
    fun trackerStateRemappingKeepsAProviderStateUnique() {
        val states = trackerMappedState(emptyList(), "todo", TrackerStateChoice("external", "Ready", "unstarted"))
        val changed = trackerMappedState(states, "in_progress", TrackerStateChoice("external", "Ready", "unstarted"))
        assertEquals("in_progress", changed.single().word("task_status"))
        assertEquals(30, trackerPollSeconds("0.5", true))
        assertNull(trackerPollSeconds("29", false))
        assertNull(trackerWebhookPath(buildJsonObject { put("webhook_path", "/api/webhooks/trackers/…") }))
        assertEquals(listOf("example.com", "*.docs.example.com"), browserDomains("Example.COM, *.docs.example.com\nexample.com"))
    }
}
