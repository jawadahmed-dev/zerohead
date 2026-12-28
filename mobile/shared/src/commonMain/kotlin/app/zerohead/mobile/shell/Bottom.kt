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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zerohead.mobile.icons.Icon
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.parts.ControlShape
import app.zerohead.mobile.parts.IconButton
import app.zerohead.mobile.parts.Menu
import app.zerohead.mobile.parts.MenuItem
import app.zerohead.mobile.parts.MenuLabel
import app.zerohead.mobile.parts.MenuLine
import app.zerohead.mobile.parts.NeedsDisc
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.screens.home.SetupSheet
import app.zerohead.mobile.theme.Zh

/** The four places (`.tabs`). Pressing the one that is open goes back to its first screen. */
@Composable
internal fun BottomBar(here: Here) {
    val sections = here.sections
    val needs = here.all.result?.needs?.size ?: 0
    val unread = here.all.unreadChats
    Column(Modifier.fillMaxWidth().background(Zh.colors.side).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))) {
        BarScale {
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp).selectableGroup()) {
                for (section in Section.entries.filter { it.inBar }) {
                    val on = sections.now == section
                    val words = when {
                        section == Section.TODAY && needs > 0 -> "$needs ${if (needs == 1) "thing needs" else "things need"} you"
                        section == Section.TEAM && unread > 0 -> "$unread with something new"
                        else -> null
                    }
                    Tab(section, on, words, if (section == Section.TODAY) needs else 0, Modifier.weight(1f)) {
                        if (on) here.nav.popBackStack(section.root, inclusive = false) else sections.open(section)
                    }
                }
            }
        }
    }
}

@Composable
private fun Tab(section: Section, on: Boolean, words: String?, sun: Int, modifier: Modifier, onClick: () -> Unit) {
    val ink = if (on) Zh.colors.text else Zh.colors.textSecondary
    Box(
        modifier.selectable(on, role = Role.Tab, onClick = onClick).semantics(mergeDescendants = true) { if (words != null) contentDescription = "${section.label}, $words" }.heightIn(min = 64.dp),
        Alignment.Center,
    ) {
        Column(Modifier.padding(vertical = 6.dp), Arrangement.spacedBy(4.dp), Alignment.CenterHorizontally) {
            Icon(section.icon, size = 22.dp, color = ink)
            Text(section.label, style = Zh.type.small.copy(lineHeight = 17.sp, fontWeight = FontWeight(if (on) 700 else 500)), color = ink, maxLines = 1)
        }
        if (sun > 0) NeedsDisc(sun, Modifier.align(Alignment.TopCenter).offset(x = 19.dp, y = 4.dp))
    }
}

/** Everything else, at the end of the row at the top. */
@Composable
internal fun MoreButton(here: Here) {
    var open by remember { mutableStateOf(false) }
    var setup by rememberSaveable { mutableStateOf(false) }
    val inMore = !here.sections.now.inBar
    Box {
        IconButton(Lucide.Ellipsis, "More", Modifier.background(if (inMore) Zh.colors.current else Color.Transparent, ControlShape), color = Zh.colors.textSecondary, size = 20.dp) { open = true }
        if (open) Menu("More", { open = false }) { MoreItems(here, { setup = true }) { open = false } }
    }
    if (setup) SetupSheet(here) { setup = false }
}

/** What is not at the bottom, in the web's order, then the first steps and the computer. */
@Composable
private fun MoreItems(here: Here, onSetup: () -> Unit, onClose: () -> Unit) {
    for (section in Section.entries.filterNot { it.inBar }) {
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
