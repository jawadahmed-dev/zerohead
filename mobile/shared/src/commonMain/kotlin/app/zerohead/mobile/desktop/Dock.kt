package app.zerohead.mobile.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.border
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import app.zerohead.mobile.character.AgentFace
import app.zerohead.mobile.data.chats
import app.zerohead.mobile.icons.Icon
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.AgentLine
import app.zerohead.mobile.model.Agent
import app.zerohead.mobile.model.BotRow
import app.zerohead.mobile.parts.ControlShape
import app.zerohead.mobile.parts.IconButton
import app.zerohead.mobile.parts.Menu
import app.zerohead.mobile.parts.MenuItem
import app.zerohead.mobile.parts.NeedsDisc
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.Trouble
import app.zerohead.mobile.parts.corner
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.screens.chats.ChatRoute
import app.zerohead.mobile.screens.search.CaptureRoute
import app.zerohead.mobile.screens.search.SearchRoute
import app.zerohead.mobile.screens.team.AgentRoute
import app.zerohead.mobile.shell.CompanyButton
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.shell.Section
import app.zerohead.mobile.theme.Turned
import app.zerohead.mobile.theme.Zh

/** The row at the top of the window, over the landscape. */
internal val TOP_ROW = 50.dp
private val DOCK = 80.dp
private val LOW_DOCK = 54.dp
private val PLACE = 68.dp
private val FACE = 88.dp

/** What the bar at the bottom takes of a window that is [height] high, with a little air over it. In a low one it has no words. */
internal fun dockRoom(height: Dp): Dp = (if (isLow(height)) LOW_DOCK else DOCK) + AIR * 2 + 4.dp

private fun isLow(height: Dp) = height < 600.dp

/** The company at the left, and at the right search, a note, Settings and everything else. */
@Composable
internal fun TopRow(here: Here, room: Dp) = Row(
    Modifier.fillMaxWidth().height(TOP_ROW).padding(start = 18.dp, end = 14.dp).semantics { isTraversalGroup = true }, Arrangement.spacedBy(2.dp), Alignment.CenterVertically,
) {
    val some = here.company.id.isNotEmpty()
    val ink = Zh.colors.text
    val now = here.sections.now
    Box(Modifier.weight(1f)) { CompanyButton(here, Modifier.widthIn(max = 320.dp)) }
    if (some && room >= 1000.dp) MoneyLeft(here)
    if (some) {
        IconButton(Lucide.Search, "Search workspace", color = ink, size = 19.dp, key = Shortcut.SEARCH) { here.go(SearchRoute) }
        IconButton(Lucide.NotebookPen, "Capture", color = ink, size = 19.dp, key = Shortcut.CAPTURE) { here.go(CaptureRoute) }
    }
    IconButton(
        Lucide.Settings, "Settings", Modifier.background(if (now == Section.SETTINGS) Zh.colors.current else Color.Transparent, ControlShape), color = ink, size = 19.dp,
    ) { here.place(Section.SETTINGS) }
    if (some) Box {
        var open by remember { mutableStateOf(false) }
        val inMore = !now.inBar && now != Section.SETTINGS
        IconButton(
            Lucide.Ellipsis, if (inMore) now.label else "More", Modifier.background(if (inMore) Zh.colors.current else Color.Transparent, ControlShape), color = ink, size = 20.dp,
        ) { open = true }
        if (open) Menu("More", { open = false }, minWidth = 250.dp) {
            for (section in Section.entries.filter { !it.inBar && it != Section.SETTINGS }) {
                MenuItem(section.label, { open = false; here.place(section) }, section.icon, current = now == section)
            }
            Foot(here)
        }
    }
}

/** Pressing the section that is open goes back to its first screen. */
internal fun Here.place(section: Section) {
    if (sections.now == section) nav.popBackStack(section.first, inclusive = false) else sections.open(section)
}

/** Opens somebody at the right: their chat, or the page of one that only runs. */
internal suspend fun Here.meet(agent: Agent, bot: BotRow?) =
    if (!canChat(agent)) startBeside(AgentRoute(agent.id)) else startBeside(ChatRoute(bot?.taskId ?: api.chats.open(agent.id).taskId, agent.name))

