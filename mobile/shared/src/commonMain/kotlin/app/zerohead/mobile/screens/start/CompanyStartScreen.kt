package app.zerohead.mobile.screens.start

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.data.*
import app.zerohead.mobile.desktop.HoldRestart
import app.zerohead.mobile.desktop.LocalDesk
import app.zerohead.mobile.desktop.THIS_SYSTEM
import app.zerohead.mobile.lib.MOVE_BOT
import app.zerohead.mobile.lib.firstTool
import app.zerohead.mobile.model.Company
import app.zerohead.mobile.parts.*
import app.zerohead.mobile.rpc.LostError
import app.zerohead.mobile.screens.chats.ChatRoute
import app.zerohead.mobile.screens.settings.ToolSignIn
import app.zerohead.mobile.screens.team.MoveBotRoute
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.shell.Phone
import app.zerohead.mobile.theme.Zh
import kotlinx.coroutines.CancellationException

@Composable
internal fun NewCompanyScreen(here: Here) {
    Screen(here.onBack) {
        item {
            Say("New company")
            CompanyStart(here.computer, "blank", here.onThisDisk) { here.back(); here.choose(it.id) }
        }
    }
}

@Composable
fun FirstCompanyScreen(phone: Phone, tools: () -> Unit, starting: () -> Unit, created: (Company, Any?) -> Unit) {
    val computer = phone.computer
    val paired = phone.stage.signIn.paired
    var leaving by remember { mutableStateOf(false) }
    var mode by rememberSaveable { mutableStateOf<String?>(null) }
    Frame("Welcome to zerohead", "Connected", phone.stage.signIn.email, if (paired || phone.account.member != null) null else ({ leaving = true })) {
        if (mode == null) FirstBot(computer, tools, starting, created, { mode = it })
        else if (mode == "move") {
            StartCard {
                Say(MOVE_BOT, "Create a company for the bots you want to move.")
                CompanyStart(computer, "blank", disk = false, beforeCreate = starting, movingBots = true) { created(it, MoveBotRoute) }
            }
            PlainButton("Start with a bot") { mode = null }
        } else {
            StartCard {
                Say("Create your first company", "Start blank, pick a starter template, or import a portable bundle.")
                CompanyStart(computer, mode ?: "blank", Zh.desk && phone.stage.computer.id == THIS_SYSTEM) { created(it, null) }
            }
            PlainButton("Start with a bot") { mode = null }
        }
        app.zerohead.mobile.screens.data.SetUpEntry(computer, first = true)
        if (phone.account.member != null) PlainButton("Account and devices") { phone.account.showing = true }
        else if (paired && !Zh.desk) PlainButton("Forget this computer") { leaving = true }
    }
    if (leaving) ForgetSheet(phone.account, paired) { leaving = false }
}

