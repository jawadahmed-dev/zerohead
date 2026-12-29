package app.zerohead.mobile.desktop

import app.zerohead.mobile.screens.ANSWERS
import app.zerohead.mobile.screens.approvals.ApprovalRoute
import app.zerohead.mobile.screens.browser.BrowserRoute
import app.zerohead.mobile.screens.chats.BotPanelRoute
import app.zerohead.mobile.screens.chats.ChatRoute
import app.zerohead.mobile.screens.chats.OldChatRoute
import app.zerohead.mobile.screens.chats.OldChatsRoute
import app.zerohead.mobile.screens.connectors.ConnectorRoute
import app.zerohead.mobile.screens.data.ChecklistRoute
import app.zerohead.mobile.screens.data.SaveRoute
import app.zerohead.mobile.screens.inbox.ItemRoute
import app.zerohead.mobile.screens.memory.CompanySkillRoute
import app.zerohead.mobile.screens.memory.CompanySkillsRoute
import app.zerohead.mobile.screens.memory.MemoryChangesRoute
import app.zerohead.mobile.screens.memory.MemoryPageRoute
import app.zerohead.mobile.screens.memory.MemoryProposalsRoute
import app.zerohead.mobile.screens.memory.MemoryRoute
import app.zerohead.mobile.screens.memory.MemorySearchRoute
import app.zerohead.mobile.screens.memory.NewMemoryPageRoute
import app.zerohead.mobile.screens.memory.NewSkillRoute
import app.zerohead.mobile.screens.memory.SkillRoute
import app.zerohead.mobile.screens.memory.SkillsRoute
import app.zerohead.mobile.screens.search.CaptureRoute
import app.zerohead.mobile.screens.search.OperatorRoute
import app.zerohead.mobile.screens.search.SearchRoute
import app.zerohead.mobile.screens.settings.AgentToolsRoute
import app.zerohead.mobile.screens.settings.SettingsRoute
import app.zerohead.mobile.screens.spending.CostsRoute
import app.zerohead.mobile.screens.spending.UsageRoute
import app.zerohead.mobile.screens.start.NewCompanyRoute
import app.zerohead.mobile.screens.tasks.NewTaskRoute
import app.zerohead.mobile.screens.tasks.RunRoute
import app.zerohead.mobile.screens.tasks.TaskRoute
import app.zerohead.mobile.screens.team.AgentRoute
import app.zerohead.mobile.screens.team.NewAgentRoute
import app.zerohead.mobile.screens.team.TeamRoute
import app.zerohead.mobile.screens.work.MediaRoute
import app.zerohead.mobile.screens.work.RoutineRoute
import app.zerohead.mobile.screens.work.ViewRoute
import app.zerohead.mobile.shell.Section
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What a group of answers says beyond the common ones. */
private fun Map<String, String>.own() = filter { ANSWERS[it.key] != it.value }

private val EVERYTHING = ANSWERS + SETTINGS_DESK.own() + KNOWLEDGE.own() + CHAT.own() + OFFICE.own()

/** One part of the app: its screens, and the folders whose dialogs come up there. */
private class Part(val folders: List<String>, vararg val screens: Opening)

