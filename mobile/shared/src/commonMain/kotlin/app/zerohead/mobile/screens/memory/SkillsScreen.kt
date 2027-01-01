package app.zerohead.mobile.screens.memory

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.data.*
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.model.SkillSummary
import app.zerohead.mobile.parts.*
import app.zerohead.mobile.screens.library.InLibrary
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.theme.Zh

/** The fields of a form, further from each other in a window. */
@Composable
internal fun Form(fields: @Composable () -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(if (Zh.desk) 14.dp else 0.dp)) { fields() }

@Composable
internal fun NewSkillScreen(here: Here, personal: Boolean, agent: String?) = Screen(here.onBack, "Skills") {
    item {
        Form { SkillEditor(here, personal, agent, null, here::back) { here.replace(if (personal) SkillRoute(it) else CompanySkillRoute(it, agent)) } }
    }
}

@Composable
internal fun SkillsScreen(here: Here, companyOnly: Boolean, agent: String?, library: InLibrary? = null) {
    var scope by rememberSaveable { mutableStateOf(if (companyOnly) "company" else "all") }
    var query by rememberSaveable { mutableStateOf("") }
    var create by rememberSaveable { mutableStateOf(false) }
    var folders by rememberSaveable { mutableStateOf(false) }
    val personal = rememberLive(here.computer, "skills/personal", SkillChanges::list, ask = !companyOnly) { here.api.skills(true).list() }
    val company = rememberLive(here.computer, here.key("skills/$agent"), SkillChanges::list) { here.api.skills(agent = agent).list() }
    val commands = rememberLive(here.computer, here.key("skills/commands"), SkillChanges::commands, ask = scope == "commands") {
        here.api.skills().commands()
    }
    val refreshing = rememberWork()
    val desk = Zh.desk
    val owner = !companyOnly && scope in listOf("all", "personal", "commands")
    fun reload() {
        if (!companyOnly) personal.refresh()
        company.refresh()
        if (scope == "commands") commands.refresh()
    }
    if (create) {
        Screen(here.onBack) {
            item {
                SkillEditor(here, owner, agent, null, { create = false }) { path ->
                    create = false
                    reload()
                    here.go(if (owner) SkillRoute(path) else CompanySkillRoute(path, agent))
                }
            }
        }
        return
    }
    Screen(here.onBack, top = if (library == null) 20.dp else 4.dp) {
        item {
            library?.head?.invoke()
            if (library != null) Text("Save instructions you can reuse with a slash command.", Modifier.padding(top = 10.dp), color = Zh.colors.textSecondary)
            else Say(if (companyOnly) "Company skills" else "Skills", "Save instructions you can reuse with a slash command.")
            MemoryReadOnly(here, agent)
            if (here.canWriteMemory(agent) && scope != "commands") Actions(Modifier.padding(top = 12.dp)) {
                if (agent == null) OutlineButton("Import / Link folder", icon = Lucide.Folder) { folders = true }
                MainButton("New skill", icon = Lucide.Plus) { if (desk) here.go(NewSkillRoute(owner, agent)) else create = true }
            }
            if (!companyOnly) Filters(
                listOf(Filter("all", "All"), Filter("personal", "Personal"), Filter("company", "Company & Teams"), Filter("linked", "Linked"), Filter("commands", "Slash commands")),
                scope, { scope = it },
            )
            Actions {
                if (scope == "commands" && here.levels.hasRemoteSettings) OutlineButton("Refresh commands", enabled = !refreshing.busy) {
                    refreshing.run { here.api.skills().refreshCommands(); commands.refresh() }
                }
            }
            if (scope == "commands" && !here.levels.hasRemoteSettings) Note(ON_THE_COMPUTER)
            if (library == null || library.finding || query.isNotEmpty()) Input(query, { query = it }, modifier = Modifier.padding(top = 10.dp), label = if (scope == "commands") "Filter slash commands" else "Filter skills", placeholder = "Filter skills by name, trigger, or path…")
            Trouble(refreshing.error)
        }
        if (scope == "commands") live(commands, "Loading slash commands…") { list ->
            val found = list.filter { it.label.contains(query, true) || it.name.contains(query, true) || it.description.contains(query, true) }
            if (found.isEmpty()) item { Note("No slash commands found.") }
            items(found) { command ->
                ListRow("/${command.qualifiedName.ifBlank { command.name }.trimStart('/')}", command.description,
                    command.skillPath?.let { path -> { here.go(skillRoute(path, command.skillScope.orEmpty(), agent)) } }, noteLines = Int.MAX_VALUE)
            }
        } else {
            val stores = when (scope) {
                "personal" -> listOf(personal)
                "company" -> listOf(company)
                else -> listOf(personal, company).filter { !companyOnly || it == company }
            }
            stores.forEach { source ->
                if (!source.settled) item { Loading("Loading skills…") }
                source.error?.let { message -> item { Failed(message, onRetry = source::refresh) } }
            }
            val found = stores.flatMap { it.value.orEmpty() }.filter { skill ->
                val matchesScope = when (scope) {
                    "linked" -> skill.scope in setOf("external", "personal_external")
                    "personal" -> skill.scope == "personal"
                    "company" -> companyOnly || skill.scope != "external"
                    else -> true
                }
                matchesScope && skill.matches(query.trim())
            }.sortedBy { it.name.lowercase() }
            if (found.isEmpty() && stores.all { it.value != null }) item { Note("No skills found.") }
            items(found, key = { "${it.scope}/${it.path}" }) { skill ->
                val title = "/${skill.slash.ifBlank { skill.slug }.trimStart('/')}"
                val note = listOfNotNull(skill.whenToUse.ifBlank { skill.description }.ifBlank { null }, skill.sourceName,
                    if (skill.readOnly) "Read only" else null).joinToString("\n")
                ListRow(skill.name.ifBlank { title }, note, { here.go(skillRoute(skill.path, skill.scope, agent)) }, noteLines = Int.MAX_VALUE, trailing = { Chevron() },
                    under = { Row(Modifier.padding(top = 5.dp), Arrangement.spacedBy(6.dp)) {
                        Badge(title)
                        Badge(when (skill.scope) { "personal", "personal_external" -> "Personal"; "external" -> "Linked"; else -> "Company" })
                    } })
            }
        }
    }
    if (folders) SkillFolders(here, owner, { folders = false }, { reload() })
}

private fun SkillSummary.matches(query: String) = listOf(name, slash, slug, whenToUse, description, path, *triggers.toTypedArray())
    .any { it.contains(query.removePrefix("/"), ignoreCase = true) }

internal fun skillRoute(path: String, scope: String, agent: String? = null): Any =
    if (scope in listOf("personal", "personal_external")) SkillRoute(path) else CompanySkillRoute(path, agent)
