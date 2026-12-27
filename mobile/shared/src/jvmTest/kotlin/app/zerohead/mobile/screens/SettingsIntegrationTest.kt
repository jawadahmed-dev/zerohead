package app.zerohead.mobile.screens

import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SettingsIntegrationTest {
    @Test
    fun botToolsCanSaveAfterCheckingTheOperatorModel() = openApp(SETTINGS_ANSWERS +
        ("operator.config_set" to SETTINGS_ANSWERS.getValue("operator.config_get").replace("\"enabled\":false", "\"enabled\":true")),
    ) {
        openSettings("Tools & integrations")
        scrollTo("Advanced")
        press("Advanced")
        scrollTo("Enable operator")
        press("Enable operator")
        scrollTo("Save operator settings")
        press("Save operator settings")
        see("Enter an OpenRouter model formatted as openrouter/vendor/model.")
        assertTrue(computer.params("operator.config_set").isEmpty())
        scrollTo("Model")
        type("Model", "openrouter/anthropic/claude-sonnet")
        scrollTo("Save operator settings")
        press("Save operator settings")
        val config = sent("operator.config_set")
        assertEquals("pi", config.word("adapter"))
        assertEquals("openrouter/anthropic/claude-sonnet", config.word("model"))
    }

    @Test
    fun browserSendsNormalizedCompanyDomainLists() = openApp(SETTINGS_ANSWERS + ("browser.policy_set" to settingsBrowserPolicy)) {
        openSettings("Tools & integrations")
        scrollTo("Domain allowlist")
        type("Domain allowlist", "Example.COM, *.docs.example.com\nexample.com")
        scrollTo("Save policy")
        press("Save policy")
        val patch = sent("browser.policy_set")
        assertEquals("c1", patch.word("company_id"))
        assertEquals("""["example.com","*.docs.example.com"]""", patch.getValue("allowed_domains").jsonArray.toString())
        assertTrue(computer.params("browser.config_set").isEmpty())
    }

    @Test
    fun changingChatOptionsKeepsOtherSavedFields() = openApp(SETTINGS_ANSWERS + ("chat.set_options" to settingsBridge)) {
        openSettings("Notifications & bridge")
        scrollTo("Titles only")
        press("Titles only")
        val patch = sent("chat.set_options")
        assertEquals("telegram", patch.word("platform"))
        val config = patch.getValue("config").jsonObject
        assertEquals("true", config.word("titles_only"))
        assertEquals("10", config.word("max_tasks_per_hour"))
        assertEquals("task", config.word("voice_target"))
    }

    @Test
    fun slackAndWhatsAppHaveTheirOwnCredentialForms() = openApp(SETTINGS_ANSWERS) {
        openSettings("Notifications & bridge")
        scrollTo("WhatsApp")
        press("Slack")
        see("Slack app-level token (Socket Mode)")
        see("Slack bot token")
        picture("settings-chat-slack")
        press("WhatsApp")
        see("Meta Cloud API access token")
        see("Phone Number ID")
        scrollTo("Webhook Verify Token")
        see("Meta App Secret")
        picture("settings-chat-whatsapp")
        assertTrue(computer.params("chat.configure").isEmpty())
    }

    @Test
    fun composioStartsBrowserSignInAndEnablesTriggersWhenAKeyIsSet() = openApp(SETTINGS_ANSWERS + mapOf(
        "composio.status" to """{"key":{"set":true},"triggers":{"on":false,"linked":true}}""",
        "composio.cli_login" to """{"offered":true,"phase":"waiting","login_url":"https://example.invalid/sign-in","install":{"output":[]}}""",
        "composio.set_triggers" to """{"key":{"set":true},"triggers":{"on":true,"linked":true}}""",
    )) {
        openSettings("Tools & integrations")
        scrollTo("Composio")
        scrollTo("Sign in")
        press("Sign in")
        see("Open the sign-in page")
        sent("composio.cli_login")
        scrollTo("Turn on triggers")
        press("Turn on triggers")
        assertEquals("true", sent("composio.set_triggers").word("on"))
        see("Triggers are on.")
    }

    @Test
    fun fallbackCanSaveAnOrderedDefaultChain() = openApp(SETTINGS_ANSWERS +
        ("companies.update_settings" to """{"settings":{"default_fallback_chain":[{"adapter":"claude_code"}]}}"""),
    ) {
        openSettings("Company")
        scrollTo("Default fallback models")
        press("Set up")
        press("Add fallback model")
        press("Add to list")
        press("Save")
        val chain = sent("companies.update_settings").getValue("default_fallback_chain").jsonArray
        assertEquals("claude_code", chain.single().jsonObject.word("adapter"))
        picture("settings-company-fallback")
    }
}
