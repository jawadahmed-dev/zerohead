package app.zerohead.mobile.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.zerohead.mobile.account.shown
import app.zerohead.mobile.account.systemName
import app.zerohead.mobile.connect.MessageChannel
import app.zerohead.mobile.data.AskedCompanies
import app.zerohead.mobile.data.KnownCompanies
import app.zerohead.mobile.data.askCompanies
import app.zerohead.mobile.desktop.LocalPlaces
import app.zerohead.mobile.desktop.USE_ELSEWHERE
import app.zerohead.mobile.icons.Icon
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.model.Company
import app.zerohead.mobile.parts.Finger
import app.zerohead.mobile.parts.Menu
import app.zerohead.mobile.parts.MenuLabel
import app.zerohead.mobile.parts.MenuLine
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.corner
import app.zerohead.mobile.parts.press
import app.zerohead.mobile.screens.start.NewCompanyRoute
import app.zerohead.mobile.theme.Zh

/** A computer in the switcher. [open] connects to one that is not on the screen, to ask for its companies. */
private class Reach(val id: String, val name: String, val note: String? = null, val open: (suspend () -> MessageChannel)? = null)

/** The computers above the companies. There is none where the app reaches only the one it shows. */
private class Computers(
    val all: List<Reach>,
    val now: String,
    /** The last line, about all of them. */
    val more: Pair<String, () -> Unit>?,
    /** Shows a computer, at one of its companies when that was pressed. */
    val show: (computer: String, company: String?) -> Unit,
)

@Composable
private fun computersOf(here: Here): Computers? {
    val places = LocalPlaces.current
    val account = here.phone.account
    val stage = here.phone.stage
    if (places != null) {
        val now = places.now ?: return null
        if (places.all.size < 2 && places.manage == null) return null
        return Computers(
            places.all.map { Reach(it.id, it.name, it.note, it.open) }, now.id,
            places.manage?.let { (if (places.localOnly) USE_ELSEWHERE else "Account and devices") to it },
        ) { computer, company -> places.all.firstOrNull { it.id == computer }?.let { places.show(it, company) } }
    }
    // A phone that was paired with a code reaches only its one computer.
    if (stage.signIn.paired) return null
    val mine = Reach(stage.computer.id, stage.computer.name)
    // From before there were lists: the service says which computers there are, on a screen of its own.
    val member = account.member ?: return Computers(listOf(mine), mine.id, "Choose another computer" to account::chooseAnother) { _, _ -> }
    val state by member.state.collectAsStateWithLifecycle()
    val all = state.list.hosts.map { host -> Reach(host.record.computerId, shown(host.record.name), systemName(host.record.platform)) { account.channel(host.record.computerId) } }
    return Computers(if (all.any { it.id == mine.id }) all else listOf(mine) + all, mine.id, "Account and devices" to { account.showing = true }, account::switchTo)
}

/** The company, and under it the computer it is on. It opens the list of both. */
@Composable
internal fun CompanyButton(here: Here, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    var renaming by rememberSaveable { mutableStateOf(false) }
    val colors = Zh.colors
    val desk = Zh.desk
    val computers = computersOf(here)
    val now = computers?.all?.firstOrNull { it.id == computers.now }
    // The computer's own settings, without a company: the name is the computer's already.
    val some = here.company.id.isNotEmpty()
    Box(modifier, Alignment.CenterStart) {
        Row(
            Modifier.press(enabled = some || computers != null) { open = true }.semantics(mergeDescendants = true) {
                contentDescription = when {
                    now == null -> "Switch company, now ${here.company.name}"
                    some -> "Switch company or computer, now ${here.company.name} on ${now.name}"
                    else -> "Switch computer, now ${now.name}"
                }
            }.heightIn(min = Finger).padding(horizontal = if (desk) 8.dp else 6.dp, vertical = 2.dp),
            Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
        ) {
            if (!desk) Box(Modifier.size(28.dp).background(colors.action, corner(8.dp)), Alignment.Center) {
                Text(companyInitials(here.company.name), Modifier.semantics { hideFromAccessibility() }, Zh.type.small.copy(fontSize = 11.sp, lineHeight = 13.sp, fontWeight = FontWeight(700)), colors.actionText)
            }
            Column(Modifier.weight(1f, fill = false)) {
                // In a window a long name has a second line, beside the buttons.
                Text(here.company.name, Modifier.semantics { hideFromAccessibility() }, Zh.type.cardTitle.copy(lineHeight = 19.sp), maxLines = if (desk) 2 else 1)
                if (some && now != null) Row(Modifier, Arrangement.spacedBy(5.dp), Alignment.CenterVertically) {
                    Icon(Lucide.Monitor, size = 12.dp, color = colors.textMuted)
                    Text(now.name, Modifier.weight(1f, fill = false).semantics { hideFromAccessibility() }, Zh.type.small.copy(fontSize = 12.sp, lineHeight = 16.sp), colors.textSecondary, maxLines = 1)
                }
            }
            if (some || computers != null) Icon(Lucide.ChevronsUpDown, size = 14.dp, color = colors.textMuted)
        }
        if (open) Menu("Companies and computers", { open = false }, end = false, minWidth = if (desk) 224.dp else 256.dp, pad = 4.dp) {
            val close = { open = false }
            if (computers == null) {
                MenuLabel("Companies")
                for (company in here.companies) CompanyLine(here, company, close)
            } else ComputerGroups(here, computers, close)
            if (some || computers?.more != null) MenuLine()
            if (some) {
                Line("Rename company", Lucide.Pencil) { close(); renaming = true }
                Line("New company", Lucide.Plus) { close(); here.go(NewCompanyRoute) }
            }
            computers?.more?.let { (words, go) -> Line(words, Lucide.Settings2) { close(); go() } }
        }
    }
    if (renaming) RenameCompany(here) { renaming = false }
}

