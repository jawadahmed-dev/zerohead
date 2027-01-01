package app.zerohead.mobile.screens.work

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import app.zerohead.mobile.desktop.AIR
import app.zerohead.mobile.desktop.Bar
import app.zerohead.mobile.desktop.DeskRow
import app.zerohead.mobile.desktop.FloatShape
import app.zerohead.mobile.desktop.LocalDesk
import app.zerohead.mobile.desktop.OnKey
import app.zerohead.mobile.desktop.Shortcut
import app.zerohead.mobile.desktop.floats
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.CompanyConstellation
import app.zerohead.mobile.lib.CompanyEdge
import app.zerohead.mobile.lib.CompanyNode
import app.zerohead.mobile.lib.GraphPoint
import app.zerohead.mobile.lib.LINK_WORDS
import app.zerohead.mobile.lib.placeConstellation
import app.zerohead.mobile.parts.CardShape
import app.zerohead.mobile.parts.IconButton
import app.zerohead.mobile.parts.Label
import app.zerohead.mobile.parts.ListRow
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.Tone
import app.zerohead.mobile.parts.wider
import app.zerohead.mobile.theme.Turned
import app.zerohead.mobile.theme.Zh
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sqrt

private val PANEL = 320.dp

/** The graph in a window: the map as high as there is room, and at its side what was picked or the filters. */
@Composable
internal fun DeskGraph(head: @Composable (wide: Boolean) -> Unit, foot: @Composable RowScope.() -> Unit, map: @Composable () -> Unit, panel: (@Composable () -> Unit)?) =
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 820.dp
        Column(Modifier.fillMaxSize()) {
            Column(Modifier.padding(horizontal = if (wide) 28.dp else 20.dp).padding(top = 26.dp, bottom = 10.dp)) { head(wide) }
            Row(Modifier.weight(1f).fillMaxWidth()) {
                // Where both do not fit the panel stands over the map.
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    map()
                    if (panel != null && !wide) Floating(Modifier.align(Alignment.CenterEnd), panel)
                }
                if (panel != null && wide) Floating(Modifier, panel)
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = if (wide) 28.dp else 20.dp, vertical = 8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) { foot() }
        }
    }

/** As what is opened beside a list. */
@Composable
private fun Floating(modifier: Modifier, panel: @Composable () -> Unit) = Box(modifier.width(PANEL).fillMaxHeight().padding(start = 6.dp, end = AIR, bottom = 4.dp).floats().clip(FloatShape)) { Turned(true, panel) }

@Composable
internal fun GraphPanel(title: String, over: String?, close: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val scroll = rememberScrollState()
    OnKey(Shortcut.CLOSE) { true.also { close() } }
    LaunchedEffect(title) { scroll.scrollTo(0) }
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(start = 18.dp, end = 14.dp, top = 12.dp, bottom = 24.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f).padding(top = 6.dp)) {
                    if (over != null) Note(over)
                    Text(title, Modifier.semantics { heading() }, Zh.type.label)
                }
                IconButton(Lucide.X, "Close", key = Shortcut.CLOSE, onClick = close)
            }
            content()
        }
        Bar(scroll)
    }
}

private val KINDS = mapOf("company" to "Company", "team" to "Team", "agent" to "Agent", "project" to "Project", "task" to "Task")
private val FOLDERS = mapOf(
    "decisions" to "Decision", "knowledge" to "Knowledge", "skills" to "Skill", "notes" to "Note", "people" to "Person", "teams" to "Team memory", "handoffs" to "Handoff",
)

internal fun CompanyNode.kindWords(): String = KINDS[kind] ?: FOLDERS[folder] ?: "Memory"