/**
 * The bar at the bottom of the window: the four places, then the teammates that matter now, and
 * everybody behind the last one. It is as wide as [room] lets it, and shows as many as fit.
 */
@Composable
internal fun Dock(here: Here, room: Dp, height: Dp, modifier: Modifier = Modifier) {
    val all = here.all
    val low = isLow(height)
    val bots = all.bots.value?.bots.orEmpty().associateBy { it.agentId }
    val needs = all.result?.needs?.size ?: 0
    val now = here.sections.now
    val work = rememberWork()
    val mouse = remember { MutableInteractionSource() }
    val near by mouse.collectIsHoveredAsState()
    var inside by remember { mutableStateOf(false) }
    var everybody by remember { mutableStateOf(false) }
    // Opening somebody is the end of looking for him.
    LaunchedEffect(here.sections.waiting, now) { if (here.sections.waiting != null || now == Section.TEAM) everybody = false }
    val narrow = room < 440.dp
    val place = if (narrow) 54.dp else PLACE
    val face = if (low) 54.dp else FACE
    val left = room - AIR * 2 - place * 5 - 40.dp
    val fit = if (all.agentList.isEmpty()) 0 else (left / face).toInt().coerceIn(0, MOST_FACES)
    val wanted = all.inOrder.sortedWith(
        compareByDescending<Agent> { bots[it.id]?.lead == true }.thenByDescending { (all.needsOf[it.id] ?: 0) > 0 }
            .thenByDescending { agent -> all.result?.running.orEmpty().any { it.agentId == agent.id } }.thenByDescending { bots[it.id]?.pinned == true }
            .thenByDescending { (bots[it.id]?.unread ?: 0) > 0 }.thenByDescending { bots[it.id]?.lastAt ?: 0 },
    ).take(fit).map { it.id }
    val shown = rememberFaces(here.company.id, wanted, still = near || inside).mapNotNull { id -> all.agentList.firstOrNull { it.id == id } }
    val shape = corner((if (low) LOW_DOCK else DOCK) / 2)
    Column(modifier) {
        Trouble(work.error, Modifier.background(Zh.colors.raised, ControlShape).padding(horizontal = 12.dp))
        Row(
            // What lies under the bar is not pressed through it.
            Modifier.floats(shape).pointerInput(Unit) { detectTapGestures {} }.hoverable(mouse).onFocusChanged { inside = it.hasFocus }
                .height(if (low) LOW_DOCK else DOCK).padding(horizontal = 9.dp).selectableGroup().semantics { isTraversalGroup = true },
            Arrangement.spacedBy(2.dp), Alignment.CenterVertically,
        ) {
            for (section in listOf(Section.TODAY, Section.TASKS, Section.TEAM, Section.LIBRARY)) {
                val sun = if (section == Section.TODAY) needs else 0
                Spot(section.label, if (sun > 0) "${section.label}, ${needsWords(sun)}" else section.label, now == section, place, low, { here.place(section) }) {
                    if (sun > 0) NeedsDisc(sun) else Icon(section.icon, size = 21.dp, color = Zh.colors.text)
                }
            }
            if (shown.isNotEmpty()) Spacer(Modifier.padding(horizontal = 7.dp).width(1.dp).height(36.dp).background(Zh.colors.line))
            for (agent in shown) androidx.compose.runtime.key(agent.id) {
                val bot = bots[agent.id]
                Face(agent, bot, all.lines[agent.id], all.needsOf[agent.id] ?: 0, here.showing(agent, bot), face, low) { work.run { here.meet(agent, bot) } }
            }
            if (all.agents.settled) Box {
                Spot("Everybody", "Everybody, ${all.agentList.size}", everybody, place + 6.dp, low, { everybody = true }, Role.Button) {
                    Box(Modifier.size(25.dp).border(1.5.dp, Zh.colors.fieldLine, CircleShape), Alignment.Center) {
                        Text("${all.agentList.size}", style = Zh.type.small.copy(fontSize = 12.sp, lineHeight = 14.sp, fontWeight = FontWeight(650)))
                    }
                }
                if (everybody) Popup(OverTheBar, { everybody = false }, PopupProperties(focusable = true)) {
                    Turned(false) {
                        Box(Modifier.padding(AIR).floats().width(360.dp).heightIn(max = (height - dockRoom(height) - AIR).coerceIn(200.dp, 720.dp)).padding(10.dp).semantics { paneTitle = "Everybody" }) {
                            TeamList(here)
                        }
                    }
                }
            }
        }
    }
}