@Composable
private fun FirstBot(computer: Computer, openTools: () -> Unit, starting: () -> Unit, created: (Company, ChatRoute?) -> Unit, other: (String) -> Unit) {
    val tools = rememberLive(computer, "first-start/harnesses", { it.name.startsWith("harness.") }) { computer.install.tools() }
    val tool = firstTool(tools.value)
    val signedOut = tool?.check?.signIn == "not_signed_in"
    // The computer forgets what it found when it starts again, so a tool is looked at once.
    val unchecked = tool?.takeIf { it.check == null }?.harness
    LaunchedEffect(unchecked) {
        if (unchecked != null) runCatching { computer.agentTools.check(unchecked) }.onFailure { if (it is CancellationException) throw it }.onSuccess { tools.refresh() }
    }
    var bot by rememberSaveable { mutableStateOf("") }
    var what by rememberSaveable { mutableStateOf("") }
    var company by rememberSaveable { mutableStateOf("") }
    var tried by rememberSaveable { mutableStateOf<String?>(null) }
    var made by remember { mutableStateOf<Company?>(null) }
    val work = rememberWork()
    HoldRestart { bot.isNotBlank() || what.isNotBlank() }
    StartCard {
        Say("Start with one bot", "It gets its own chat, files and memory. You can add more bots later.")
        if (tool != null) ToolSignIn(computer, tool) { tools.refresh() }
        if (tools.value != null && tool == null) {
            Note("Connect a tool first. A bot answers with a tool on this computer, such as Claude Code or Codex. You need an account for the tool. What you write here is kept.")
            MainButton("Open Agent tools", onClick = openTools)
        }
        if (!tools.settled) Loading("Checking your tools…")
        if (tools.error != null) Failed("Your tools could not be checked.", onRetry = tools::refresh)
        Field("Bot’s name") { Input(bot, { bot = it }, "Bot’s name", enabled = !work.busy) }
        Field("What should it help with?") { Input(what, { what = it }, "What should it help with?", rows = 2, enabled = !work.busy) }
        Field("Company name", hint = if (made != null) "It is made already. Only the bot is missing." else null) {
            Input(company, { company = it }, "Company name", enabled = !work.busy && made == null)
        }
        if (tool != null) Note("It answers with ${tool.label}" + if (signedOut) ", once you are signed in to it." else ". It writes to you first.")
        Trouble(work.error)
        MainButton(if (work.busy) "Starting…" else "Start chatting", enabled = tool != null && !signedOut && !work.busy) {
            val harness = tool ?: return@MainButton
            work.run {
                val name = bot.trim()
                val role = what.trim()
                val companyName = company.trim()
                require(name.isNotEmpty()) { "Give the bot a name." }
                require(role.isNotEmpty()) { "Say what it should help with." }
                require(companyName.isNotEmpty()) { "Give the company a name." }
                starting()
                val list = computer.companies()
                val chosen = list.firstOrNull { it.id == made?.id } ?: list.firstOrNull { it.name == tried }
                    ?: run {
                        tried = companyName
                        computer.start.create(companyName)
                    }
                made = chosen
                val api = computer.company(chosen.id)
                val agent = api.agents.list().firstOrNull() ?: computer.start.createBot(chosen.id, name, role, harness.harness)
                val chat = api.chats.open(agent.id)
                created(chosen, ChatRoute(chat.taskId, agent.name))
            }
        }
    }
    val saved = made
    if (saved != null) PlainButton("Go on without a bot", enabled = !work.busy) { created(saved, null) }
    else Actions {
        PlainButton("Only a company", enabled = !work.busy && tried == null) { other("blank") }
        PlainButton(MOVE_BOT, enabled = !work.busy && tried == null) { other("move") }
        PlainButton("Use a template", enabled = !work.busy && tried == null) { other("template") }
        PlainButton("Import a company", enabled = !work.busy && tried == null) { other("import") }
    }
}

/** In a window it is a sheet of the look's own, as what stands over a page is. */
@Composable
private fun StartCard(content: @Composable ColumnScope.() -> Unit) =
    if (Zh.desk) Column(Modifier.fillMaxWidth().background(Zh.colors.raised, corner(20.dp)).padding(24.dp), Arrangement.spacedBy(14.dp), content = content) else Card(content = content)

private val importAdapters = mapOf(
    "claude_code" to "Claude Code", "codex" to "Codex", "cursor" to "Cursor",
    "opencode" to "OpenCode", "pi" to "Pi", "antigravity" to "Antigravity",
)

