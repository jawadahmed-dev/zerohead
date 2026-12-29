package app.zerohead.mobile.contract

import app.zerohead.mobile.lib.settingsIndex
import app.zerohead.mobile.repo
import app.zerohead.mobile.screens.settings.SettingsSection
import kotlin.test.Test
import kotlin.test.assertEquals

/** The search in Settings knows what the web app's search knows (`SETTINGS_INDEX`). */
class SettingsIndexTest {
    private val web = repo.resolve("contract/settingsIndex.ts").readText()

    @Test
    fun everySettingOfTheWebIsFoundHereToo() {
        val sections = Regex("""^  "?([a-z-]+)"?: "([a-z]+)",$""", RegexOption.MULTILINE).findAll(web).associate { it.groupValues[1] to it.groupValues[2] }
        val entries = Regex("""\{ hash: "([^"]+)", label: "([^"]+)", words: "([^"]+)" \}""").findAll(web).map { it.groupValues }.toList()
        assertEquals(entries.map { listOf(sections[it[1]], it[1], it[3]) }, settingsIndex.map { listOf(it.section, it.card, it.words) })
    }

    @Test
    fun theSectionsHaveTheNamesOfTheWeb() {
        val names = Regex("""id: "([a-z]+)",\s+path: [^,]+,\s+label: "([^"]+)"""").findAll(web).map { it.groupValues[1] to it.groupValues[2] }.toList()
        assertEquals(names, SettingsSection.entries.map { it.id to it.label })
    }
}
