package app.zerohead.mobile.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.data.agents
import app.zerohead.mobile.lib.TeamSection
import app.zerohead.mobile.lib.agentAboveTeam
import app.zerohead.mobile.lib.canJoin
import app.zerohead.mobile.lib.placeBeside
import app.zerohead.mobile.lib.stepped
import app.zerohead.mobile.model.Agent
import app.zerohead.mobile.model.Team
import app.zerohead.mobile.parts.ConfirmSheet
import app.zerohead.mobile.parts.Work
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.theme.Zh
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.math.roundToInt

/** Where a teammate would land: beside another one, or as the last one of [team] on its name. */
private class Landing(val beside: Agent?, val after: Boolean, val team: Team?)

/**
 * The owner puts the team in another order in the list of everybody by
 * dragging a row, or with Alt+↑ and Alt+↓. On another team it asks first, because the teammate then
 * reports to somebody else.
 */
@Stable
internal class TeamDrag(here: Here, private val work: Work) {
    /** Each section has its own. This stays, because the rows say where they are only when they are laid out. */
    var here by mutableStateOf(here)
    var sections by mutableStateOf<List<TeamSection>>(emptyList())

    /** They stand first because they need the owner, and not in their team. Nobody is put beside them there. */
    var apart by mutableStateOf<Set<String>>(emptySet())
    private val teams get() = here.all.teams.value.orEmpty()
    private val order get() = sections.flatMap { part -> part.agents.map { it.id } }

    var moving by mutableStateOf<Agent?>(null)
        private set
    private var held by mutableStateOf(Offset.Zero)
    private var mouse by mutableStateOf(Offset.Zero)

    /** The rows, the names of the teams and the list. Each is asked where it is now: a list that changes moves them without a word. */
    private val rows = mutableMapOf<String, LayoutCoordinates>()
    private val names = mutableMapOf<String, LayoutCoordinates>()
    var place: LayoutCoordinates? = null
    private val list get() = place.bounds()
    private var scrolled by mutableIntStateOf(0)

    private fun LayoutCoordinates?.bounds(): Rect = this?.takeIf { it.isAttached }?.boundsInRoot() ?: Rect.Zero

    var asking by mutableStateOf<Asking?>(null)
    var said by mutableStateOf("")
        private set

    class Asking(val agent: Agent, val team: Team?, val order: List<String>)

    private val landing: Landing? by derivedStateOf {
        scrolled
        val agent = moving?.takeIf { mouse in list } ?: return@derivedStateOf null
        for (part in sections) {
            val name = part.team?.let { names[it.id] }
            if (name != null && mouse in name.bounds()) return@derivedStateOf Landing(null, true, part.team).takeIf { canJoin(agent, part.team, teams) }
            for (other in part.agents.filter { it.id !in apart }) {
                val place = rows[other.id].bounds().takeIf { mouse in it } ?: continue
                val near = part.agents.any { it.id == agent.id } || canJoin(agent, part.team, teams)
                return@derivedStateOf if (other.id == agent.id || !near) null else Landing(other, mouse.y > place.center.y, part.team)
            }
        }
        null
    }

    fun take(at: Offset) {
        val from = list.topLeft + at
        val (id, row) = rows.entries.firstOrNull { from in it.value.bounds() } ?: return
        if (work.busy) return
        held = from - row.bounds().topLeft
        mouse = from
        moving = here.all.agentList.firstOrNull { it.id == id }
    }

    fun move(at: Offset) {
        mouse = list.topLeft + at
    }

    fun letGo() {
        moving = null
    }

    fun drop() {
        val agent = moving
        val to = landing
        moving = null
        if (agent == null || to == null) return
        val last = to.beside ?: sections.firstOrNull { it.team?.id == to.team?.id }?.agents?.lastOrNull()
        val next = if (last == null) order else placeBeside(order, agent.id, last.id, to.after)
        if (canJoin(agent, to.team, teams)) asking = Asking(agent, to.team, next)
        else if (next != order) work.run { save(next, agent) }
    }

    /** One place up or down in its own team. False at the end of it. */
    fun step(agent: Agent, by: Int): Boolean {
        val next = stepped(here.all.agentList, teams, agent, by) ?: return false
        if (!work.busy) work.run { save(next, agent) }
        return true
    }

    private suspend fun save(next: List<String>, agent: Agent, words: String? = null) {
        here.api.agents.arrange(next)
        here.all.arranged(next)
        val mates = sections.firstOrNull { part -> part.agents.any { it.id == agent.id } }?.agents.orEmpty().map { it.id }
        val now = next.filter { it in mates }
        said = words ?: "${agent.name} is now ${now.indexOf(agent.id) + 1} of ${now.size}."
    }

