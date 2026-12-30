package app.zerohead.mobile.screens.tasks

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.data.SkillChanges
import app.zerohead.mobile.data.rememberLive
import app.zerohead.mobile.data.skills
import app.zerohead.mobile.desktop.Offer
import app.zerohead.mobile.lib.insertSlash
import app.zerohead.mobile.lib.slashToken
import app.zerohead.mobile.model.SkillSummary
import app.zerohead.mobile.model.SlashEntry
import app.zerohead.mobile.parts.ListRow
import app.zerohead.mobile.parts.Trouble
import app.zerohead.mobile.shell.Here

private val COMMAND = Regex("^/([^/\\s]*)(\\s[\\s\\S]*)?$")

/** Where he writes, and what he picked. */
@Stable
internal class SkillPick {
    var caret by mutableStateOf<Int?>(0)

    /** Stays with the skill he picked when another assignee has one of the same name. */
    var chosen by mutableStateOf<SlashEntry?>(null)

    /** The text after a pick, where the list has nothing to add. */
    var settled by mutableStateOf<String?>(null)
}

/** The skills that a slash in the box of Tasks offers (`SlashComposer` on `home_dock`). */
internal data class TaskSkills(
    val pick: SkillPick,
    val text: String,
    val offered: List<SlashEntry> = emptyList(),
    /** The assignee cannot use the skill that is written. */
    val unreachable: Boolean = false,
    /** Not to be sent as it is: the skill is out of reach, or it is not known yet. */
    val blocked: Boolean = false,
)

private val SkillSummary.scoped get() = teamId != null || appliesTo.agents.isNotEmpty() || appliesTo.teams.isNotEmpty()

@Composable
internal fun rememberTaskSkills(here: Here, text: String, agent: String?, on: Boolean, surface: String = "home_dock"): TaskSkills {
    val pick = remember(here.api) { SkillPick() }
    val ask = on && '/' in text
    val catalog = rememberLive(here.computer, here.key("task-skills/$surface/${agent.orEmpty()}"), { SkillChanges.list(it) || it.name.startsWith("agent.") }, ask) {
        here.api.skills().commands(agent, surface).filter { it.kind == "skill" }
    }
    val all = rememberLive(here.computer, here.key("skills/dock"), SkillChanges::list, ask) { here.api.skills().list() }
    if (!ask) return TaskSkills(pick, text)
    val entries = catalog.value.orEmpty()
    val command = COMMAND.find(text)
    val name = command?.groupValues?.get(1).orEmpty()
    val exact = entries.firstOrNull { it.command == name || it.qualifiedName == name }
    // Inside other words only while no skill leads already.
    val inline = pick.caret?.let { slashToken(text, it) }?.takeIf { it.inline && exact == null }
    val query = inline?.query ?: name.takeIf { command != null && command.groupValues[2].isEmpty() }
    val picked = pick.chosen?.takeIf { it.command == name }
    val unreachable = catalog.settled && if (picked != null) picked.skillPath != exact?.skillPath || picked.skillScope != exact?.skillScope
        else exact == null && name.isNotEmpty() && all.value.orEmpty().any { it.scoped && (it.slash == name || name.endsWith(":${it.slash}")) }
    val offered = if (query == null || unreachable || pick.settled == text) emptyList() else entries
        .filter { listOf(it.command, it.label, it.description).any { words -> words.contains(query, ignoreCase = true) } }
        .sortedWith(compareByDescending<SlashEntry> { it.command.equals(query, ignoreCase = true) }.thenByDescending { it.command.startsWith(query, ignoreCase = true) })
    return TaskSkills(pick, text, offered, unreachable, blocked = unreachable || name.isNotEmpty() && !catalog.settled)
}

/** [run] is for a skill that needs nothing more: it is given away at once. */
@Composable
internal fun TaskSkillMenu(skills: TaskSkills, enabled: Boolean, write: (String) -> Unit, run: (String) -> Unit) {
    if (skills.unreachable) Trouble(SKILL_OUT_OF_REACH, Modifier.padding(horizontal = 4.dp, vertical = 6.dp))
    if (!enabled || skills.offered.isEmpty()) return
    Column(Modifier.heightIn(max = 156.dp).verticalScroll(rememberScrollState())) {
        for (offer in skills.offers({ words, _ -> write(words) }, run)) ListRow(offer.title, offer.note, offer.take, noteLines = 2, line = false)
    }
}

internal const val SKILL_OUT_OF_REACH = "This assignee cannot reach the selected skill. Choose another assignee or skill."

/** The same for a box that offers them itself. [write] also gets where to go on writing. */
internal fun TaskSkills.offers(write: (String, Int) -> Unit, run: (String) -> Unit): List<Offer> = if (unreachable) emptyList() else offered.map { entry ->
    Offer("/${entry.command}", entry.description.ifBlank { entry.label }) {
        val token = pick.caret?.let { slashToken(text, it) }?.takeIf { it.inline }
        if (token == null && entry.runsWithoutArgs) run("/${entry.command}")
        else {
            val (next, caret) = if (token == null) "/${entry.command} ".let { it to it.length } else insertSlash(text, token, entry.command)
            pick.chosen = entry
            pick.settled = next
            write(next, caret)
        }
    }
}
