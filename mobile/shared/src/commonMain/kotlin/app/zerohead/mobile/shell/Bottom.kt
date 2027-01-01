package app.zerohead.mobile.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zerohead.mobile.character.AgentFace
import app.zerohead.mobile.icons.Icon
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.parts.ControlShape
import app.zerohead.mobile.parts.IconButton
import app.zerohead.mobile.parts.Menu
import app.zerohead.mobile.parts.MenuItem
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.corner
import app.zerohead.mobile.screens.home.SetupSheet
import app.zerohead.mobile.theme.Zh

private val BarHeight = 66.dp
private val UnderBar = 10.dp

/** How far up the bar reaches from the edge of the phone, with a little air over it. */
@Composable
internal fun barRoom(): Dp = WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom).asPaddingValues().calculateBottomPadding() + UnderBar + BarHeight + 10.dp

/**
 * The four places, and in the middle the way to talk to somebody. It floats over the screen. Pressing
 * the place that is open goes back to its first screen.
 */
@Composable
internal fun BottomBar(here: Here, modifier: Modifier = Modifier) {
    val sections = here.sections
    val needs = here.all.result?.needs?.size ?: 0
    val unread = here.all.unreadChats
    val colors = Zh.colors
    val shape = corner(BarHeight / 2)
    val over = if (Zh.look.printed) Modifier.border(1.dp, colors.fieldLine, shape) else Modifier
    Box(modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)).padding(start = 12.dp, end = 12.dp, bottom = UnderBar).widthIn(max = 460.dp)) {
        BarScale {
            Row(
                Modifier.fillMaxWidth().then(if (Zh.look.printed) Modifier else Modifier.shadow(10.dp, shape, clip = false)).background(colors.raised, shape).then(over)
                    .height(BarHeight).padding(horizontal = 7.dp).selectableGroup(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                @Composable
                fun place(section: Section) {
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
                place(Section.TODAY)
                place(Section.TASKS)
                Talk(here, Modifier.weight(1f))
                place(Section.TEAM)
                place(Section.LIBRARY)
            }
        }
    }
}

@Composable
private fun Tab(section: Section, on: Boolean, words: String?, sun: Int, modifier: Modifier, onClick: () -> Unit) {
    val ink = if (on) Zh.colors.text else Zh.colors.textSecondary
    val shape = corner(26.dp)
    Box(
        modifier.clip(shape).background(if (on) Zh.colors.current else Color.Transparent).selectable(on, role = Role.Tab, onClick = onClick)
            .semantics(mergeDescendants = true) { if (words != null) contentDescription = "${section.label}, $words" }.height(52.dp),
        Alignment.Center,
    ) {
        Column(Modifier.padding(vertical = 3.dp), Arrangement.spacedBy(2.dp), Alignment.CenterHorizontally) {
            // The sun of Today is the sun: with something for the owner it is up and holds the number.
            if (sun > 0) SunIcon(sun) else Icon(section.icon, size = 22.dp, color = ink)
            Text(section.label, style = Zh.type.small.copy(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight(if (on) 700 else 500)), color = ink, maxLines = 1)
        }
    }
}

/** As large as the icon it stands for, in every letter size. The words of the tab say the number. */
@Composable
private fun SunIcon(count: Int) = Box(
    Modifier.height(22.dp).widthIn(min = 22.dp).background(Zh.colors.needsDisc, CircleShape).padding(horizontal = if (count > 9) 6.dp else 0.dp).clearAndSetSemantics {}, Alignment.Center,
) {
    val size = with(LocalDensity.current) { 13.dp.toSp() }
    Text(if (count > 99) "99+" else "$count", style = Zh.type.small.copy(fontSize = size, lineHeight = size, fontWeight = FontWeight(700)), color = Zh.colors.needsDiscText, maxLines = 1)
}

/** The bot the owner talks to most easily: its chat with one press, somebody else's after a long one. */
@Composable
private fun Talk(here: Here, modifier: Modifier) {
    val bots = here.all.bots.value?.bots.orEmpty().filter { it.closed == null && it.taskId != null }
    val bot = bots.firstOrNull { it.agentId == here.sections.talk } ?: bots.firstOrNull { it.lead } ?: bots.firstOrNull()
    var picking by remember { mutableStateOf(false) }
    val open = { if (bot?.taskId != null) here.openChat(bot.taskId, bot.name) else here.sections.open(Section.TEAM) }
    Box(modifier, Alignment.Center) {
        Column(
            // It stands out over the bar.
            Modifier.offset(y = (-13).dp).requiredHeight(92.dp).clip(corner(26.dp)).combinedClickable(
                role = Role.Button, onLongClickLabel = "Choose who to talk to".takeIf { bots.size > 1 }, onLongClick = { picking = true }.takeIf { bots.size > 1 }, onClick = open,
            ).semantics(mergeDescendants = true) { contentDescription = if (bot == null) "Talk" else "Talk to ${bot.name}" },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(Modifier.size(62.dp).background(Zh.colors.raised, CircleShape), Alignment.Center) {
                if (bot != null) AgentFace(bot.agentId, bot.name, size = 40.dp) else Icon(Lucide.Users, size = 24.dp, color = Zh.colors.textSecondary)
            }
            Text("Talk", Modifier.padding(top = 2.dp), Zh.type.small.copy(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight(500)), Zh.colors.textSecondary, maxLines = 1)
        }
        if (picking) Menu("Talk to", { picking = false }) {
            for (one in bots) MenuItem(one.name, { picking = false; here.sections.talk = one.agentId; one.taskId?.let { here.openChat(it, one.name) } }, current = one == bot, check = true)
        }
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

/** What is not at the bottom, in the web's order, then the first steps. */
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
}