/** **A new screen goes in here.** The test finds every route by itself and fails for one that is missing. */
private val PARTS = mapOf(
    "today" to Part(
        listOf("screens/home", "screens/search", "screens/start"), Opening(Section.TODAY), Opening(Section.TODAY, SearchRoute), Opening(Section.TODAY, CaptureRoute),
        Opening(Section.TODAY, OperatorRoute()), Opening(Section.TODAY, NewCompanyRoute),
    ),
    "chats" to Part(
        listOf("screens/chats"), Opening(Section.TEAM), Opening(Section.TEAM, ChatRoute("ch1", "Ada")), Opening(Section.TEAM, ChatRoute("th2", "Ada")),
        Opening(Section.TEAM, BotPanelRoute("a1", "Ada")), Opening(Section.TEAM, OldChatsRoute), Opening(Section.TEAM, OldChatRoute("o1")),
    ),
    "team" to Part(listOf("screens/team"), Opening(Section.TEAM, TeamRoute), Opening(Section.TEAM, AgentRoute("a1")), Opening(Section.TEAM, NewAgentRoute)),
    "tasks" to Part(listOf("screens/tasks"), Opening(Section.TASKS), Opening(Section.TASKS, TaskRoute("t2")), Opening(Section.TASKS, NewTaskRoute()), Opening(Section.RUNS), Opening(Section.RUNS, RunRoute("r4"))),
    "memory" to Part(
        listOf("screens/memory", "screens/library"), Opening(Section.LIBRARY), Opening(Section.LIBRARY, MemoryRoute()), Opening(Section.LIBRARY, MemoryPageRoute("decisions/prices.md")),
        Opening(Section.LIBRARY, NewMemoryPageRoute()), Opening(Section.LIBRARY, MemorySearchRoute()), Opening(Section.LIBRARY, MemoryChangesRoute()), Opening(Section.LIBRARY, MemoryProposalsRoute()),
        Opening(Section.LIBRARY, MediaRoute),
    ),
    "skills" to Part(
        emptyList(), Opening(Section.LIBRARY, SkillsRoute), Opening(Section.LIBRARY, SkillRoute("skills/brief.md")), Opening(Section.LIBRARY, NewSkillRoute(true)),
        Opening(Section.LIBRARY, CompanySkillsRoute()), Opening(Section.LIBRARY, CompanySkillRoute("skills/release.md")),
    ),
    "work" to Part(listOf("screens/work"), Opening(Section.GRAPH), Opening(Section.VIEWS), Opening(Section.VIEWS, ViewRoute("l1")), Opening(Section.PROJECTS), Opening(Section.ROUTINES), Opening(Section.ROUTINES, RoutineRoute("rt1")), Opening(Section.ACTIVITY)),
    "answers" to Part(listOf("screens/inbox", "screens/approvals"), Opening(Section.INBOX), Opening(Section.INBOX, ItemRoute("i2")), Opening(Section.INBOX, ItemRoute("i3")), Opening(Section.APPROVALS), Opening(Section.APPROVALS, ApprovalRoute("p1"))),
    "money" to Part(listOf("screens/spending"), Opening(Section.SPENDING), Opening(Section.SPENDING, CostsRoute), Opening(Section.SPENDING, UsageRoute)),
    "connectors" to Part(listOf("screens/connectors", "screens/browser"), Opening(Section.CONNECTORS), Opening(Section.CONNECTORS, ConnectorRoute("k1")), Opening(Section.CONNECTORS, BrowserRoute())),
    "settings" to Part(
        listOf("screens/settings"), *listOf("general", "company", "tools", "notifications", "devices").map { Opening(Section.SETTINGS, SettingsRoute(it)) }.toTypedArray(),
        Opening(Section.SETTINGS, AgentToolsRoute), Opening(Section.SETTINGS, SaveRoute), Opening(Section.SETTINGS, ChecklistRoute),
    ),
)

/** The app with the keyboard alone: `plan/61-build-plan.md`, C12. */
class KeyboardTest {
    /** A dialog in the source, and the names it can have on the screen. */
    private class Written(val key: String, val title: Regex?)

    private val call = Regex("""(?<!fun )\b(?:Sheet|ConfirmSheet)\(\s*("(?:[^"\\]|\\.)*"|[^\s,][^,\n]*)""")
    private val hole = Regex("""\$\{(?:[^{}]|\{[^{}]*})*}|\$\w+""")

