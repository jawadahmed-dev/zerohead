package app.zerohead.mobile.desktop

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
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
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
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
import app.zerohead.mobile.theme.Ease
import app.zerohead.mobile.theme.Turned
import app.zerohead.mobile.theme.Zh

/** The row at the top of the window, over the landscape. */
internal val TOP_ROW = 50.dp
private val DOCK = 80.dp
private val LOW_DOCK = 54.dp
private val UNDER = 24.dp
private val LOW_AIR = 12.dp
private val PLACE = 68.dp
private val FACE = 88.dp

/** What the bar at the bottom takes of a window that is [height] high, with a little air over it. In a low one it has no words. */
internal fun dockRoom(height: Dp): Dp = (if (isLow(height)) LOW_DOCK + LOW_AIR else DOCK + UNDER) + 12.dp

private fun isLow(height: Dp) = height < 600.dp

/** The company at the left, and at the right search, a note, Settings and everything else. */
@Composable
internal fun TopRow(here: Here, room: Dp) = Row(
    Modifier.fillMaxWidth().height(TOP_ROW).padding(start = 18.dp, end = 14.dp).semantics { isTraversalGroup = true }, Arrangement.spacedBy(2.dp), Alignment.CenterVertically,
) {
    val some = here.company.id.isNotEmpty()
    val ink = Zh.colors.text
    val now = here.sections.now
    CompanyButton(here, Modifier.widthIn(max = 320.dp))
    if (some && room >= 1000.dp) MoneyLeft(here)
    Spacer(Modifier.weight(1f))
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
    if (sections.now != section) return sections.open(section)
    nav.popBackStack(section.first, inclusive = false)
    if (hasPane(section)) over?.talk = null
}

/** Opens somebody at the right: their chat, or the page of one that only runs. */
internal suspend fun Here.meet(agent: Agent, bot: BotRow?, way: Int = 1) =
    startBeside(if (!canChat(agent)) AgentRoute(agent.id) else ChatRoute(bot?.taskId ?: api.chats.open(agent.id).taskId, agent.name), way)

/**
 * Where the bar stands: in the middle of what is free beside what is open at the right. When that opens or
 * closes, the bar glides to its new middle.
 */
@Composable
internal fun BoxScope.DockPlace(here: Here, free: Dp, height: Dp) {
    val width by animateDpAsState(free, if (Zh.still) snap() else spring(dampingRatio = 0.85f, stiffness = 260f), label = "bar")
    Box(Modifier.align(Alignment.BottomStart).width(width).padding(bottom = if (isLow(height)) LOW_AIR else UNDER), Alignment.BottomCenter) { Dock(here, free, height) }
}

/**
 * The bar at the bottom of the window: the four places, then the teammates that matter now, and
 * everybody behind the last one. It is as wide as [room] lets it, and shows as many as fit.
 */
