package app.zerohead.mobile.screens.data

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.data.CompanyThings
import app.zerohead.mobile.data.YourDataChanges
import app.zerohead.mobile.data.install
import app.zerohead.mobile.data.rememberLive
import app.zerohead.mobile.data.yourData
import app.zerohead.mobile.desktop.LocalDesk
import app.zerohead.mobile.icons.Icon
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.adapterLabel
import app.zerohead.mobile.lib.capitalize
import app.zerohead.mobile.lib.countWord
import app.zerohead.mobile.model.HarnessInfo
import app.zerohead.mobile.model.RestoreChecklist
import app.zerohead.mobile.parts.Chevron
import app.zerohead.mobile.parts.ConfirmSheet
import app.zerohead.mobile.parts.Label
import app.zerohead.mobile.parts.ListCard
import app.zerohead.mobile.parts.ListRow
import app.zerohead.mobile.parts.MainButton
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.Say
import app.zerohead.mobile.parts.Screen
import app.zerohead.mobile.parts.live
import app.zerohead.mobile.screens.settings.AgentToolsRoute
import app.zerohead.mobile.screens.settings.SettingsRoute
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.shell.Section
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.withTimeoutOrNull

/** One line of the list. [go] opens where it is done, and null is for what only the person can do. */
private class ToDo(val title: String, val note: String?, val done: Boolean = false, val go: (() -> Unit)? = null)

/** After setting up from a file: what is left to do, and then the agents may start. */
@Composable
internal fun ChecklistScreen(here: Here) {
    val computer = here.computer
    val list = rememberLive(computer, "your-data/checklist", YourDataChanges::holds) { computer.yourData.checklist() }
    val tools = rememberLive(computer, "your-data/tools-now", { it.name.startsWith("harness.") }) { computer.install.tools() }
    val things = rememberLive(computer, "your-data/things", YourDataChanges::things) { computer.yourData.things() }
    var asking by remember { mutableStateOf(false) }
    Screen(here.onBack) {
        live(list, "Looking at what is left to do…") { left ->
            item("say") {
                Say(
                    if (left.held) "Your companies are here. Your agents wait for you." else "Your agents work here.",
                    if (left.computer.isEmpty()) "This data never came from a file." else "Everything came from ${left.computer}.",
                )
            }
            if (left.held) item("start") {
                Note("Do what you need from this list first. Whatever is not done can wait: an agent that needs it tells you.", Modifier.padding(top = 10.dp, bottom = 12.dp))
                MainButton("Start my agents here…") { asking = true }
                WhatStarts(left)
            }
            for ((title, all) in toDo(here, left, tools.value.orEmpty(), things.value.orEmpty())) if (all.isNotEmpty()) item(title) {
                Label(title)
                ListCard { all.forEachIndexed { at, one -> ToDoRow(one, at < all.lastIndex) } }
            }
            if (left.previous.isNotEmpty()) item("previous") {
                Label("What was here before")
                for (one in left.previous) Note("It is kept in the folder ${one.name}, ${sizeWords(one.bytes)}, beside your companies. Delete it yourself when you no longer need it.")
            }
        }
    }
    val left = list.value
    if (asking && left != null) StartHereSheet(here, left, { asking = false }) { list.refresh() }
}

@Composable
private fun ToDoRow(one: ToDo, line: Boolean) = ListRow(
    one.title, one.note, one.go, noteLines = 4, line = line,
    leading = { Icon(if (one.done) Lucide.CheckCircle2 else Lucide.Circle, size = 18.dp) },
    trailing = { if (one.go != null) Chevron() },
)

@Composable
private fun WhatStarts(left: RestoreChecklist) {
    val tasks = "${counted(left.waitingTasks, "task")} ${if (left.waitingTasks == 1) "goes" else "go"} on at once".takeIf { left.waitingTasks > 0 }
    val routines = left.routines.size.let { "${counted(it, "routine")} ${if (it == 1) "runs at its times" else "run at their times"} again".takeIf { _ -> it > 0 } }
    val both = listOfNotNull(tasks, routines).joinToString(", and ")
    if (both.isNotEmpty()) Note("Then $both.", Modifier.padding(top = 10.dp))
}