private const val MOST_FACES = 9

/** Who stands in the bar. While the owner points at it or is in it with the keyboard ([still]), nobody moves. */
@Composable
private fun rememberFaces(company: String, wanted: List<String>, still: Boolean): List<String> {
    val kept = remember(company) { mutableStateOf(wanted) }
    // A narrower window has to take some away at once.
    if (!still || kept.value.size != wanted.size) {
        // Who stays keeps his place.
        val stay = kept.value.filter { it in wanted }
        val next = wanted.take(1) + (stay + wanted).distinct().filter { it != wanted.firstOrNull() }
        if (next != kept.value) kept.value = next
    }
    return kept.value
}

/** Over the bar, as near to its button as the window lets it. */
private object OverTheBar : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
        val x = anchorBounds.center.x - popupContentSize.width / 2
        return IntOffset(x.coerceIn(0, maxOf(0, windowSize.width - popupContentSize.width)), maxOf(0, anchorBounds.top - popupContentSize.height))
    }
}

@Composable
private fun Spot(label: String, words: String, on: Boolean, width: Dp, low: Boolean, onClick: () -> Unit, role: Role = Role.Tab, mark: @Composable () -> Unit) = Column(
    Modifier.width(width).height(if (low) 44.dp else 62.dp).clip(corner(28.dp)).background(if (on) Zh.colors.current else Color.Transparent).pointerHoverIcon(PointerIcon.Hand)
        .selectable(on, role = role, onClick = onClick).semantics(mergeDescendants = true) { contentDescription = words },
    Arrangement.spacedBy(3.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
) {
    Box(Modifier.height(25.dp), Alignment.Center) { mark() }
    if (!low) Text(label, style = Zh.type.small.copy(fontSize = 12.sp, lineHeight = 15.sp, fontWeight = FontWeight(if (on) 650 else 500)), color = if (on) Zh.colors.text else Zh.colors.textSecondary, maxLines = 1)
}

@Composable
private fun Face(agent: Agent, bot: BotRow?, line: AgentLine?, waits: Int, on: Boolean, width: Dp, low: Boolean, onClick: () -> Unit) {
    val words = teammateWords(agent, bot, line, waits)
    Box(
        Modifier.width(width).height(if (low) 46.dp else 70.dp).clip(corner(26.dp)).background(if (on) Zh.colors.current else Color.Transparent).pointerHoverIcon(PointerIcon.Hand)
            .selectable(on, role = Role.Tab, onClick = onClick).semantics(mergeDescendants = true) { contentDescription = words },
        Alignment.TopCenter,
    ) {
        Column(Modifier.padding(top = if (low) 8.dp else 5.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            AgentFace(agent.id, agent.name, ring = line?.ring, size = 30.dp)
            if (!low) Box(Modifier.padding(top = 4.dp).height(28.dp).padding(horizontal = 4.dp), Alignment.TopCenter) {
                Text(agent.name, style = Zh.type.small.copy(fontSize = 11.sp, lineHeight = 13.sp, textAlign = TextAlign.Center), color = if (on) Zh.colors.text else Zh.colors.textSecondary, maxLines = 2)
            }
        }
        if (waits > 0) NeedsDisc(waits, Modifier.align(Alignment.TopEnd).offset(x = (-10).dp, y = 2.dp))
        else if ((bot?.unread ?: 0) > 0) Box(Modifier.align(Alignment.TopEnd).offset(x = (-20).dp, y = 8.dp).size(8.dp).background(Zh.colors.text, CircleShape))
    }
}