@Composable
private fun Dock(here: Here, room: Dp, height: Dp) {
    val all = here.all
    val low = isLow(height)
    val bots = all.bots.value?.bots.orEmpty().associateBy { it.agentId }
    val needs = all.result?.needs?.size ?: 0
    val now = here.sections.now
    val work = rememberWork()
    val mouse = remember { MutableInteractionSource() }
    val near by mouse.collectIsHoveredAsState()
    var inside by remember { mutableStateOf(false) }
    val over = here.over ?: return
    val everybody = over.everybody
    // Opening somebody is the end of looking for him.
    val next = here.sections.waiting
    LaunchedEffect(next, now) { if (next != null || now == Section.TEAM) over.everybody = false }
    val narrow = room < 440.dp
    val place = if (narrow) 54.dp else PLACE
    val face = if (low) 54.dp else FACE
    val left = room - AIR * 2 - place * 5 - 40.dp
    val fit = if (all.agentList.isEmpty()) 0 else (left / face).toInt().coerceIn(0, MOST_FACES)
    val wanted = all.inOrder.sortedWith(
        compareByDescending<Agent> { bots[it.id]?.lead == true }.thenByDescending { (all.needsOf[it.id] ?: 0) > 0 }
            .thenByDescending { agent -> all.result?.running.orEmpty().any { it.agentId == agent.id } }.thenByDescending { bots[it.id]?.pinned == true }
            .thenByDescending { (bots[it.id]?.unread ?: 0L) > 0L }.thenByDescending { bots[it.id]?.lastAt ?: 0L },
    ).take(fit).map { it.id }
    val shown = rememberFaces(here.company.id, wanted, still = near || inside).mapNotNull { id -> all.agentList.firstOrNull { it.id == id } }
    val shape = corner((if (low) LOW_DOCK else DOCK) / 2)
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Trouble(work.error, Modifier.background(Zh.colors.raised, ControlShape).padding(horizontal = 12.dp))
        val open = shown.firstOrNull { here.showing(it, bots[it.id]) }
        val places = remember { Glide() }
        val people = remember { Glide() }
        Row(
            // What lies under the bar is not pressed through it.
            Modifier.floats(shape).pointerInput(Unit) { detectTapGestures {} }.hoverable(mouse).onFocusChanged { inside = it.hasFocus }
                .height(if (low) LOW_DOCK else DOCK).padding(horizontal = 9.dp).glides(places, now.label.takeIf { now.inBar }, corner(28.dp), if (low) 44.dp else 62.dp).glides(people, open?.id, corner(26.dp), if (low) 46.dp else 70.dp).selectableGroup().semantics { isTraversalGroup = true },
            Arrangement.spacedBy(2.dp), Alignment.CenterVertically,
        ) {
            val before = remember { intArrayOf(-1) }
            SideEffect { before[0] = shown.indexOf(open) }
            for (section in listOf(Section.TODAY, Section.TASKS, Section.TEAM, Section.LIBRARY)) {
                val sun = if (section == Section.TODAY) needs else 0
                Spot(section.label, if (sun > 0) "${section.label}, ${needsWords(sun)}" else section.label, now == section, place, low, { here.place(section) }, glide = places) {
                    if (sun > 0) NeedsDisc(sun) else Icon(section.icon, size = 21.dp, color = Zh.colors.text)
                }
            }
            if (shown.isNotEmpty()) Spacer(Modifier.padding(horizontal = 7.dp).width(1.dp).height(36.dp).background(Zh.colors.line))
            shown.forEachIndexed { at, agent -> androidx.compose.runtime.key(agent.id) {
                val bot = bots[agent.id]
                Face(agent, bot, all.lines[agent.id], all.needsOf[agent.id] ?: 0, agent == open, face, low, people) { work.run { here.meet(agent, bot, if (at < before[0]) -1 else 1) } }
            } }
            if (all.agents.settled) Box {
                Spot("Everybody", "Everybody, ${all.agentList.size}", everybody, place + 6.dp, low, { over.everybody = true }, Role.Button, null) {
                    Box(Modifier.size(25.dp).border(1.5.dp, Zh.colors.fieldLine, CircleShape), Alignment.Center) {
                        Text("${all.agentList.size}", style = Zh.type.small.copy(fontSize = 12.sp, lineHeight = 14.sp, fontWeight = FontWeight(650)))
                    }
                }
                // As tall as the team is, roughly. What does not fit scrolls.
                val tall = 84.dp + 40.dp * all.agentList.size + 26.dp * all.teams.value.orEmpty().size + 28.dp * bots.values.sumOf { minOf(it.threads.size, 4) }
                // It is there until it has gone back into the bar.
                val seen = remember { MutableTransitionState(false) }
                seen.targetState = everybody
                if (seen.currentState || seen.targetState) Popup(OverTheBar, { over.everybody = false }, PopupProperties(focusable = true)) {
                    Turned(false) {
                        androidx.compose.animation.AnimatedVisibility(seen, enter = upIn, exit = downOut) { Box(Modifier.padding(AIR).floats().width(360.dp).heightIn(max = minOf(height - dockRoom(height) - AIR, 720.dp, tall).coerceAtLeast(200.dp)).padding(10.dp).semantics { paneTitle = "Everybody" }) {
                            TeamList(here)
                        } }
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

/** Where the one that is open stands in the bar, so that its fill can glide to the next one. */
private class Glide {
    val spots = mutableStateMapOf<String, Pair<Float, Float>>()
}

private fun Modifier.stands(glide: Glide?, who: String): Modifier = if (glide == null) this else onPlaced { glide.spots[who] = it.positionInParent().x to it.size.width.toFloat() }

/** Draws the fill under the one that is open. */
@Composable
private fun Modifier.glides(glide: Glide, who: String?, shape: Shape, high: Dp): Modifier {
    val color = Zh.colors.current
    val still = Zh.still
    val x = remember { Animatable(-1f) }
    val to = who?.let(glide.spots::get)
    LaunchedEffect(to, still) {
        if (to == null) x.snapTo(-1f)
        else if (still || x.value < 0) x.snapTo(to.first)
        else x.animateTo(to.first, tween(320, easing = Ease))
    }
    return drawBehind {
        val (left, width) = to ?: return@drawBehind
        val from = if (x.value < 0) left else x.value
        val size = Size(width, high.toPx())
        translate(from, (this.size.height - size.height) / 2) { drawOutline(shape.createOutline(size, layoutDirection, this), color) }
    }
}

@Composable
private fun Spot(label: String, words: String, on: Boolean, width: Dp, low: Boolean, onClick: () -> Unit, role: Role = Role.Tab, glide: Glide? = null, mark: @Composable () -> Unit) = Column(
    Modifier.width(width).height(if (low) 44.dp else 62.dp).stands(glide, label).clip(corner(28.dp)).background(if (on && glide == null) Zh.colors.current else Color.Transparent).pointerHoverIcon(PointerIcon.Hand)
        .selectable(on, role = role, onClick = onClick).semantics(mergeDescendants = true) { contentDescription = words },
    Arrangement.spacedBy(3.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
) {
    Box(Modifier.height(25.dp), Alignment.Center) { mark() }
    if (!low) Text(label, style = Zh.type.small.copy(fontSize = 12.sp, lineHeight = 15.sp, fontWeight = FontWeight(if (on) 650 else 500)), color = if (on) Zh.colors.text else Zh.colors.textSecondary, maxLines = 1)
}

@Composable
private fun Face(agent: Agent, bot: BotRow?, line: AgentLine?, waits: Int, on: Boolean, width: Dp, low: Boolean, glide: Glide, onClick: () -> Unit) {
    val words = teammateWords(agent, bot, line, waits)
    Box(
        Modifier.width(width).height(if (low) 46.dp else 70.dp).stands(glide, agent.id).clip(corner(26.dp)).pointerHoverIcon(PointerIcon.Hand)
            .selectable(on, role = Role.Tab, onClick = onClick).semantics(mergeDescendants = true) { contentDescription = words },
        Alignment.TopCenter,
    ) {
        Column(Modifier.padding(top = if (low) 8.dp else 5.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            AgentFace(agent.id, agent.name, ring = line?.ring, size = 30.dp)
            if (!low) Box(Modifier.padding(top = 4.dp).height(28.dp).padding(horizontal = 4.dp), Alignment.TopCenter) {
                // The words of the whole already begin with it.
                Text(agent.name, Modifier.clearAndSetSemantics {}, style = Zh.type.small.copy(fontSize = 11.sp, lineHeight = 13.sp, textAlign = TextAlign.Center), color = if (on) Zh.colors.text else Zh.colors.textSecondary, maxLines = 2)
            }
        }
        if (waits > 0) NeedsDisc(waits, Modifier.align(Alignment.TopEnd).offset(x = if (low) 0.dp else (-8).dp, y = if (low) (-2).dp else 0.dp))
        else if ((bot?.unread ?: 0) > 0) Box(Modifier.align(Alignment.TopEnd).offset(x = (-20).dp, y = 8.dp).size(8.dp).background(Zh.colors.text, CircleShape))
    }
}