    suspend fun join(asked: Asking) {
        here.api.agents.update(asked.agent.id, JsonObject(mapOf("team_id" to (asked.team?.let { JsonPrimitive(it.id) } ?: JsonNull))))
        here.all.agents.refresh()
        asking = null
        save(asked.order, asked.agent, "${asked.agent.name} is ${asked.team?.let { "in ${it.name}" } ?: "in no team"} now.")
    }

    /** The line a row is dropped at. */
    @Composable
    fun row(agent: Agent, keys: Keys?): Modifier {
        DisposableEffect(agent.id) { onDispose { rows -= agent.id } }
        val ink = Zh.colors.text
        val to = landing?.takeIf { it.beside?.id == agent.id }
        return Modifier.onGloballyPositioned { rows[agent.id] = it }.alpha(if (moving?.id == agent.id) 0.35f else 1f)
            .onPreviewKeyEvent {
                when {
                    keys == null -> false
                    keys.pressed(Shortcut.MOVE_UP, it) -> step(agent, -1)
                    keys.pressed(Shortcut.MOVE_DOWN, it) -> step(agent, 1)
                    else -> false
                }
            }
            .drawWithContent {
                drawContent()
                val thick = 2.dp.toPx()
                if (to != null) drawRect(ink, Offset(0f, if (to.after) size.height - thick else 0f), Size(size.width, thick))
            }
    }

    @Composable
    fun name(team: Team): Modifier {
        DisposableEffect(team.id) { onDispose { names -= team.id } }
        val on = landing?.let { it.beside == null && it.team?.id == team.id } == true
        return Modifier.fillMaxWidth().onGloballyPositioned { names[team.id] = it }.background(if (on) Zh.colors.current else Color.Transparent)
    }

    /** The row in the owner's hand, over the list. */
    @Composable
    fun InHand(scope: BoxScope, row: @Composable (Agent) -> Unit) = with(scope) {
        val agent = moving ?: return@with
        val at = mouse - held - list.topLeft
        Box(Modifier.matchParentSize()) {
            Box(Modifier.fillMaxWidth().offset { IntOffset(0, at.y.roundToInt()) }.alpha(0.92f).background(Zh.colors.raised).clearAndSetSemantics {}) { row(agent) }
        }
    }

    /** A long team moves on under the hand at either end of the list. */
    @Composable
    fun AtTheEnds(state: LazyListState) {
        val near = with(LocalDensity.current) { 32.dp.toPx() }
        val way by remember(state, near) {
            derivedStateOf {
                when {
                    moving == null -> 0
                    mouse.y < list.top + near && state.canScrollBackward -> -1
                    mouse.y > list.bottom - near && state.canScrollForward -> 1
                    else -> 0
                }
            }
        }
        if (way != 0) LaunchedEffect(way) { while (true) withFrameNanos {}.also {
            state.scrollBy(way * 6f)
            scrolled++
        } }
    }

    @Composable
    fun Question() {
        if (said.isNotEmpty()) Box(Modifier.semantics { liveRegion = LiveRegionMode.Polite; contentDescription = said })
        val asked = asking ?: return
        fun nameOf(id: String?) = here.all.agentList.firstOrNull { it.id == id }?.name ?: "you"
        ConfirmSheet(
            asked.team?.let { "Move ${asked.agent.name} to ${it.name}?" } ?: "Take ${asked.agent.name} out of the team?",
            asked.team?.let { "${asked.agent.name} will report to ${nameOf(agentAboveTeam(it.id, teams))}." } ?: "${asked.agent.name} still reports to ${nameOf(asked.agent.reportsTo)}.",
            if (asked.team != null) "Move" else "Take out", { asking = null },
        ) { join(asked) }
    }
}

/** Null on a computer that keeps no order, and for one agent alone. */
@Composable
internal fun rememberTeamDrag(here: Here, sections: List<TeamSection>, work: Work): TeamDrag? {
    if (!here.levels.hasAgentOrder || here.all.agentList.size < 2) return null
    return remember(here.computer, here.company.id) { TeamDrag(here, work) }.also {
        it.here = here
        it.sections = sections
    }
}

/** On the whole list and not on each row: a row that scrolls away would let go of the one in hand. */
@Composable
internal fun Modifier.takesTeammates(drag: TeamDrag?): Modifier {
    val now by rememberUpdatedState(drag)
    if (drag == null) return this
    // The one that was pressed: a quick hand is over the next row by the time that the drag begins.
    var pressed by remember { mutableStateOf(Offset.Zero) }
    return onGloballyPositioned { now?.place = it }.pointerInput(drag) {
        awaitEachGesture { pressed = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial).position }
    }.pointerInput(drag) {
        detectDragGestures({ drag.take(pressed) }, { drag.drop() }, { drag.letGo() }) { change, _ ->
            if (drag.moving != null) change.consume()
            // Where it is and not how far it came: the first step is told twice.
            drag.move(change.position)
        }
    }
}