/** What a picked node is linked to, under what each link is called, with how many there are. */
@Composable
internal fun NodeLinks(graph: CompanyConstellation, node: CompanyNode, linksOff: Set<String>, words: (CompanyNode) -> String, pick: (String) -> Unit) {
    val groups = remember(graph, node.key, linksOff) { graph.neighbours(node.key, linksOff).distinct().groupBy({ it.second }, { it.first }) }
    if (groups.isEmpty()) return Note("Not linked to anything here.", Modifier.padding(top = 14.dp))
    for ((name, others) in groups) {
        var all by remember(node.key, name) { mutableStateOf(false) }
        Label("$name  ${others.size}", top = 18.dp)
        if (name == LINK_WORDS.getValue("attached").from || name == LINK_WORDS.getValue("attached").to) Note("Attached means the agent can work in it. It does not mean ownership.")
        for (other in if (all) others else others.take(LISTED)) DeskRow(AnnotatedString(other.label), { pick(other.key) }, Modifier.wider(10.dp), note = words(other), line = false)
        if (!all && others.size > LISTED) PlainButton("Show all ${others.size}") { all = true }
    }
}

private const val LISTED = 6

private const val LEAST = .3f
private const val MOST = 6f
private const val STEP = 1.25f

/** Where the map is. A node's place times [scale] plus [shift] is where it is drawn, from the middle. */
private class Place(val scale: Float, val shift: Offset) {
    fun of(point: GraphPoint, middle: Offset) = middle + shift + Offset(point.x, point.y) * scale
    fun back(at: Offset, middle: Offset) = ((at - middle - shift) / scale).let { GraphPoint(it.x, it.y) }

    fun zoomed(times: Float, around: Offset, middle: Offset, usual: Float): Place {
        val next = (scale * times).coerceIn(usual * LEAST, usual * MOST)
        val from = around - middle
        return Place(next, from - (from - shift) * (next / scale))
    }
}

/**
 * The map. The wheel zooms where the mouse is, and with Shift it moves sideways. Dragging a node
 * moves it, and dragging anything else moves the map. Under the mouse a node shows what it is linked
 * to. With the keyboard the arrow keys go from node to node.
 */
