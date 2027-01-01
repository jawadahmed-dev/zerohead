package app.zerohead.mobile.screens.more

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.zerohead.mobile.icons.Icon
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.capitalize
import app.zerohead.mobile.lib.countWord
import app.zerohead.mobile.lib.money
import app.zerohead.mobile.lib.nameList
import app.zerohead.mobile.model.needsYou
import app.zerohead.mobile.model.toRead
import app.zerohead.mobile.parts.Chevron
import app.zerohead.mobile.parts.Dot
import app.zerohead.mobile.parts.Label
import app.zerohead.mobile.parts.ListCard
import app.zerohead.mobile.parts.Say
import app.zerohead.mobile.parts.Screen
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.Tone
import app.zerohead.mobile.parts.press
import app.zerohead.mobile.rpc.ConnectionState
import app.zerohead.mobile.screens.home.SetupSheet
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.shell.Section
import app.zerohead.mobile.theme.Zh

private val groups = listOf(
    null to listOf(Section.INBOX, Section.APPROVALS),
    "The work" to listOf(Section.RUNS, Section.ROUTINES, Section.PROJECTS, Section.VIEWS, Section.GRAPH, Section.ACTIVITY),
    "The company" to listOf(Section.SPENDING, Section.CONNECTORS, Section.SETTINGS),
)

/** What a place is, in one line, and whether it waits for the owner or is at work. */
private class Line(val words: String, val tone: Tone = Tone.NONE)

/** Everything that is not in the bar, each with one line that is true now. */
@Composable
internal fun MoreScreen(here: Here) {
    var setup by rememberSaveable { mutableStateOf(false) }
    val connection by here.computer.rpc.state.collectAsStateWithLifecycle()
    val steps = here.all.setup.orEmpty().filterNot { it.second }
    fun open(section: Section) {
        if (here.sections.now == section) here.nav.popBackStack(section.root, inclusive = false)
        else {
            // Back from there leads to what was open before this page.
            here.nav.popBackStack(MoreRoute, inclusive = true)
            here.sections.open(section)
        }
    }
    Screen(here.onBack) {
        // One item, so that a screen reader finds all of it.
        item {
            Say("More", modifier = Modifier.padding(bottom = 14.dp))
            for ((title, sections) in groups) {
                if (title != null) Label(title, top = 22.dp)
                ListCard {
                    for (section in sections) Place(section.icon, section.label, lineOf(here, section)) { open(section) }
                    if (title == null && steps.isNotEmpty()) Place(
                        Lucide.ListChecks, "${steps.size} setup ${if (steps.size == 1) "step" else "steps"} left", Line("Next: ${steps.first().first.label.replaceFirstChar(Char::lowercase)}"),
                    ) { setup = true }
                }
            }
            Label("The computer", top = 22.dp)
            ListCard {
                val on = connection is ConnectionState.Connected
                Place(Lucide.Monitor, here.phone.stage.computer.name, Line(if (on) "On. Your team works here." else "Not connected right now."), null)
            }
        }
    }
    if (setup) SetupSheet(here) { setup = false }
}

@Composable
private fun Place(icon: ImageVector, name: String, line: Line, onClick: (() -> Unit)?) = Row(
    Modifier.fillMaxWidth().then(if (onClick != null) Modifier.press(onClick = onClick) else Modifier.semantics(mergeDescendants = true) {})
        .heightIn(min = 62.dp).padding(horizontal = 16.dp, vertical = 9.dp),
    Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
) {
    Icon(icon, size = 20.dp, color = Zh.colors.textSecondary)
    Column(Modifier.weight(1f)) {
        Text(name, style = Zh.type.body.copy(lineHeight = 21.sp, fontWeight = FontWeight(600)))
        Row(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
            if (line.tone == Tone.ALIVE) Dot(line.tone)
            Text(line.words, style = Zh.type.small, color = if (line.tone == Tone.YOU) Zh.colors.light else Zh.colors.textMuted, maxLines = 2)
        }
    }
    if (onClick != null) Chevron()
}

/** From what the app has already, and else what the place is for. */
private fun lineOf(here: Here, section: Section): Line {
    val all = here.all
    return when (section) {
        Section.INBOX -> {
            val items = all.inbox.value?.items ?: return Line("Questions and news from your team")
            val waits = items.count { it.needsYou }
            val read = items.count { it.toRead }
            when {
                waits > 0 -> Line("$waits ${if (waits == 1) "waits" else "wait"} for you${if (read > 0) ", $read to read" else ""}", Tone.YOU)
                read > 0 -> Line("$read to read")
                else -> Line("Nothing new")
            }
        }
        Section.APPROVALS -> {
            val waits = all.approvals.value?.count { it.status == "pending" } ?: return Line("What your team asks before it does it")
            if (waits > 0) Line("$waits ${if (waits == 1) "waits" else "wait"} for your yes or no", Tone.YOU) else Line("Nothing to approve")
        }
        Section.RUNS -> {
            val going = all.runs.value?.count { it.status == "running" } ?: return Line("Each time somebody worked")
            if (going > 0) Line("${capitalize(countWord(going))} at work now", Tone.ALIVE) else Line("Nobody is at work now")
        }
        Section.ROUTINES -> Line("Work that repeats by itself")
        Section.PROJECTS -> Line(few(all.projects.value.orEmpty().map { it.name }) ?: "Folders your team works in")
        Section.VIEWS -> Line("Pages you put together yourself")
        Section.GRAPH -> Line("How people, work and pages connect")
        Section.ACTIVITY -> Line("Everything that was done, newest first")
        Section.SPENDING -> Line(all.month?.let { "${money(it.countedE7)} this month${if (it.hasUnpriced) ", and some without a price" else ""}" } ?: "What your team costs")
        Section.CONNECTORS -> Line(few(all.connectors.value.orEmpty().filter { it.enabled }.map { it.name }) ?: "The apps your bots can use")
        Section.SETTINGS -> Line("Look, rules, notifications and devices")
        else -> Line("")
    }
}

/** "Gmail, Linear and 3 more", or null for none. */
private fun few(names: List<String>): String? = when {
    names.isEmpty() -> null
    names.size <= 3 -> nameList(names)
    else -> "${names.take(2).joinToString(", ")} and ${names.size - 2} more"
}
