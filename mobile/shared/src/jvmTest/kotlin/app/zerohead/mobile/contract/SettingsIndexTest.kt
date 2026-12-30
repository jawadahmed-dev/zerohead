package app.zerohead.mobile.contract

import app.zerohead.mobile.lib.contractSettings
import app.zerohead.mobile.repo
import app.zerohead.mobile.screens.settings.SettingsSection
import kotlin.test.Test
import kotlin.test.assertEquals

/** The search in Settings covers the full contract (`SETTINGS_INDEX`). */
class SettingsIndexTest {
    private val contract = repo.resolve("contract/settingsIndex.ts").readText()

    @Test
    fun everySettingInTheContractIsFoundHere() {
        val sections = Regex("""^  "?([a-z-]+)"?: "([a-z]+)",$""", RegexOption.MULTILINE).findAll(contract).associate { it.groupValues[1] to it.groupValues[2] }
        val entries = Regex("""\{ hash: "([^"]+)", label: "([^"]+)", words: "([^"]+)" \}""").findAll(contract).map { it.groupValues }.toList()
        assertEquals(entries.map { listOf(sections[it[1]], it[1], it[3]) }, contractSettings.map { listOf(it.section, it.card, it.words) })
    }

    @Test
    fun theSectionsHaveTheContractNames() {
        val names = Regex("""id: "([a-z]+)",\s+path: [^,]+,\s+label: "([^"]+)"""").findAll(contract).map { it.groupValues[1] to it.groupValues[2] }.toList()
        // The account and its devices share one screen (`plan/61`).
        assertEquals(names.filter { it.first != "devices" }, SettingsSection.entries.filter { it != SettingsSection.DEVICES }.map { it.id to it.label })
    }
}