@Composable
internal fun DeskCanvas(
    name: String, nodes: List<CompanyNode>, edges: List<CompanyEdge>, selected: String?, reset: Int, degree: (String) -> Int,
    tone: (CompanyNode) -> Tone, words: (CompanyNode) -> String, pick: (String?) -> Unit, resetAll: () -> Unit,
) {
    val keys = checkNotNull(LocalDesk.current).keys
    val density = LocalDensity.current
    val placed = remember(nodes, edges) { placeConstellation(nodes, edges) }
    val dragged = remember(reset) { mutableStateMapOf<String, GraphPoint>() }
    fun at(key: String): GraphPoint? = dragged[key] ?: placed[key]
    var size by remember { mutableStateOf(Size.Zero) }
    val middle = Offset(size.width / 2, size.height / 2)
    val wide = maxOf(1f, placed.values.maxOfOrNull { maxOf(abs(it.x), abs(it.y)) } ?: 1f)
    val usual = (minOf(size.width, size.height) * .42f / wide).coerceIn(.2f * density.density, 2.4f * density.density)
    // Until the owner moves it, the whole of it stays in sight while lists arrive.
    var moved by remember(reset) { mutableStateOf<Place?>(null) }
    val place = moved ?: Place(usual, Offset.Zero)
    var hovered by remember { mutableStateOf<String?>(null) }
    var active by remember { mutableStateOf<String?>(null) }
    var focused by remember { mutableStateOf(false) }
    var held by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val byKey = remember(nodes) { nodes.associateBy { it.key } }
    val now = active?.takeIf(byKey::containsKey) ?: selected?.takeIf(byKey::containsKey) ?: nodes.firstOrNull()?.key
    val spot = hovered?.takeIf(byKey::containsKey) ?: selected?.takeIf(byKey::containsKey) ?: now.takeIf { focused }
    val near = remember(edges, spot) { if (spot == null) emptySet() else edges.mapNotNullTo(mutableSetOf()) { if (it.from == spot) it.to else if (it.to == spot) it.from else null } }
    fun radius(node: CompanyNode): Float = with(density) {
        val base = when (node.kind) { "company" -> 13f; "team" -> 10f; "agent" -> 10f; "project" -> 7f; else -> 4.5f }
        (base + minOf(6f, sqrt(degree(node.key).toFloat()))).dp.toPx() * (place.scale / usual).coerceIn(.7f, 1.5f)
    }
    fun under(point: Offset): String? = nodes.mapNotNull { node -> at(node.key)?.let { node to (place.of(it, middle) - point).getDistance() - radius(node) } }
        .filter { it.second < with(density) { 7.dp.toPx() } }.minByOrNull { it.second }?.first?.key
    /** Brings a node that is outside of the map, or at its very edge, back into it. */
    fun show(key: String) {
        val drawn = place.of(at(key) ?: return, middle)
        val edge = with(density) { 60.dp.toPx() }
        if (size.width <= 2 * edge || size.height <= 2 * edge) return
        val to = Offset(drawn.x.coerceIn(edge, size.width - edge), drawn.y.coerceIn(edge, size.height - edge))
        if (to != drawn) moved = Place(place.scale, place.shift + to - drawn)
    }
    val reveal by rememberUpdatedState { key: String -> show(key) }
    LaunchedEffect(selected) { if (selected != null) { active = selected; reveal(selected) } }
    fun zoom(times: Float, around: Offset = middle) { moved = place.zoomed(times, around, middle, usual) }
    fun next(way: Offset) {
        val from = at(now ?: return) ?: return
        val best = nodes.filter { it.key != now }.mapNotNull { node ->
            val to = at(node.key) ?: return@mapNotNull null
            val by = Offset(to.x - from.x, to.y - from.y)
            val ahead = by.x * way.x + by.y * way.y
            val aside = abs(by.x * way.y) + abs(by.y * way.x)
            // What is more beside than ahead is another direction.
            if (ahead <= 0f || aside > ahead * 1.6f) null else node.key to ahead + aside * 1.5f
        }.minByOrNull { it.second }?.first ?: return
        active = best
        show(best)
    }
    val use by rememberUpdatedState { tap: Offset ->
        val hit = under(tap)
        if (hit != null) active = hit
        pick(hit)
    }
    val find by rememberUpdatedState { at: Offset -> under(at) }
    val turn by rememberUpdatedState { times: Float, around: Offset -> zoom(times, around) }
    val shove by rememberUpdatedState { by: Offset -> moved = Place(place.scale, place.shift + by) }
    val put by rememberUpdatedState { key: String, to: Offset -> dragged[key] = place.back(to, middle) }
    val whereIs by rememberUpdatedState { key: String -> at(key)?.let { place.of(it, middle) } }
    val colors = Zh.colors
    val type = Zh.type.small
    val measurer = rememberTextMeasurer(cacheSize = (nodes.size * 2).coerceIn(16, 1200))
    Box(Modifier.fillMaxSize()) {
        Canvas(
            Modifier.fillMaxSize().clipToBounds().background(colors.page).onSizeChanged { size = it.toSize() }
                .pointerHoverIcon(if (hovered != null && !held) PointerIcon.Hand else PointerIcon.Default)
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        var from = Offset.Zero
                        var last = Offset.Zero
                        var node: String? = null
                        var gap = Offset.Zero
                        var down = false
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.first()
                            val point = change.position
                            when (event.type) {
                                PointerEventType.Press -> if (event.buttons.isPrimaryPressed) {
                                    val _ = focus.requestFocus()
                                    from = point
                                    last = point
                                    node = find(point)
                                    gap = node?.let(whereIs)?.let { it - point } ?: Offset.Zero
                                    down = true
                                    held = false
                                }
                                PointerEventType.Move -> if (down && event.buttons.isPrimaryPressed) {
                                    if (held || (point - from).getDistance() > viewConfiguration.touchSlop / 3) {
                                        held = true
                                        val what = node
                                        if (what != null) put(what, point + gap) else shove(point - last)
                                    }
                                    last = point
                                } else hovered = find(point)
                                PointerEventType.Release -> if (down) {
                                    down = false
                                    if (!held) use(point)
                                    held = false
                                }
                                PointerEventType.Exit -> if (!down) hovered = null
                                PointerEventType.Scroll -> {
                                    val by = change.scrollDelta
                                    if (event.keyboardModifiers.isShiftPressed) shove(Offset(-(by.x + by.y) * 40.dp.toPx(), 0f))
                                    else {
                                        if (by.x != 0f) shove(Offset(-by.x * 40.dp.toPx(), 0f))
                                        if (by.y != 0f) turn(exp(-by.y.coerceIn(-4f, 4f) * .14f), point)
                                    }
                                    change.consume()
                                }
                                // Two fingers on a trackpad, where the system says so. Elsewhere it sends the wheel.
                                PointerEventType.ScaleChange -> {
                                    if (change.scaleFactor > 0f) turn(change.scaleFactor, point)
                                    change.consume()
                                }
                                else -> Unit
                            }
                        }
                    }
                }
                .onKeyEvent { event ->
                    val pan = 60 * density.density
                    when {
                        keys.pressed(Shortcut.UP, event) -> next(Offset(0f, -1f))
                        keys.pressed(Shortcut.DOWN, event) -> next(Offset(0f, 1f))
                        keys.pressed(Shortcut.LEFT, event) -> next(Offset(-1f, 0f))
                        keys.pressed(Shortcut.RIGHT, event) -> next(Offset(1f, 0f))
                        keys.pressed(Shortcut.MAP_UP, event) -> shove(Offset(0f, pan))
                        keys.pressed(Shortcut.MAP_DOWN, event) -> shove(Offset(0f, -pan))
                        keys.pressed(Shortcut.MAP_LEFT, event) -> shove(Offset(pan, 0f))
                        keys.pressed(Shortcut.MAP_RIGHT, event) -> shove(Offset(-pan, 0f))
                        keys.pressed(Shortcut.SEND, event) -> pick(now)
                        keys.pressed(Shortcut.ZOOM_IN, event) -> zoom(STEP)
                        keys.pressed(Shortcut.ZOOM_OUT, event) -> zoom(1 / STEP)
                        keys.pressed(Shortcut.FIT, event) -> moved = null
                        selected != null && keys.pressed(Shortcut.CLOSE, event) -> pick(null)
                        else -> return@onKeyEvent false
                    }
                    true
                }
                .focusRequester(focus).onFocusChanged { focused = it.isFocused }.focusable()
                .semantics {
                    contentDescription = "Graph of $name, ${nodes.size} things. The arrow keys go from one to the next, and Enter shows what it is linked to."
                    liveRegion = LiveRegionMode.Polite
                    if (focused) byKey[now]?.let { stateDescription = "${it.kindWords()} ${it.label}. ${words(it)}" }
                },
        ) {
            val thin = 1.dp.toPx()
            for (edge in edges) {
                val from = at(edge.from)?.let { place.of(it, middle) } ?: continue
                val to = at(edge.to)?.let { place.of(it, middle) } ?: continue
                val hot = spot != null && (edge.from == spot || edge.to == spot)
                drawLine(if (hot) colors.textSecondary else colors.line.copy(alpha = colors.line.alpha * if (spot == null) 1f else .55f), from, to, if (hot) thin * 1.6f else thin)
                if (hot) {
                    // Which way it goes.
                    val by = to - from
                    val long = by.getDistance()
                    if (long < 1f) continue
                    val along = by / long
                    val tip = to - along * (byKey[edge.to]?.let { radius(it) } ?: 0f)
                    val side = Offset(-along.y, along.x)
                    val back = 6.dp.toPx()
                    drawLine(colors.textSecondary, tip, tip - along * back + side * back / 2f, thin * 1.6f)
                    drawLine(colors.textSecondary, tip, tip - along * back - side * back / 2f, thin * 1.6f)
                }
            }
            val order = if (spot == null) nodes else nodes.sortedBy { if (it.key == spot) 2 else if (it.key in near) 1 else 0 }
            for (node in order) {
                val point = at(node.key)?.let { place.of(it, middle) } ?: continue
                val r = radius(node)
                if (point.x < -r - 200.dp.toPx() || point.x > size.width + r || point.y < -r - 20.dp.toPx() || point.y > size.height + r + 20.dp.toPx()) continue
                val lit = spot == null || node.key == spot || node.key in near
                val alpha = if (lit) 1f else .3f
                val how = tone(node)
                val people = node.kind == "agent" || node.kind == "company"
                val ink = when (how) { Tone.YOU -> colors.light; Tone.ALIVE -> colors.water; else -> if (node.kind == "memory") colors.textMuted else colors.textSecondary }
                drawCircle(colors.page, r, point)
                if (people || node.kind == "team") {
                    drawCircle(colors.raised.copy(alpha = alpha), r, point)
                    drawCircle(ink.copy(alpha = alpha), r, point, style = Stroke(if (how == Tone.NONE) 1.5.dp.toPx() else 2.5.dp.toPx()))
                    if (node.kind == "team") drawCircle(ink.copy(alpha = alpha * .7f), r * .55f, point, style = Stroke(1.2.dp.toPx()))
                    else {
                        val sign = measurer.measure(AnnotatedString(node.title.trim().take(1).uppercase()), type.copy(fontWeight = FontWeight(650)))
                        if (r * 2 > sign.size.height * .8f) drawText(sign, colors.text.copy(alpha = alpha), point - Offset(sign.size.width / 2f, sign.size.height / 2f))
                    }
                } else if (node.kind == "project") {
                    drawRect(ink.copy(alpha = alpha), point - Offset(r * .8f, r * .8f), Size(r * 1.6f, r * 1.6f))
                } else drawCircle(ink.copy(alpha = alpha), r * .85f, point)
                if (node.key == selected || (focused && node.key == now)) drawCircle(colors.text, r + 4.dp.toPx(), point, style = Stroke(2.dp.toPx()))
                val named = spot != null && (node.key == spot || node.key in near)
                if (named || nodes.size <= 45 || place.scale > usual * 1.4f || people || node.kind == "team") {
                    val label = measurer.measure(
                        AnnotatedString(node.label), if (node.key == spot || people) type.copy(fontWeight = FontWeight(600)) else type,
                        overflow = TextOverflow.Ellipsis, maxLines = 2, constraints = Constraints(maxWidth = 150.dp.roundToPx()),
                    )
                    drawText(label, colors.text.copy(alpha = alpha), point + Offset(r + 6.dp.toPx(), -label.size.height / 2f))
                }
            }
        }
        // What is under the mouse, in words, where it hides nothing.
        byKey[hovered]?.takeIf { !held }?.let { node ->
            Row(
                Modifier.align(Alignment.TopStart).padding(12.dp).background(colors.raised, CardShape).border(1.dp, colors.line, CardShape).padding(horizontal = 12.dp, vertical = 7.dp),
                Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
            ) {
                Text("${node.kindWords()}  ${node.label}", style = Zh.type.small.copy(fontWeight = FontWeight(600)))
                Note(words(node))
            }
        }
        Row(
            Modifier.align(Alignment.BottomEnd).padding(12.dp).background(colors.raised, CardShape).border(1.dp, colors.line, CardShape).padding(horizontal = 4.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(Lucide.Minus, "Zoom out", enabled = place.scale > usual * LEAST * 1.01f, key = Shortcut.ZOOM_OUT) { zoom(1 / STEP) }
            Note("${(place.scale / usual * 100).roundToInt()}%")
            IconButton(Lucide.Plus, "Zoom in", enabled = place.scale < usual * MOST * .99f, key = Shortcut.ZOOM_IN) { zoom(STEP) }
            IconButton(Lucide.Maximize, "Fit everything", key = Shortcut.FIT) { moved = null }
            IconButton(Lucide.RotateCcw, "Reset the graph", onClick = resetAll)
        }
    }
}
