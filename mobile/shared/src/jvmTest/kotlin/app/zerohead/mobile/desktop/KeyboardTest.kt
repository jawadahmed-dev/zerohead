package app.zerohead.mobile.desktop

import app.zerohead.mobile.screens.ANSWERS
import app.zerohead.mobile.screens.TestPhone
import app.zerohead.mobile.screens.zoneAnswers
import app.zerohead.mobile.screens.taskJson
import app.zerohead.mobile.screens.agentJson
import app.zerohead.mobile.screens.NOW
import app.zerohead.mobile.screens.PARTS as HANDED_ON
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
import app.zerohead.mobile.screens.tasks.RunRoute
import app.zerohead.mobile.screens.tasks.TaskRoute
import app.zerohead.mobile.screens.team.AgentRoute
import app.zerohead.mobile.screens.team.MoveBotRoute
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

private val EVERYTHING = ANSWERS + SETTINGS_DESK.own() + KNOWLEDGE.own() + CHAT.own() + OFFICE.own() + mapOf(
    "standalone_chat.list" to """{"chats":[{"id":"old","title":"Launch notes","last_message_at":$NOW,"company_id":"c1"}]}""",
    "standalone_chat.get" to """{"chat":{"id":"old","title":"Launch notes","last_message_at":$NOW,"company_id":"c1"},"messages":[{"id":"msg","role":"user","content":"Which paper?","status":"complete","created_at":$NOW}],"has_more":false}""",
    "standalone_chat.attachments" to """{"attachments":[]}""",
    "standalone_chat.ui_blocks" to "[]",
    "personal_skills.get" to """{"skill":{"summary":{"path":"skills/brief.md","slug":"brief","scope":"personal","name":"Short briefs"},"frontmatter":{"name":"Short briefs"},"body":"Say it in one page.","raw":"Say it in one page.","revision":"s2"}}""",
    "skills.get" to """{"skill":{"summary":{"path":"skills/weekly.md","slug":"weekly","scope":"company","name":"Weekly letter"},"frontmatter":{"name":"Weekly letter"},"body":"Look at what was done.","raw":"Look at what was done.","revision":"s1","recent_changes":[{"id":"ch9","message":"Shorter","author":"agent:a1","author_name":"Ada","changed_at":$NOW,"paths":[]}],"recent_uses":[{"id":"u1","run_id":"r4","agent_id":"a1","created_at":$NOW}]}}""",
    "personal_skills.sources.list" to """{"sources":[{"id":"so1","name":"Studio skills","path":"/home/jo/skills","skill_count":2}]}""",
)

private val FAULT = """{"budgets":[{"id":"b1","scope":"company","limit_e7":2000000000,"warn_percent":80,"hard_stop":true}],"fault":{"raised_at":$NOW,"detail":"disk full"}}"""

private val PI = agentJson("a2", "Bo", "Buys what the workshop needs", ""","reports_to":"a1"""").replace("\"adapter\":\"claude_code\"", "\"adapter\":\"pi\"").replace("\"adapter_config\":{}", """"adapter_config":{"model":"openrouter/vendor/model"}""")

private const val CHANGED_FILE = """{"agent_id":"a2","revision":7,"company_read":false,"files":[{"path":"memory.md","approved":"Be kind.","state":"changed","review_id":"v1","observed_hash":"h1","observed":"Be kind and quick."}]}"""

/** A thread and what the chat shows of the work in it. */
private fun chat(id: String, chat: String, entries: String = "") = "bot_chats.entries task_id=$id" to
    """{"has_before":false,"chat":{"task_id":"$id","agent_id":"a1","title":"A thread","is_main":false,"generation":1,"last_seq":4,"last_read_seq":4,"state":"done"$chat},"entries":[{"seq":1,"kind":"owner","at":$NOW,"text":"Write the letter"}$entries]}"""

