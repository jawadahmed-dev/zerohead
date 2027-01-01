package app.zerohead.mobile.screens

import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SettingsFlowsTest {
    @Test
    fun limitsValidateThenSaveOnce() = openApp(SETTINGS_ANSWERS +
        ("instance.update_settings" to runLimits.replace("\"max_runs\":2", "\"max_runs\":4")),
    ) {
        openSettings()
        scrollTo("Runs at once")
        assertFalse(has("Maximum concurrent runs"))
        press("Change Runs at once")
        type("Maximum concurrent runs", "0")
        press("Save")
        see("Enter a whole number from 1 to 64.")
        assertTrue(computer.params("instance.update_settings").isEmpty())
        type("Maximum concurrent runs", "4")
        press("Save")
        assertEquals("4", sent("instance.update_settings").word("max_runs"))
    }

    @Test
    fun updatesAreOnlyReadOnThePhone() = openApp(SETTINGS_ANSWERS) {
        openSettings()
        scrollTo("Do this on the computer itself.")
        see("Mode: Notify. Checks every day and tells you. Once it is 5 versions behind, it updates by itself.")
        // The new version's notes are there to read, without a button that updates the computer.
        see("What's new in 0.36.0")
        gone("Update now")
        gone("Check now")
        picture("settings-updates")
        for (method in listOf("update.apply", "update.check", "update.set_mode")) assertTrue(computer.params(method).isEmpty())
    }

    @Test
    fun joinsTheCompanyIdOnPolicyChanges() = openApp(SETTINGS_ANSWERS +
        ("companies.update_settings" to """{"settings":{"agents_edit_own_instructions":true}}"""),
    ) {
        openSettings("Your team’s rules")
        see("Agents can change their own instructions")
        press("Agents can change their own instructions")
        val payload = sent("companies.update_settings")
        assertEquals("c1", payload.word("company_id"))
        assertEquals("true", payload.word("agents_edit_own_instructions"))
    }

    @Test
    fun handoffRemovalShowsBothAgentsAndSendsTheRevision() = openApp(SETTINGS_ANSWERS +
        ("handoffs.revoke" to """{"mode":"team","paused":false,"pairs":[],"revision":35,"held":0}"""),
    ) {
        openSettings("Your team’s rules")
        scrollTo("Ada may ask Bo")
        press("Remove")
        see("Ask you again before Ada asks Bo?")
        assertTrue(computer.params("handoffs.revoke").isEmpty())
        press("Remove")
        val payload = sent("handoffs.revoke")
        assertEquals("a1", payload.word("from_id"))
        assertEquals("a2", payload.word("to_id"))
        assertEquals("34", payload.word("expected_revision"))
    }

    @Test
    fun exportPreviewOmitsHostPathAndStrictModeBlocksWarnings() = openApp(SETTINGS_ANSWERS) {
        openSettings("Your team’s rules")
        scrollTo("Export company…")
        press("Export company…")
        see("1 potential secret pattern(s) detected")
        val payload = sent("companies.export")
        assertEquals("true", payload.word("dry_run"))
        assertTrue("out_path" !in payload)
        press("Block export if anything looks like a secret")
        see("Strict mode blocks download")
        picture("settings-company-export")
    }

    @Test
    fun aVoiceDeepLinkScrollsToTheCardAndInstallCanBeCancelled() = openApp(SETTINGS_ANSWERS + mapOf(
        "voice.install" to """{"status":${settingsVoice.dropLast(1)},"install":{"phase":"running","step":"Downloading","percent":12}}}""",
        "voice.install_cancel" to """{"status":$settingsVoice,"cancelled":true}""",
    )) {
        openSettings("Notifications")
        scrollTo("Settings → Apps and tools → Voice")
        press("Settings → Apps and tools → Voice")
        picture("settings-voice-link")
        see("Transcription for voice dictation")
        scrollTo("Download model")
        press("Download model")
        assertEquals("base", sent("voice.install").word("model_preset"))
        see("Downloading")
        press("Cancel")
        sent("voice.install_cancel")
    }

    @Test
    fun signingInToAToolOpensItsPageAndTakesTheCode() {
        fun tool(more: String) = """{"harness":"claude_code","label":"Claude Code","state":"connected","program":"claude","can_sign_in":true,"check":{"sign_in":"not_signed_in"}$more}"""
        val waiting = tool(""","signing_in":{"state":"waiting","url":"https://claude.ai/oauth/authorize?z=1","takes_code":true,"started_at":$NOW}""")
        openApp(SETTINGS_ANSWERS + mapOf(
            "harness.list" to """{"harnesses":[${tool("")}]}""",
            "harness.check" to """{"harness":${tool("")}}""",
            "harness.sign_in_start" to """{"harness":$waiting}""",
            "harness.sign_in_code" to """{"harness":$waiting}""",
        )) {
            openSettings("Apps and tools")
            press("Open the list")
            computer.answers["harness.list"] = """{"harnesses":[$waiting]}"""
            press("Sign in to Claude Code")
            assertEquals("claude_code", sent("harness.sign_in_start").word("harness"))
            see("Open the sign-in page")
            assertFalse(has("terminal"))
            picture("settings-tool-sign-in")
            type("Code from the page", " abc#1 ")
            press("Continue")
            assertEquals("abc#1", sent("harness.sign_in_code").word("code"))
        }
    }

    @Test
    fun aNewerToolSaysWhatItNeedsAndAProgramByItsPathIsUnderAdvanced() {
        val goose = """{"harness":"acp_goose","label":"goose","state":"not_connected","program":"goose","path":"/bin/goose","notes":["goose needs a model provider of your own."],"check":{"sign_in":"unknown"}}"""
        val other = """{"harness":"acp_other","label":"Another program","state":"not_installed","program":"","notes":["zerohead does not know this program."],"install":{"supported":false,"command":"","vendor_url":""}}"""
        openApp(SETTINGS_ANSWERS + mapOf(
            "harness.list" to """{"harnesses":[$settingsHarness,$goose,$other]}""",
            "harness.connect" to """{"harness":$goose}""",
        )) {
            openSettings("Apps and tools")
            press("Open the list")
            scrollTo("goose needs a model provider of your own.")
            picture("settings-tool-newer")
            press("Connect goose")
            assertFalse("args" in sent("harness.connect"))
            scrollTo("Advanced")
            assertFalse(has("zerohead does not know this program."))
            press("Advanced")
            scrollTo("zerohead does not know this program.")
            assertFalse(has("cannot install"))
            scrollTo("What stands behind the path")
            type("Full path", " /home/studio/bin/agent ")
            type("Behind the path", "acp --stdio")
            picture("settings-tool-other")
            press("Connect")
            waitFor("the program is connected") { computer.params("harness.connect").size == 2 }
            assertEquals("""{"harness":"acp_other","path":"/home/studio/bin/agent","args":["acp","--stdio"]}""", computer.params("harness.connect").last().toString())
        }
    }

    @Test
    fun aToolThatSignsInOnTheComputerSaysSo() {
        fun tool(more: String) = """{"harness":"acp_gemini","label":"Gemini CLI","state":"connected","program":"gemini","can_sign_in":true,"check":{"sign_in":"unknown"}$more}"""
        val waiting = tool(""","signing_in":{"state":"waiting","takes_code":false,"on_computer":true,"started_at":$NOW}""")
        openApp(SETTINGS_ANSWERS + mapOf(
            "harness.list" to """{"harnesses":[${tool("")}]}""",
            "harness.sign_in_start" to """{"harness":$waiting}""",
        )) {
            openSettings("Apps and tools")
            press("Open the list")
            see("cannot say whether it is signed in")
            computer.answers["harness.list"] = """{"harnesses":[$waiting]}"""
            press("Sign in to Gemini CLI")
            see("in the browser of the computer")
            assertFalse(has("Open the sign-in page"))
        }
    }

    @Test
    fun agentToolInstallationDisplaysTheExactCommandFirst() = openApp(SETTINGS_ANSWERS +
        ("harness.install" to """{"harness":$codexInstaller}"""),
    ) {
        openSettings("Apps and tools")
        press("Open the list")
        scrollTo("Codex")
        press("Install Codex")
        see("for you only")
        assertFalse(has("npm install"))
        press("What will be run")
        see("npm install -g @openai/codex")
        picture("settings-tool-install")
        assertTrue(computer.params("harness.install").isEmpty())
        press("Install it")
        assertEquals("npm install -g @openai/codex", sent("harness.install").word("confirm"))
    }

    @Test
    fun revokingUsesTheInstallDeviceId() = openApp(SETTINGS_ANSWERS + ("devices.revoke" to "{}")) {
        openSettings("Account and devices")
        scrollTo("Studio tablet")
        scrollTo("Revoke")
        press("Revoke")
        see("Revoke Studio tablet?")
        picture("settings-device-revoke")
        assertTrue(computer.params("devices.revoke").isEmpty())
        press("Confirm revoke")
        assertEquals("d1", sent("devices.revoke").word("device_id"))
    }

    @Test
    fun trackedContainerMappingIsSentOnlyWhenChanged() = openApp(SETTINGS_ANSWERS + ("trackers.update" to settingsTracker)) {
        openSettings("Apps and tools")
        scrollTo("Configure")
        press("Configure")
        press("Discover")
        sent("trackers.discover")
        see("Discovered 1 container.")
        press("Add mapping")
        scrollTo("Save settings")
        press("Save settings")
        val payload = sent("trackers.update")
        assertEquals("c1", payload.word("company_id"))
        assertEquals("tr1", payload.word("integration_id"))
        assertEquals("tc1", payload.getValue("mappings").jsonArray.single().jsonObject.word("external_container_id"))
        assertTrue("status_map" !in payload)
    }
}
