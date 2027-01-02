package app.zerohead.mobile.screens

import app.zerohead.mobile.desktop.SETTINGS_DESK
import app.zerohead.mobile.desktop.openDesk
import app.zerohead.mobile.repo
import app.zerohead.mobile.screens.connectors.AppsLook
import app.zerohead.mobile.screens.connectors.appsLook
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/** The approved list as the server answers it, read from the server's own source. */
internal val APPROVED_APPS: String = run {
    val source = repo.resolve("crates/connectors/src/composio_apps.rs").readText()
    val groups = Regex("const ([A-Z]+): &str = \"([^\"]+)\";").findAll(source).associate { it.groupValues[1] to it.groupValues[2] }
    Regex("app\\(\"([a-z_]+)\", \"([^\"]+)\", \"([^\"]+)\", ([A-Z]+), (true|false)\\)").findAll(source).joinToString(",", """{"toolkits":[""", "]}") {
        val (slug, name, summary, group, popular) = it.destructured
        """{"slug":"$slug","name":"$name","description":"$summary","category":"${groups.getValue(group)}","featured":$popular}"""
    }
}

private fun Map<String, String>.level92() = this + ("connect.status" to getValue("connect.status").replace(Regex("\"api_level\":\\d+"), "\"api_level\":92"))

internal val APPS = (ANSWERS + mapOf(
    "composio.toolkits" to APPROVED_APPS,
    "companies.settings" to """{"settings":{"granular_connector_access":false}}""",
    "composio.status" to """{"key":{"set":false}}""",
    "composio.cli_status" to """{"phase":"signed_in","calls":"cli"}""",
    "composio.accounts" to """{"accounts":[],"calls_this_month":0}""",
    "connectors.list" to """{"connectors":[{"id":"k1","kind":"composio","name":"Google Drive","enabled":true,"composio":{"toolkit":"googledrive","account_status":"active","version":"unversioned"}}]}""",
    "connectors.calls" to """{"calls":[]}""",
    "connectors.grants" to """{"grants":[]}""",
)).level92()

private const val MAIL_CONNECTED = """{"id":"k9","kind":"composio","name":"Gmail","enabled":true,"composio":{"toolkit":"gmail","account_status":"active","version":"unversioned"}}"""

class AppsTest {
    private val chosen = appsLook

    @kotlin.test.BeforeTest fun groups() { appsLook = AppsLook.GROUPS }

    @AfterTest fun theOwnersLook() { appsLook = chosen }

    private fun TestPhone.apps() { press("More"); press("Connectors"); see("The apps your bots can use.") }

    @Test
    fun everyLookIsDrawn() {
        for (one in AppsLook.entries) {
            appsLook = one
            val name = "apps-${one.name.lowercase()}"
            everyLook(name, APPS) { apps(); see(if (one == AppsLook.GROUPS) "Gmail" else "Connect an app") }
            for (look in TestLook.entries) for (printed in listOf(false, true)) openDesk(
                SETTINGS_DESK + APPS.filterKeys { it.startsWith("compos") || it.startsWith("connect") }, look, 1280, 860,
                if (printed) mapOf("zerohead.design" to "photocopy") else emptyMap(),
            ) {
                see("need you"); apps()
                picture("$name-window-${if (printed) "photocopy" else "ashfall"}-${look.file}")
                if (one == AppsLook.BUTTON) { press("Connect an app"); see("Popular apps"); picture("$name-open-window-${if (printed) "photocopy" else "ashfall"}-${look.file}") }
            }
        }
    }

    @Test
    fun aFewAppsStandOpenAndTheOthersAreFolded() = openApp(APPS) {
        apps()
        see("Gmail")
        assertFalse(has("Trello"))
        // What is connected is not offered again.
        assertEquals(1, count("Google Drive"))
        scrollTo("Tasks and projects, 7")
        press("Tasks and projects, 7")
        scrollTo("Trello")
    }

    @Test
    fun aSearchLooksThroughAllOfThemAndSaysWhatIsNotThere() = openApp(APPS) {
        apps()
        type("Search apps", "invoices")
        see("QuickBooks"); see("Stripe")
        assertFalse(has("Gmail"))
        type("Search apps", "telegram")
        see("zerohead cannot connect “telegram” yet.")
    }

    /** One press asks for the program, then for Composio's sign-in, then for the app's. */
    @Test
    fun onePressDoesAllThatIsMissing() = openApp(APPS + mapOf(
        "composio.cli_status" to """{"phase":"missing","install":{"command":"install it"}}""",
        "composio.cli_install" to "{}",
        "composio.cli_login" to "{}",
        "composio.connect" to """{"connector":$MAIL_CONNECTED,"redirect_url":"https://example.invalid/app"}""",
    )) {
        apps()
        press("Gmail")
        see("You sign in through Composio, another company.")
        picture("apps-connect")
        computer.answers["composio.cli_status"] = """{"phase":"installing","install":{"command":"install it"}}"""
        press("Connect Gmail")
        waitFor("the install") { computer.params("composio.cli_install").isNotEmpty() }
        computer.answers["composio.cli_status"] = """{"phase":"signed_out"}"""
        computer.event("composio.changed", "{}")
        waitFor("the sign-in") { computer.params("composio.cli_login").isNotEmpty() }
        computer.answers["composio.cli_status"] = """{"phase":"waiting","login_url":"https://example.invalid/composio"}"""
        computer.event("composio.changed", "{}")
        see("Sign in to Composio in the browser")
        computer.answers["composio.cli_status"] = """{"phase":"signed_in","calls":"cli"}"""
        computer.event("composio.changed", "{}")
        waitFor("the app") { computer.params("composio.connect").isNotEmpty() }
        assertEquals("gmail", sent("composio.connect").word("toolkit"))
        computer.answers["composio.accounts"] = """{"accounts":[{"connector_id":"k9","status":"active","pinned_version":"unversioned"}],"calls_this_month":0}"""
        computer.event("connector.updated", "{}")
        see("Gmail is connected.")
        assertEquals(1, computer.params("composio.cli_install").size)
    }

    @Test
    fun aFailedInstallIsNotTriedAgainByItself() = openApp(APPS + mapOf(
        "composio.cli_status" to """{"phase":"missing","install":{"command":"install it"}}""",
        "composio.cli_install" to "{}",
    )) {
        apps()
        press("Gmail")
        computer.answers["composio.cli_status"] = """{"phase":"installing","install":{"command":"install it"}}"""
        press("Connect Gmail")
        waitFor("the install") { computer.params("composio.cli_install").isNotEmpty() }
        computer.answers["composio.cli_status"] = """{"phase":"missing","install":{"command":"install it","error":"Composio's CLI could not be installed."}}"""
        computer.event("composio.changed", "{}")
        see("could not be installed")
        see("Connect Gmail")
        assertEquals(1, computer.params("composio.cli_install").size)
    }
}