private val WORK = chat("th6", ""","asks":[{"id":"q1","kind":"decision","title":"Which paper?","options":["Matt","Glossy"],"agent_id":"a1","created_at":$NOW}]""",
    """,{"seq":2,"kind":"work","at":$NOW,"work":[{"id":"w1","task":{"id":"t1","title":"Order the parts","kind":"work"},"state":"working"},{"id":"w2","thread":{"task_id":"th1","title":"Supplier prices"},"state":"done","held":true}]}""")

/** One part of the app: its screens, and the folders whose dialogs come up there. */
private class Part(val folders: List<String>, val screens: List<Opening>, val shown: List<Shown> = emptyList())

/** **A new screen goes in here.** The test finds every route by itself and fails for one that is missing. */
private val PARTS = mapOf(
    "today" to Part(
        listOf("screens/home", "screens/search", "screens/start"),
        listOf(
            Opening(Section.TODAY), Opening(Section.TODAY, SearchRoute), Opening(Section.TODAY, CaptureRoute), Opening(Section.TODAY, OperatorRoute()), Opening(Section.TODAY, NewCompanyRoute),
            Opening(Section.TODAY, with = mapOf("budgets.list" to FAULT)),
        ),
        listOf(
            Shown(Opening(Section.TODAY, SearchRoute)) { type("Search workspace", "pause"); press("Pause all routines") },
            Shown(Opening(Section.TODAY, with = mapOf("memory.list" to """{"pages":[]}"""))) { press("More"); press("1 setup step left") },
            Shown(Opening(Section.TODAY, with = mapOf("agents.list" to """{"agents":[${agentJson("a1", "Ada", "Writes", ""","holds":[{"type":"budget_reached","budget_id":"b1","scope":"company"}]""")}]}"""))) { press("Raise budget") },
        ),
    ),
    "chats" to Part(
        listOf("screens/chats"),
        listOf(
            Opening(Section.TEAM, ChatRoute("ch1", "Ada")), Opening(Section.TEAM, ChatRoute("th2", "Ada")),
            Opening(Section.TEAM, ChatRoute("th6", "Ada"), mapOf(WORK)),
            Opening(Section.TEAM, ChatRoute("th9", "Ada"), mapOf(
                "connect.status" to ANSWERS.getValue("connect.status").replace("\"api_level\":80", "\"api_level\":90"),
                "agents.hold_status" to """{"held":false}""",
                chat("th9", "", """,{"seq":2,"kind":"result","at":$NOW,"text":"The boxes arrived.","task":${taskJson("boxes", 14, "Check delivery", "done", "a1")},"task_card":{"state":"done","ended":"done","newest":true,"cost_e7":0,"unpriced":true}}"""),
            )),
            Opening(Section.TEAM, ChatRoute("th7", "Ada"), mapOf(chat("th7", ""","asks":[],"archived_at":$NOW"""))),
            Opening(Section.TEAM, ChatRoute("th8", "Ada"), mapOf(chat("th8", ""","asks":[],"start":{"source":"summary","text":"The paper is matt.","source_task_id":"ch1"}"""))),
        ),
        // With the task beside it the chat is narrow, so a hand-off now opens as a dialog.
        listOf(Shown(Opening(Section.TEAM, ChatRoute("th4", "Ada"), mapOf(chat("th4", "", """,
            {"seq":2,"kind":"handoff","at":$NOW,"handoff":{"id":"h2","asked_by":"a1","bot":"a3","what":"Test the box","state":"working"}},
            {"seq":3,"kind":"work","at":$NOW,"work":[{"id":"w1","task":{"id":"t2","title":"Check delivery","kind":"work"},"state":"working"}]}""")))) {
            press("Hide the list")
            press("Open Check delivery")
            see("Write to this task")
            press(labels().first { it.startsWith("Open Test the box, for Kit") })
            see("What Ada asked Kit")
        }),
    ),
    "panel" to Part(
        listOf("screens/chats/BotPanel.kt", "screens/chats/BotCharacter.kt", "screens/chats/OldChatsScreen.kt"),
        listOf(Opening(Section.TEAM), Opening(Section.TEAM, BotPanelRoute("a1", "Ada")), Opening(Section.TEAM, BotPanelRoute("a6", "Sol")), Opening(Section.TEAM, OldChatsRoute), Opening(Section.TEAM, OldChatRoute("old"))),
        listOf(Shown(Opening(Section.TEAM)) { press(labels().first { it.startsWith("Everybody,") }); press("Add a teammate") }),
    ),
    "team" to Part(
        listOf("screens/team"),
        listOf(
            Opening(Section.TEAM, TeamRoute), Opening(Section.TEAM, NewAgentRoute), Opening(Section.TEAM, MoveBotRoute),
        ),
        listOf(
            Shown(Opening(Section.TEAM, NewAgentRoute)) { type("Name", "Jo"); escape() },
            Shown(Opening(Section.TEAM, MoveBotRoute)) { press("Read the message") },
        ),
    ),
    "agent" to Part(
        listOf("AgentScreen", "AgentLines", "FallbackLine", "SecretListEditor", "BotFiles").map { "screens/team/$it.kt" },
        listOf(
            Opening(Section.TEAM, AgentRoute("a1")),
            Opening(Section.TEAM, AgentRoute("a7"), mapOf("agents.get agent_id=a7" to """{"agent":${agentJson("a7", "Uma", "Answered the phone", ""","archived_at":$NOW""")}}""")),
            Opening(Section.TEAM, AgentRoute("a2"), mapOf("agents.get agent_id=a2" to """{"agent":$PI}""", "bot_files.get" to CHANGED_FILE)),
        ),
    ),
    "tasks" to Part(
        listOf("screens/tasks"),
        listOf(
            Opening(Section.TASKS), Opening(Section.TASKS, TaskRoute("t2")), Opening(Section.RUNS), Opening(Section.RUNS, RunRoute("r4")),
            // One with a task below it that is open, and a copy of the project for it alone.
            Opening(Section.TASKS, TaskRoute("t4"), mapOf(
                "tasks.get" to """{"task":${taskJson("t4", 4, "Draw the poster for the open day", "in_progress", "a4", ""","worktree":{"branch":"zerohead/t4","base_branch":"main","base_commit":"abc","status":"active","path":"/home/jo/work/t4"}""")}}""",
                "tasks.worktree_diff" to """{"files":[],"dirty_count":1,"ahead":2}""",
            )),
            // Somebody works on a part of it, with and without the one who handed it on.
            Opening(Section.TASKS, TaskRoute("t2"), HANDED_ON), Opening(Section.TASKS, TaskRoute("t2"), HANDED_ON + ("runs.list task_id=t2" to """{"runs":[]}""")),
            // The same on a computer that stops a task with all its parts at once.
            Opening(Section.TASKS, TaskRoute("t2"), HANDED_ON + mapOf(
                "runs.list task_id=t2" to """{"runs":[]}""", "agents.hold_status" to """{"held":false}""",
                "connect.status" to ANSWERS.getValue("connect.status").replace("\"api_level\":80", "\"api_level\":90"),
            )),
        ),
        listOf(
            Shown(Opening(Section.TEAM, ChatRoute("ch1", "Ada"))) { press("Add files or a task"); press("Create task") },
            // The menu of each task says the same, so the walk goes through it once.
            Shown(Opening(Section.TASKS, TaskRoute("t2"), HANDED_ON)) { press("More for this task"); press("Mark as done") },
            Shown(Opening(Section.TASKS, TaskRoute("t2"), HANDED_ON + mapOf(
                "runs.list task_id=t2" to """{"runs":[]}""", "agents.hold_status" to """{"held":false}""",
                "connect.status" to ANSWERS.getValue("connect.status").replace("\"api_level\":80", "\"api_level\":90"),
            ))) { press("More for this task"); press("Stop the work") },
        ),
    ),
    "memory" to Part(
        listOf("screens/memory", "screens/library"),
        listOf(
            Opening(Section.LIBRARY), Opening(Section.LIBRARY, MemoryRoute()), Opening(Section.LIBRARY, MemoryPageRoute("decisions/prices.md")), Opening(Section.LIBRARY, NewMemoryPageRoute()),
            Opening(Section.LIBRARY, MemorySearchRoute()), Opening(Section.LIBRARY, MemoryChangesRoute()), Opening(Section.LIBRARY, MemoryProposalsRoute()),
        ),
        listOf(
            Shown(Opening(Section.LIBRARY, MemoryPageRoute("decisions/prices.md"))) { press("Change it"); type("Markdown content", "Another price"); press("Cancel") },
            Shown(Opening(Section.LIBRARY, MemoryPageRoute("decisions/prices.md"), mapOf("memory.write" to "!This page was changed."))) {
                press("Change it"); type("Markdown content", "Another price"); press("Save page"); press("Load the new version")
            },
        ),
    ),
    "skills" to Part(
        listOf("screens/memory/SkillFolders.kt", "screens/memory/SkillDetailScreen.kt"),
        listOf(
            Opening(Section.LIBRARY, SkillsRoute), Opening(Section.LIBRARY, NewSkillRoute(true)), Opening(Section.LIBRARY, CompanySkillsRoute()),
            Opening(Section.LIBRARY, SkillRoute("skills/brief.md")), Opening(Section.LIBRARY, CompanySkillRoute("skills/release.md")),
        ),
        listOf(
            Shown(Opening(Section.LIBRARY, SkillsRoute)) { press("Import / Link folder"); press("Remove Studio skills") },
        ),
    ),
    "work" to Part(
        listOf("screens/work"),
        listOf(
            Opening(Section.GRAPH), Opening(Section.VIEWS), Opening(Section.VIEWS, ViewRoute("l1")), Opening(Section.PROJECTS), Opening(Section.ROUTINES), Opening(Section.ROUTINES, RoutineRoute("rt1")),
            Opening(Section.ACTIVITY), Opening(Section.LIBRARY, MediaRoute),
        ),
        listOf("Every few hours", "At times I choose").map { choice ->
            Shown(Opening(Section.ROUTINES, RoutineRoute("rt1"), zoneAnswers)) {
                press("When"); press("Once a day"); press(choice)
                if (choice == "At times I choose") { press("Add a time"); type("Time 2", "14:30") }
            }
        },
    ),
    "answers" to Part(
        listOf("screens/inbox", "screens/approvals"),
        listOf(Opening(Section.INBOX), Opening(Section.INBOX, ItemRoute("i2")), Opening(Section.INBOX, ItemRoute("i3")), Opening(Section.APPROVALS), Opening(Section.APPROVALS, ApprovalRoute("p1"))),
    ),
    "money" to Part(
        listOf("screens/spending"),
        listOf(Opening(Section.SPENDING), Opening(Section.SPENDING, CostsRoute), Opening(Section.SPENDING, UsageRoute), Opening(Section.SPENDING, with = mapOf("budgets.list" to FAULT))),
    ),
    "connectors" to Part(
        listOf("screens/connectors", "screens/browser"),
        listOf(
            Opening(Section.CONNECTORS), Opening(Section.CONNECTORS, ConnectorRoute("k1")), Opening(Section.CONNECTORS, BrowserRoute()),
            Opening(Section.CONNECTORS, ConnectorRoute("k3"), MAIL.filter { (name, _) -> listOf("connectors.", "composio.", "triggers.").any(name::startsWith) } + ("companies.settings" to """{"settings":{"granular_connector_access":true}}""")),
        ),
        listOf(
            Shown(Opening(Section.CONNECTORS, BrowserRoute(), browserAnswers("active").filterKeys { it.startsWith("browser.") })) { press("Hand back") },
            Shown(Opening(Section.CONNECTORS, BrowserRoute(), browserAnswers("none").filterKeys { it.startsWith("browser.") })) { press("Stop browser") },
        ),
    ),
    "settings" to Part(
        listOf("screens/settings"),
        listOf("general", "company").map { Opening(Section.SETTINGS, SettingsRoute(it)) },
        listOf(Shown(Opening(Section.SETTINGS, SettingsRoute("general"), zoneAnswers)) {
            press("Change time zone")
            type("Search time zones", "London")
        }),
    ),
    "tools" to Part(
        listOf("BrowserCard", "TrackerPolicyEditor").map { "screens/settings/$it.kt" },
        listOf(Opening(Section.SETTINGS, SettingsRoute("tools"))),
    ),
    "keys" to Part(
        listOf("ComposioCard", "OpenRouterCard").map { "screens/settings/$it.kt" },
        listOf(
            Opening(Section.SETTINGS, SettingsRoute("tools"), mapOf(
                "composio.status" to """{"key":{"set":true},"triggers":{"on":true,"linked":true}}""",
                "composio.cli_status" to """{"offered":true,"phase":"missing","install":{"command":"curl -fsSL https://composio.dev/install | bash","output":[]}}""",
            )),
            Opening(Section.SETTINGS, SettingsRoute("tools"), mapOf("openrouter.status" to """{"key":{"set":true}}""")),
        ),
    ),
    "devices" to Part(
        listOf("screens/settings/AgentToolsScreen.kt", "screens/settings/ChatBridgeCard.kt", "desktop/SignedIn.kt"),
        listOf("notifications", "devices").map { Opening(Section.SETTINGS, SettingsRoute(it)) } +
            listOf(Opening(Section.SETTINGS, AgentToolsRoute), Opening(Section.SETTINGS, SaveRoute), Opening(Section.SETTINGS, ChecklistRoute)),
    ),
)

