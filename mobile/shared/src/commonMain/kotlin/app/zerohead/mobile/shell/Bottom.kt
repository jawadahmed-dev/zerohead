package app.zerohead.mobile.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zerohead.mobile.icons.Icon
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.parts.ControlShape
import app.zerohead.mobile.parts.Hairline
import app.zerohead.mobile.parts.Menu
import app.zerohead.mobile.parts.MenuItem
import app.zerohead.mobile.parts.MenuLabel
import app.zerohead.mobile.parts.MenuLine
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.screens.home.SetupSheet
import app.zerohead.mobile.theme.Zh

/** The four sections and More (`.tabs`). Pressing the one that is open goes back to its first screen. */
@Composable
internal fun BottomBar(here: Here) {
    val sections = here.sections
    val needs = here.all.result?.needs?.size ?: 0
    val unread = here.all.inbox.value?.unreadCount ?: 0
    var more by remember { mutableStateOf(false) }
    var setup by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().background(Zh.colors.side).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))) {
        Hairline()
        BarScale {
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp).selectableGroup()) {
                for (section in Section.entries.filter { it.inBar }) {
                    val on = sections.now == section
                    val (count, words) = when (section) {
                        Section.HOME -> needs to "$needs ${if (needs == 1) "thing needs" else "things need"} you"
                        Section.INBOX -> unread to "$unread unread"
                        else -> 0 to ""
                    }
                    Tab(section.label, section.icon, on, count, words, needsYou = section == Section.HOME, Modifier.weight(1f)) {
                        if (on) here.nav.popBackStack(section.root, inclusive = false) else sections.open(section)
                    }
                }
                Box(Modifier.weight(1f)) {
                    Tab("More", Lucide.Ellipsis, sections.now.inMore, 0, "", false, Modifier.fillMaxWidth(), Role.DropdownList) { more = true }
                    if (more) Menu("More", { more = false }) { MoreItems(here, { setup = true }) { more = false } }
                }
            }
        }
    }
    if (setup) SetupSheet(here) { setup = false }
}

@Composable
private fun Tab(label: String, icon: ImageVector, on: Boolean, count: Int, words: String, needsYou: Boolean, modifier: Modifier, role: Role = Role.Tab, onClick: () -> Unit) {
    val colors = Zh.colors
    val ink = if (on) colors.text else colors.textMuted
    Box(
        modifier.selectable(on, role = role, onClick = onClick).semantics(mergeDescendants = true) { if (count > 0) contentDescription = "$label, $words" }.heightIn(min = 54.dp),
        Alignment.Center,
    ) {
        Column(Modifier.padding(vertical = 4.dp), Arrangement.spacedBy(3.dp), Alignment.CenterHorizontally) {
            Icon(icon, color = ink)
            Text(label, style = Zh.type.body.copy(fontSize = 13.5.sp, lineHeight = 18.sp, fontWeight = FontWeight(if (on) 600 else 400)), color = ink, maxLines = 1)
        }
        if (count > 0) {
            Text(
                if (count > 99) "99+" else "$count",
                Modifier.align(Alignment.TopCenter).offset(x = 17.dp, y = 1.dp).background(colors.raised, ControlShape).padding(horizontal = 3.dp),
                Zh.type.small.copy(fontSize = 11.sp, lineHeight = 16.sp, fontWeight = FontWeight(if (needsYou) 700 else 500)),
                if (needsYou) colors.light else colors.textMuted,
            )
        }
    }
}

/** What is not at the bottom, in the web's order, then the first steps and the computer. */
@Composable
private fun MoreItems(here: Here, onSetup: () -> Unit, onClose: () -> Unit) {
    for (section in Section.entries.filter { it.inMore }) {
        val on = here.sections.now == section
        MenuItem(section.label, {
            onClose()
            if (on) here.nav.popBackStack(section.root, inclusive = false) else here.sections.open(section)
        }, section.icon, current = on)
    }
    val left = here.all.setup?.count { !it.second } ?: 0
    if (left > 0) MenuItem("$left setup ${if (left == 1) "step" else "steps"} left", { onClose(); onSetup() }, Lucide.ListChecks)
    val stage = here.phone.stage
    // A phone that was paired with a code reaches only its one computer.
    if (!stage.signIn.paired) {
        val work = rememberWork()
        MenuLine()
        MenuLabel("Computer")
        MenuItem(stage.computer.name, onClose, Lucide.Monitor, current = true, check = true)
        MenuItem("Choose another computer", { work.run { here.phone.account.leaveComputer() } }, Lucide.Laptop, enabled = !work.busy)
    }
}