@Composable
private fun CompanyStart(
    computer: Computer,
    initial: String,
    /** This app sees the disk of the computer. */ disk: Boolean,
    beforeCreate: () -> Unit = {},
    movingBots: Boolean = false,
    created: (Company) -> Unit,
) {
    val files = LocalDesk.current?.files?.takeIf { it.asks && disk }
    val asking = rememberWork()
    val api = computer.start
    var tab by rememberSaveable { mutableStateOf(initial) }
    var name by rememberSaveable { mutableStateOf("") }
    var waitingForCompany by rememberSaveable { mutableStateOf<String?>(null) }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var archive by remember { mutableStateOf<CompanyBundle?>(null) }
    var mapping by remember { mutableStateOf(CompanyMapping()) }
    var introduce by rememberSaveable { mutableStateOf(false) }
    var pickError by remember { mutableStateOf<String?>(null) }
    val work = rememberWork()
    val templates = rememberLive(computer, "start/templates", { false }, ask = tab == "template") { api.templates() }
    val source = remember(tab, selected, archive) {
        when (tab) {
            "template" -> selected?.let(CompanyBundle::Template)
            "import" -> archive
            else -> null
        }
    }
    val took: (CompanyBundle) -> Unit = {
        archive = it
        name = ""
        mapping = CompanyMapping()
    }
    val pick = rememberBundlePicker { result ->
        if (!work.busy && tab == "import") {
            pickError = result.exceptionOrNull()?.message
            result.getOrNull()?.let(took)
        }
    }
    val preview = source?.let { value ->
        val id = remember(value, mapping) { newKey() }
        rememberLive(computer, "start/preview/$id", { false }) { api.preview(value, mapping) }
    }
    LaunchedEffect(preview?.value) {
        preview?.value?.preview?.name?.let { if (name.isBlank()) name = it }
    }
    if (!movingBots) Filters(listOf(Filter("blank", "Blank"), Filter("template", "Template"), Filter("import", "Import")), tab, { next ->
        if (!work.busy && tab != next) {
            tab = next
            selected = null
            archive = null
            mapping = CompanyMapping()
            name = ""
            pickError = null
        }
    })
    when (tab) {
        "blank" -> Field("Company name") { Input(name, { name = it }, "Company name", placeholder = "Acme Labs", enabled = !work.busy && waitingForCompany == null) }
        "template" -> {
            Label("Starter templates")
            Loaded(templates, "Loading starter templates…") { available ->
                if (available.isEmpty()) Note("No starter templates available on this computer.")
                available.forEach { template ->
                    Choice(
                        template.name,
                        "${template.description}\n${template.agents} agents · ${template.teams} teams · ${template.routines} routines · ${template.memoryPages} memory pages",
                        selected == template.id, enabled = !work.busy,
                    ) {
                        selected = template.id
                        name = template.name
                        mapping = CompanyMapping()
                    }
                }
            }
        }
        "import" -> {
            val name = when (val chosen = archive) { is CompanyBundle.Archive -> chosen.name; is CompanyBundle.File -> chosen.path; else -> null }
            Note(name ?: "Choose a .zerohead.tar.gz bundle")
            if (files == null) Note("Up to 1.4 MB.")
            OutlineButton("Choose file…", enabled = !work.busy && !asking.busy) {
                if (files == null) pick()
                else asking.run { files.file("Company bundle", listOf("gz", "tgz"))?.let { took(CompanyBundle.File(it)) } }
            }
            Trouble(pickError)
        }
    }
    if (preview != null) Loaded(preview, "Inspecting bundle…") { result ->
        Field("Company name") { Input(name, { name = it }, "Company name", placeholder = result.preview.name, enabled = !work.busy) }
        Note("All imported agents and routines start paused so you can review instructions, budgets, and project paths before any work runs.")
        val summary = result.preview
        Note("${summary.teams.size} teams · ${summary.agents.size} agents · ${summary.routines.size} routines · ${summary.budgets.size} budgets · ${summary.memoryPages} memory pages")
        if (result.agents.isNotEmpty()) Label("Agent harness mapping")
        result.connectedHarnesses.take(3).forEach { harness ->
            PlainButton("Use ${importAdapters[harness] ?: harness} for all", enabled = !work.busy) { mapping = CompanyMapping(harness) }
        }
        result.agents.forEach { agent ->
            val options = (result.connectedHarnesses + listOf(agent.recommended, agent.target)).distinct()
                .filter { it in importAdapters }.map { Option(it, importAdapters.getValue(it)) }
            val recommended = "Recommended: ${importAdapters[agent.recommended] ?: agent.recommended}"
            val remapped = if (agent.remapped) " · remapped to ${importAdapters[agent.target] ?: agent.target}" else ""
            val status = if (agent.connected) "" else " · not connected yet"
            Field("Harness for ${agent.name}", hint = recommended + remapped + status) {
                Select("Harness for ${agent.name}", options, agent.target, { mapping = mapping.copy(agents = mapping.agents + (agent.id to it)) }, enabled = !work.busy)
            }
        }
        result.warnings.forEach { Note(it) }
        Check("Queue an introduction run when each agent is resumed", introduce, { introduce = it }, enabled = !work.busy)
    }
    Trouble(work.error)
    val action = when (tab) {
        "template" -> "Create from template"
        "import" -> "Import company"
        else -> if (waitingForCompany == null) "Create company" else "Check for the company"
    }
    MainButton(action, enabled = !work.busy && (tab == "blank" || preview?.value != null && preview.error == null)) {
        work.run {
            val createdCompany = if (tab == "blank") {
                require(name.isNotBlank()) { "Enter a name for your company." }
                beforeCreate()
                val pending = waitingForCompany
                if (pending != null) {
                    computer.companies().singleOrNull { it.name == pending }
                        ?: error("The computer hasn’t confirmed the company. It won’t be made again from here.")
                } else try {
                    api.create(name.trim())
                } catch (lost: LostError) {
                    if (movingBots && lost.mayBeSaved) waitingForCompany = name.trim()
                    throw lost
                }
            } else api.import(requireNotNull(source), mapping, name, introduce)
            created(createdCompany)
        }
    }
}