/** Folders whose dialogs another test goes through, with [stops]. */
private val ELSEWHERE = setOf(
    // `SignedInTest`
    "screens/account",
    // `DataScreensTest`
    "screens/data",
    // The parts all of them are made of, and what comes up all over the walk: a folder, a model, dictation, the menus of the sidebar.
    "parts", "shared", "shell", "desktop",
)

/** The app with the keyboard alone: `plan/61-build-plan.md`, C12. */
class KeyboardTest {
    /** A dialog in the source, and the names it can have on the screen. */
    private class Written(val key: String, val title: Regex?)

    private val call = Regex("""(?<!fun )\b(?:Sheet|ConfirmSheet)\(\s*("(?:[^"\\]|\\.)*"|[^\s,][^,\n]*)""")
    private val hole = Regex("""\$\{(?:[^{}]|\{[^{}]*})*}|\$\w+""")

    private fun written(folder: String): List<Written> = File("src/commonMain/kotlin/app/zerohead/mobile", folder).walk().maxDepth(1).filter { it.extension == "kt" }.flatMap { file ->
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
        val known = Keyboard.Known()
        fun window(at: Opening, test: TestPhone.(Keyboard) -> Unit) = openDesk(EVERYTHING + at.with, height = 900, chosen = quiet) { desk ->
            waitFor("the company") { desk.desk.here != null && has("Today") }
            val keyboard = Keyboard(this, desk.desk, known)
            test(keyboard)
            wrong += keyboard.wrong
            opened += keyboard.opened
        }
        // What a list shows is pressed once, and not again beside each thing that is in it.
        val lists = mutableMapOf<Section, Set<String>>()
        for (screen in part.screens) {
            var missed = emptySet<String>()
            window(screen) { keyboard ->
                val names = keyboard.walk(screen, if (screen.route == null) emptySet() else lists[screen.section].orEmpty())
                if (screen.route == null) lists[screen.section] = names
                missed = keyboard.missed
            }
            // A filter or a view that was pressed hides the rest of the screen, so that is done in a new window.
            var rounds = 0
            while (missed.isNotEmpty() && rounds++ < 6) window(screen) { keyboard ->
                // The other way round each time, because one press may take the rest away.
                keyboard.walk(screen, only = if (rounds % 2 == 0) missed else missed.reversed().toSet())
                missed = keyboard.missed.takeIf { it.size < missed.size }.orEmpty()
            }
        }
        for (one in part.shown) try {
            window(one.at) { keyboard ->
                keyboard.open(one.at)
                one.open(this)
                keyboard.shown(one.at.route?.let { it::class.simpleName } ?: one.at.section.label)
            }
        } catch (error: AssertionError) {
            wrong += "${one.at.route ?: one.at.section}: ${error.message}"
        }
        // A file may belong to another part than its folder.
        val others = PARTS.values.filter { it !== part }.flatMap { it.folders }.filter { it.endsWith(".kt") }.map { it.substringAfterLast('/') }
        for (dialog in part.folders.flatMap(::written).filter { it.key.substringBefore(':') !in others }) {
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
    @Test fun panel() = part("panel")
    @Test fun team() = part("team")
    @Test fun agent() = part("agent")
    @Test fun tasks() = part("tasks")
    @Test fun memory() = part("memory")
    @Test fun skills() = part("skills")
    @Test fun work() = part("work")
    @Test fun answers() = part("answers")
    @Test fun money() = part("money")
    @Test fun connectors() = part("connectors")
    @Test fun settings() = part("settings")
    @Test fun tools() = part("tools")
    @Test fun keys() = part("keys")
    @Test fun devices() = part("devices")

    @Test
    fun theBar() {
        var wrong = emptySet<String>()
        openDesk(EVERYTHING, height = 900, chosen = emptyMap()) { at ->
            see("need you")
            wrong = Keyboard(this, at.desk).also { it.sidebar() }.wrong
        }
        assertEquals("", wrong.joinToString("\n"))
    }

    @Test
    fun noScreenIsLeftOut() {
        val classes = File(Section::class.java.protectionDomain.codeSource.location.toURI())
        assertTrue(classes.isDirectory, "the compiled app is where this test looks: $classes")
        val routes = classes.walk().filter { it.name.endsWith("Route.class") && '$' !in it.name }.map { it.nameWithoutExtension }.toSet()
        assertTrue(routes.size > 40, "$routes")
        val walked = PARTS.values.flatMap { it.screens }.map { (it.route ?: it.section.root)::class.java.simpleName }.toSet()
        // Nothing is open beside a list. Only a phone has a page for the week and one for More.
        assertEquals(emptySet(), routes - walked - setOf("NothingRoute", "WeekRoute", "MoreRoute"), "these screens are in no part of PARTS")
        assertEquals(emptySet(), Section.entries.toSet() - PARTS.values.flatMap { it.screens }.map { it.section }.toSet())
    }

    /** `SelectionContainer` alone is a stop for Tab that nobody sees. */
    @Test
    fun wordsToSelectAreSelectable() {
        val files = File("src/commonMain").walk().filter { it.extension == "kt" && it.name != "Selectable.kt" }
        assertEquals(emptyList(), files.filter { "SelectionContainer" in it.readText() }.map { it.name }.toList(), "use `Selectable` of parts/ there")
    }

    @Test
    fun noFolderWithDialogsIsLeftOut() {
        val home = File("src/commonMain/kotlin/app/zerohead/mobile")
        val folders = home.walk().filter { it.extension == "kt" }.map { it.parentFile.relativeTo(home).invariantSeparatorsPath }.toSet().filter { written(it).isNotEmpty() }
        assertEquals(emptyList(), folders - PARTS.values.flatMap { it.folders }.toSet() - ELSEWHERE, "the dialogs in these folders are in no part of PARTS")
    }

    private companion object {
        /** The words on a dialog whose title is made elsewhere. */
        val TITLES = mapOf(
            "NewAgentScreen.kt: heading[activeStep]" to "What should it do\\?",
            "MoveBotScreen.kt: title" to "Move from Grok Bot",
            "AgentLines.kt: field.label" to "Name",
            "DeskTeam.kt: title" to "Move Bo to Design\\?",
            "BotFiles.kt: title" to ".*memory\\.md.*",
            "TeamScreen.kt: team?.name ?: \"New team\"" to "Design",
            "SecretListEditor.kt: spec.label" to "Environment",
            "ChatDialogs.kt: title" to "Rename thread",
            "ChatEntries.kt: if (ask.kind == \"run_limit\") \"Continue?\" else \"Answer “\$selected”?\"" to "Answer “Matt”\\?",
            "BotPanel.kt: file.path" to "memory\\.md",
            "HomeSheets.kt: if (about.scope == \"company\") \"Raise the company budget\" else \"Raise \${about.name}'s budget\"" to "Raise the company budget",
            "SkillFolders.kt: when (mode) { \"import\" -> \"Import skills\"; \"link\" -> \"Link folder\"; else -> \"Skill sources\" }" to "Link folder",
            "RoutineScreens.kt: label" to "What to do",
            "ProjectScreens.kt: editing?.let { \"Edit \${it.name}\" } ?: \"New project\"" to "New project",
            "BudgetsScreen.kt: \"\${if (budget == null) \"" to "Set budget: Kit",
            "ApproveSheet.kt: approval.title.trim().ifEmpty { \"Approve this request?\" }" to "Send the order to the supplier",
            "ConnectorDetailScreen.kt: call.exposedName" to "x_gmail_.*",
            "ConnectorTriggers.kt: if (trigger == null) \"Add a trigger\" else \"Edit \${trigger.name}\"" to "Add a trigger",
            "ConnectorsScreen.kt: if (connector == null) \"Sign in to \${app.name}\" else \"Sign in to \${app.name} again\"" to "Sign in to Linear again",
            "ConnectorsScreen.kt: if (connector == null) \"Any other MCP server\" else \"Edit connector\"" to "Edit connector",
        ).mapValues { Regex(it.value) }

        /** Dialogs the walk does not open, with why. */
        val NOT_WALKED = mapOf(
            "Apps.kt: \"Connect an app\"" to "Only in the look `AppsLook.BUTTON`. `AppsTest` opens it.",
            "SignedIn.kt: \"Let your agents work again?\"" to "Before the company opens. SignedInTest walks this question, the form and local setup with stops.",
            "NewAgentScreen.kt: \"Meet \${agent.name}\"" to "Only after an agent was made, which the walk does not do. `MobileTeamScreensTest` has it.",
            "FallbackLine.kt: \"Add paid fallback?\"" to "Only after a paid model was chosen and saved in Fallback models, which is walked.",
            "ChatDialogs.kt: \"Find in this chat\"" to "Only on a phone. A window has a bar over the messages.",
            "Frame.kt: if (paired) \"Forget this computer?\" else \"Sign out?\"" to "Only on a phone. The window's own is in `SignedInTest`.",
            "MemoryReviewScreen.kt: \"Change diff\"" to "Only on a phone. In a window it stands beside the list.",
            "MemoryReviewScreen.kt: \"Review change\"" to "Only on a phone and in a narrow window. Else it stands beside the list.",
            "PhoneTasks.kt: \"Search and filter\"" to "Only on a phone. In a window the filters stand over the list.",
            "LibraryParts.kt: kind" to "Only on a phone. A window has `DeskViewer`.",
            "GraphScreen.kt: \"Filters\"" to "Only on a phone. In a window they stand beside the map.",
            "RemoteAccessCard.kt: \"Refuse \${device.name}?\"" to "Only for the device in use, which through the relay is a phone.",
        )
    }
}