private fun toDo(here: Here, left: RestoreChecklist, tools: List<HarnessInfo>, things: List<CompanyThings>): List<Pair<String, List<ToDo>>> {
    /** Another company first, when it is there. */
    fun open(company: String?, section: Section) {
        here.sections.open(section)
        if (company != null && company != here.company.id) here.choose(company)
    }
    fun ownerOf(project: String) = things.firstOrNull { one -> one.projects.any { it.name == project } }
    return listOf(
        "AI tools to connect" to left.aiTools.map { tool ->
            val now = tools.firstOrNull { it.harness == tool }
            val ready = now?.state == "connected" && now.check?.signIn != "not_signed_in"
            ToDo(now?.label ?: adapterLabel(tool), if (ready) "Connected" else "Install it if it is missing, and sign in", ready) { here.go(AgentToolsRoute) }
        },
        "Project folders to choose" to left.projectFolders.map { folder ->
            val company = ownerOf(folder.project)
            val path = company?.projects?.firstOrNull { it.name == folder.project }?.path.orEmpty()
            ToDo(folder.project, if (path.isNotEmpty()) path else "Was in ${folder.path}. Copy it, or get it from Git again, and choose it here.", path.isNotEmpty()) { open(company?.company?.id, Section.PROJECTS) }
        },
        "Apps to sign in to again" to left.apps.map { app ->
            val company = things.firstOrNull { one -> one.connectors.any { it.name == app } }
            val now = company?.connectors?.firstOrNull { it.name == app }?.signIn
            ToDo(app, if (now?.needsSignIn == false) "Signed in" else company?.company?.name?.let { "In $it" }, now?.needsSignIn == false) { open(company?.company?.id, Section.CONNECTORS) }
        },
        "Messages in other apps" to left.chatBridges.distinct().map { bridge ->
            val name = if (bridge == "whatsapp") "WhatsApp" else capitalize(bridge)
            ToDo(name, if (bridge == "whatsapp") "Set it up again" else "Pair yourself again") { here.go(SettingsRoute("notifications", "chat-bridge")) }
        },
        "Look at these before your agents start" to listOfNotNull(
            left.triggers.takeIf { it.isNotEmpty() }?.let { ToDo(someOf(it), "What starts work when something happens in an app is off. Turn it on again on the app's page.") { open(null, Section.CONNECTORS) } },
            left.programs.takeIf { it.isNotEmpty() }?.let { ToDo("Programs of your own", "${someOf(it)}. Check that they are on this computer too.") },
            left.addresses.takeIf { it.isNotEmpty() }?.let { ToDo("Addresses your agents use", "${someOf(it)}. Check that this computer reaches them.") },
            left.environmentNames.takeIf { it.isNotEmpty() }?.let { ToDo("Settings of your agents", "${someOf(it)}. Some may name a folder or a program of the old computer.") },
            left.linkedSkills.takeIf { it.isNotEmpty() }?.let { ToDo("Skills in folders of their own", "${someOf(it)}. Copy them, and link them again.") },
            ToDo("Voice", "Set up the local voice program again") { here.go(SettingsRoute("tools", "voice")) }.takeIf { left.whisper },
            ToDo("Your agents' browser", "Set it up here, and sign in to the websites it was signed in to") { here.go(SettingsRoute("tools", "browser")) }.takeIf { left.browser },
            left.uncommitted.takeIf { it.isNotEmpty() }?.let { all ->
                ToDo("Unfinished changes in ${counted(all.size, "task")}", "${someOf(all.map { it.title })}. They are kept in the folder patches beside your companies, and nothing puts them back by itself.")
            },
            left.renamed.takeIf { it.isNotEmpty() }?.let { all -> ToDo("${capitalize(countWord(all.size))} ${if (all.size == 1) "file has" else "files have"} a new name", someOf(all.map { "${it.original}, now ${it.savedAs}" }, 3)) },
        ),
    )
}

/** The one question before anything runs here. */
@Composable
private fun StartHereSheet(here: Here, left: RestoreChecklist, onClose: () -> Unit, started: () -> Unit) {
    val account = LocalDesk.current?.data?.account?.takeIf { it.email != null }
    val computer = here.computer
    var before by remember { mutableStateOf<String?>(null) }
    var looked by remember { mutableStateOf(account == null) }
    LaunchedEffect(account) {
        before = withTimeoutOrNull(5.seconds) { account?.placeBefore() }
        looked = true
    }
    // It is not asked before everything stands there.
    if (!looked) return
    ConfirmSheet(
        "Start your agents here?",
        listOfNotNull(
            stillRunning(left.computer) + " Close it there first.",
            "${counted(left.waitingTasks, "task")} ${if (left.waitingTasks == 1) "goes" else "go"} on here at once.".takeIf { left.waitingTasks > 0 },
            before?.let { "The zerohead that was here before the file leaves your account, where it is called $it. This one takes its place." },
        ).joinToString(" "),
        "It is off there. Start here", onClose, out = "Not yet",
    ) {
        // The account has to know first that they run here, so that the other computer puts its own on hold.
        account?.letIn(computer)
        computer.yourData.startHere()
        started()
        onClose()
    }
}