    private fun written(folder: String): List<Written> = File("src/commonMain/kotlin/app/zerohead/mobile", folder).walk().filter { it.extension == "kt" }.flatMap { file ->
        call.findAll(file.readText().lines().filterNot { it.trimStart().startsWith("*") || it.trimStart().startsWith("//") }.joinToString("\n")).map { found ->
            val said = found.groupValues[1]
            // Words that depend on something are looked up in TITLES.
            val title = if (!said.startsWith('"') || "\${if" in said) null else {
                val words = said.removeSurrounding("\"").replace("\\\"", "\"")
                val parts = hole.split(words).map(Regex::escape)
                Regex(parts.joinToString(".*"), RegexOption.DOT_MATCHES_ALL)
            }
            Written("${file.name}: $said", title)
        }
    }.distinctBy { it.key }.toList()

    /** Without the line about a new version, which stands over every screen and is walked once. */
    private val quiet = mapOf("zerohead.update_notice_dismissed" to "0.36.0")

    private fun part(name: String) {
        val part = PARTS.getValue(name)
        val wrong = linkedSetOf<String>()
        val opened = linkedSetOf<String>()
        // What a list shows is pressed once, and not again beside each thing that is in it.
        val lists = mutableMapOf<Section, Set<String>>()
        for (screen in part.screens) openDesk(EVERYTHING, height = 900, chosen = if (screen.route == null && name == "today") emptyMap() else quiet) { at ->
            see("need you")
            val keyboard = Keyboard(this, at)
            val names = keyboard.walk(screen, if (screen.route == null) emptySet() else lists[screen.section].orEmpty())
            if (screen.route == null) lists[screen.section] = names
            wrong += keyboard.wrong
            opened += keyboard.opened
        }
        for (dialog in part.folders.flatMap(::written)) {
            val came = dialog.title?.let { title -> opened.any(title::matches) } ?: TITLES[dialog.key]?.let { title -> opened.any(title::matches) } ?: false
            val known = NOT_WALKED[dialog.key]
            if (!came && known == null) wrong += "The dialog ${dialog.key} never came up. Open it here, or say in NOT_WALKED why not."
            if (came && known != null) wrong += "The dialog ${dialog.key} does come up. Take it out of NOT_WALKED."
        }
        println("$name opened: $opened")
        assertEquals("", wrong.joinToString("\n"), "$name with the keyboard alone")
    }

    @Test fun today() = part("today")
    @Test fun chats() = part("chats")
    @Test fun team() = part("team")
    @Test fun tasks() = part("tasks")
    @Test fun memory() = part("memory")
    @Test fun skills() = part("skills")
    @Test fun work() = part("work")
    @Test fun answers() = part("answers")
    @Test fun money() = part("money")
    @Test fun connectors() = part("connectors")
    @Test fun settings() = part("settings")

    @Test
    fun theSidebar() {
        var wrong = emptySet<String>()
        openDesk(EVERYTHING, height = 900, chosen = quiet) { at ->
            see("need you")
            wrong = Keyboard(this, at).also { it.sidebar() }.wrong
        }
        assertEquals("", wrong.joinToString("\n"))
    }

    @Test
    fun noScreenIsLeftOut() {
        val classes = File(Section::class.java.protectionDomain.codeSource.location.toURI())
        assertTrue(classes.isDirectory, "the compiled app is where this test looks: $classes")
        val routes = classes.walk().filter { it.name.endsWith("Route.class") && '$' !in it.name }.map { it.nameWithoutExtension }.toSet()
        assertTrue(routes.size > 40, "$routes")
        val walked = PARTS.values.flatMap { it.screens.toList() }.map { (it.route ?: it.section.root)::class.java.simpleName }.toSet()
        // Nothing is open beside a list.
        assertEquals(emptySet(), routes - walked - "NothingRoute", "these screens are in no part of PARTS")
        assertEquals(emptySet(), Section.entries.toSet() - PARTS.values.flatMap { it.screens.toList() }.map { it.section }.toSet())
    }

    private companion object {
        /** The words on a dialog whose title is made elsewhere. */
        val TITLES = mapOf<String, Regex>()

        /** Dialogs the walk does not open, with why. */
        val NOT_WALKED = mapOf<String, String>()
    }
}