@Composable
private fun CompanyLine(here: Here, company: Company, close: () -> Unit, under: Boolean = false) {
    val on = company.id == here.company.id
    Line(company.name, on = on, start = if (under) UNDER else 8.dp) { close(); if (!on) here.choose(company.id) }
}

/** Each computer with its companies under it. The others are asked now, and what they said last stands there until they answer. */
@Composable
private fun ComputerGroups(here: Here, computers: Computers, close: () -> Unit) {
    val known = remember { KnownCompanies(here.phone.platform.settings) }
    val before = remember { known.all() }
    LaunchedEffect(Unit) { known.only(computers.all.mapTo(mutableSetOf()) { it.id }) }
    for (reach in computers.all) key(reach.id) {
        if (reach.id == computers.now) {
            ComputerHead(reach.name, reach.note)
            for (company in here.companies) CompanyLine(here, company, close, under = true)
        } else OtherComputer(reach, before[reach.id], { known.keep(reach.id, it) }) { company ->
            close()
            computers.show(reach.id, company)
        }
    }
}

/** A computer that is not on the screen. [before]: what it said the last time. */
@Composable
private fun OtherComputer(reach: Reach, before: List<Company>?, keep: (List<Company>) -> Unit, show: (company: String?) -> Unit) {
    var asked by remember { mutableStateOf<AskedCompanies?>(null) }
    LaunchedEffect(Unit) {
        asked = reach.open?.let { open -> askCompanies(open).also { answer -> answer.companies?.let(keep) } }
    }
    val away = asked?.why
    val companies = asked?.companies ?: before
    ComputerHead(reach.name, away ?: reach.note)
    for (company in companies.orEmpty()) Line(company.name, start = UNDER, said = "${company.name} on ${reach.name}", quiet = away != null) { show(company.id) }
    // Without a company there still has to be a way to it.
    if (companies.isNullOrEmpty()) {
        if (asked == null && companies == null) Text("Loading…", Modifier.padding(start = UNDER, top = 3.dp, bottom = 3.dp), lineStyle(), Zh.colors.textMuted)
        else Line("Open ${reach.name}", start = UNDER, quiet = away != null) { show(null) }
    }
}

/** Where the name of a computer begins, after its icon. */
private val UNDER = 29.dp

@Composable
private fun ComputerHead(name: String, note: String?) = Row(
    Modifier.fillMaxWidth().semantics(mergeDescendants = true) { heading() }.padding(start = 8.dp, end = 8.dp, top = 5.dp, bottom = 1.dp), Arrangement.spacedBy(7.dp), Alignment.CenterVertically,
) {
    val style = Zh.type.small.copy(fontSize = if (Zh.desk) 12.sp else 13.sp, lineHeight = 17.sp)
    Icon(Lucide.Monitor, size = 14.dp, color = Zh.colors.textMuted)
    Text(name, Modifier.weight(1f), style.copy(fontWeight = FontWeight(500)), Zh.colors.textMuted)
    if (note != null) Text(note, style = style, color = Zh.colors.textMuted)
}

@Composable
private fun lineStyle() = Zh.type.body.copy(fontSize = if (Zh.desk) 13.5.sp else 15.sp, lineHeight = 18.sp)

/** One line of this menu, which is closer than the others (DESIGN.md, Navigation). [said] is its name where the words alone are not enough. */
@Composable
private fun Line(text: String, icon: ImageVector? = null, on: Boolean = false, start: Dp = 8.dp, said: String? = null, quiet: Boolean = false, onClick: () -> Unit) {
    val colors = Zh.colors
    Row(
        Modifier.fillMaxWidth().press(onClick = onClick).semantics {
            if (on) selected = true
            if (said != null) contentDescription = said
        }.heightIn(min = if (Zh.desk) 26.dp else 40.dp).padding(start = start, end = 8.dp, top = 3.dp, bottom = 3.dp),
        Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
    ) {
        if (icon != null) Icon(icon, size = 16.dp, color = colors.textMuted)
        Text(text, Modifier.weight(1f), lineStyle().copy(fontWeight = FontWeight(if (on) 600 else 400)), if (on) colors.text else if (quiet) colors.textMuted.copy(alpha = 0.8f) else colors.textSecondary)
        if (on) Icon(Lucide.Check, size = 15.dp, color = colors.text)
    }
}
