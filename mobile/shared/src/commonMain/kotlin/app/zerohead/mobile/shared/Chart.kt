package app.zerohead.mobile.shared

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import app.zerohead.mobile.desktop.Keys
import app.zerohead.mobile.desktop.LocalDesk
import app.zerohead.mobile.desktop.Shortcut
import app.zerohead.mobile.lib.ChartData
import app.zerohead.mobile.lib.chartData
import app.zerohead.mobile.lib.text
import app.zerohead.mobile.parts.Label
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.theme.Colors
import app.zerohead.mobile.theme.Zh
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.serialization.json.JsonObject

@Composable
internal fun Chart(payload: JsonObject) {
    val data = remember(payload) { chartData(payload) }
    val title = payload.text("title") ?: "Chart"
    Label(title, top = 0.dp)
    if (data == null) {
        Note("This chart couldn’t be read.")
        return
    }
    var table by remember(data) { mutableStateOf(false) }
    var point by remember(data) { mutableIntStateOf(0) }
    val unit = when (data.unit) {
        "number" -> null
        "percent" -> "%"
        else -> data.unit
    }
    val measure = listOfNotNull(payload.text("y_axis"), unit,
        if (!table && !data.ring && data.exponent !in -2..4) "× 10^${data.exponent}" else null)
    if (measure.isNotEmpty()) Note(measure.joinToString(" · "))
    val x = payload.text("x_axis")
    if (table) {
        ChartTable(data, x)
    } else {
        if (data.empty) Note(if (data.ring) "No positive values to draw." else "No values to draw.")
        else Plot(data, title, point) { point = it }
        if (x != null) Note(x, Modifier.fillMaxWidth(), align = TextAlign.Center)
        Text(if (data.ring) "${data.series.single().name} · ${data.labels[point]}: ${data.series.single().words[point]}" else data.labels[point])
        val count = if (data.ring) data.labels.size else data.series.size
        repeat(count) { i ->
            val series = if (data.ring) data.series.single() else data.series[i]
            val name = if (data.ring) data.labels[i] else series.name
            val value = series.words[if (data.ring) i else point]
            val colors = Zh.colors
            Row(Modifier.widthIn(max = 440.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Canvas(Modifier.size(16.dp)) { mark(i, center, 5.dp.toPx(), colors) }
                Text(name, Modifier.weight(1f), style = Zh.type.small)
                Text(value, Modifier.weight(1f), style = Zh.type.small, align = TextAlign.End)
            }
        }
    }
    payload.text("footnote")?.let { Note(it) }
    PlainButton(if (table) "Show chart" else "Show as a table") { table = !table }
}

@Composable
private fun ChartTable(data: ChartData, axis: String?) {
    // A single scroll for all columns. Each accessible row includes the column names too.
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = data.series.size + 1
        val width = maxWidth.coerceAtLeast((84 * LocalDensity.current.fontScale * columns).dp)
        Column(Modifier.horizontalScroll(rememberScrollState()).width(width), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth()) {
                Text(axis ?: "Label", Modifier.weight(1f))
                data.series.forEach { Text(it.name, Modifier.weight(1f).padding(start = 8.dp), align = TextAlign.End) }
            }
            Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                data.labels.forEachIndexed { i, label ->
                    Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) { contentDescription = data.row(i) }) {
                        Text(label, Modifier.weight(1f), style = Zh.type.small)
                        for (line in data.series) Text(line.words[i], Modifier.weight(1f).padding(start = 8.dp), style = Zh.type.small, align = TextAlign.End)
                    }
                }
            }
        }
    }
}

/** Shared by drawing and hit testing. Each label owns a band, including a lone point. */
private class PlotBox(size: Size, val data: ChartData, inset: Float, val top: Float) {
    val left = min(inset, size.width / 2)
    val bottom = size.height - top * 1.8f
    val pitch = (size.width - left) / data.labels.size
    fun x(i: Int) = left + (i + .5f) * pitch
    fun y(n: Double) = bottom - data.axis.fraction(n) * (bottom - top)
    fun nearest(position: Offset): Int {
        if (!data.ring) return ((position.x - left) / pitch).toInt().coerceIn(data.labels.indices)
        val angle = atan2(position.y - center.y, position.x - center.x) / (2 * PI)
        return data.ends.indexOfFirst { it > (angle + 1.25) % 1 }.coerceAtLeast(0)
    }

    val center = Offset(size.width / 2, size.height / 2)
    val radius = size.minDimension * .38f
    fun start(i: Int) = if (i == 0) 0f else data.ends[i - 1]
    fun sweep(i: Int) = (data.ends[i] - start(i)) * 360
}

@Composable
private fun Plot(data: ChartData, title: String, point: Int, select: (Int) -> Unit) {
    val colors = Zh.colors
    val style = Zh.type.small
    val text = rememberTextMeasurer()
    val ticks = remember(data, text, style) {
        (0..data.axis.intervals).map { text.measure(data.tick(it), style, maxLines = 1) }
    }
    val density = LocalDensity.current
    val inset = ticks.maxOf { it.size.width } + 8 * density.density
    val margin = ticks.maxOf { it.size.height }.toFloat()
    val focus = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    val keys = LocalDesk.current?.keys ?: remember { Keys(false) }
    val last = data.labels.lastIndex
    val height = if (data.ring) 188.dp else with(density) { (margin * 12).toDp().coerceAtLeast(200.dp) }
    val scroll = rememberScrollState()
    val perBand = if (data.shape == "bar") data.series.size else 1
    val minWidth = if (data.bars) with(density) { inset.toDp() + (14 * perBand * data.labels.size).dp } else 0.dp
    // Only dense groups need more than the card's width. Keep arrow-key selections in view.
    LaunchedEffect(point, scroll.viewportSize, scroll.maxValue) {
        if (scroll.viewportSize > 0 && scroll.maxValue in 1 until Int.MAX_VALUE) {
            val pitch = (scroll.viewportSize + scroll.maxValue - inset) / data.labels.size
            val right = (inset + (point + 1) * pitch).roundToInt()
            val left = (inset + point * pitch).roundToInt()
            if (left < scroll.value) scroll.scrollTo(left)
            else if (right > scroll.value + scroll.viewportSize) scroll.scrollTo(right - scroll.viewportSize)
        }
    }
    Box(
        Modifier.fillMaxWidth().height(height)
            .then(if (data.bars) Modifier.horizontalScroll(scroll).widthIn(min = minWidth) else Modifier)
            .pointerInput(data, inset, margin) {
                detectTapGestures { pos ->
                    val _ = focus.requestFocus()
                    select(PlotBox(size.toSize(), data, inset, margin).nearest(pos))
                }
            }
            .pointerInput(data, inset, margin) {
                awaitPointerEventScope {
                    var previous: Offset? = null
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.first()
                        // A layout change can deliver the same mouse position after a key press.
                        if (event.type == PointerEventType.Exit) previous = null
                        if (change.type == PointerType.Mouse && change.position != previous &&
                            (event.type == PointerEventType.Move || event.type == PointerEventType.Enter)) {
                            previous = change.position
                            select(PlotBox(size.toSize(), data, inset, margin).nearest(change.position))
                        }
                    }
                }
            }
            .onKeyEvent { event ->
                when {
                    keys.pressed(Shortcut.LEFT, event) || keys.pressed(Shortcut.UP, event) -> select((point - 1).coerceAtLeast(0))
                    keys.pressed(Shortcut.RIGHT, event) || keys.pressed(Shortcut.DOWN, event) -> select((point + 1).coerceAtMost(last))
                    else -> return@onKeyEvent false
                }
                true
            }
            .focusRequester(focus).onFocusChanged { focused = it.isFocused }.focusable()
            .semantics {
                contentDescription = "$title. Use the arrow keys for values or show as a table."
                stateDescription = data.row(point)
            }
            .drawWithContent {
                val box = PlotBox(size, data, inset, margin)
                if (focused) drawRect(colors.text, style = Stroke(2.dp.toPx()))
                if (data.ring) {
                    slice(box, point, colors.text, box.radius * 1.25f, 2.dp.toPx())
                } else {
                    val x = box.x(point)
                    drawLine(colors.textMuted, Offset(x, box.top), Offset(x, box.bottom), 1.dp.toPx())
                }
                drawContent()
            },
    ) {
        // Keep the static drawing in its own layer. Moving the cursor only changes the overlay and legend.
        Drawing(data, ticks, inset, margin, Modifier.matchParentSize())
    }
}

@Composable
private fun Drawing(data: ChartData, ticks: List<TextLayoutResult>, inset: Float, margin: Float, modifier: Modifier) {
    val colors = Zh.colors
    val style = Zh.type.small
    val text = rememberTextMeasurer()
    Canvas(modifier.graphicsLayer { }) {
        val box = PlotBox(size, data, inset, margin)
        if (data.ring) ring(box, colors) else {
            axes(box, ticks, colors) { label, width ->
                text.measure(label, style, overflow = TextOverflow.Ellipsis, maxLines = 1, constraints = Constraints(maxWidth = width))
            }
            if (data.bars) bars(box, colors) else traces(box, colors)
        }
    }
}

private fun DrawScope.axes(box: PlotBox, ticks: List<TextLayoutResult>, colors: Colors, label: (String, Int) -> TextLayoutResult) {
    val axis = box.data.axis
    val gap = 6.dp.toPx()
    ticks.forEachIndexed { i, tick ->
        val n = axis.low + i * axis.step
        val y = box.y(n)
        val zero = kotlin.math.abs(n) < axis.step * .001
        drawLine(if (zero) colors.fieldLine else colors.line, Offset(box.left, y), Offset(size.width, y), 1.dp.toPx())
        if (tick.size.width + gap <= box.left) drawText(tick, colors.textMuted, Offset(box.left - gap - tick.size.width, y - tick.size.height / 2f))
    }
    val labels = box.data.labels
    val available = size.width - box.left
    val slots = min(labels.size, (available / 54.dp.toPx()).toInt().coerceAtLeast(1))
    val width = ((available / slots) - gap).toInt().coerceAtLeast(1)
    var next = box.left
    repeat(slots) { at ->
        val i = (at.toFloat() * labels.lastIndex / (slots - 1).coerceAtLeast(1)).roundToInt()
        val word = label(labels[i], width)
        val left = (box.x(i) - word.size.width / 2f).coerceAtMost(size.width - word.size.width).coerceAtLeast(box.left)
        if (left >= next) {
            drawText(word, colors.textMuted, Offset(left, box.bottom + gap))
            next = left + word.size.width + gap
        }
    }
}

private fun DrawScope.traces(box: PlotBox, colors: Colors) {
    val data = box.data
    data.points.forEachIndexed { s, line ->
        val ink = colors.chart[s]
        var previous: Offset? = null
        var nextMark = 0f
        for ((i, n) in line.withIndex()) {
            if (n == null) {
                previous = null
                continue
            }
            val to = Offset(box.x(i), box.y(n))
            val from = previous
            if (from != null) {
                if (data.shape == "area") {
                    val zero = box.y(0.0)
                    val fill = Path().apply {
                        moveTo(from.x, zero)
                        lineTo(from.x, from.y)
                        lineTo(to.x, to.y)
                        lineTo(to.x, zero)
                        close()
                    }
                    drawPath(fill, ink.copy(alpha = .16f))
                }
                drawLine(ink, from, to, 2.dp.toPx())
            }
            if (from == null || to.x >= nextMark || line.getOrNull(i + 1) == null) {
                mark(s, to, 4.dp.toPx(), colors)
                nextMark = to.x + 24.dp.toPx()
            }
            previous = to
        }
    }
}

private fun DrawScope.bars(box: PlotBox, colors: Colors) {
    val data = box.data
    val stacked = data.shape == "stacked_bar"
    val count = if (stacked) 1 else data.series.size
    val step = min(box.pitch * .84f / count, 44.dp.toPx())
    val width = step * .9f
    for (i in data.labels.indices) {
        var positive = 0.0
        var negative = 0.0
        for ((s, line) in data.points.withIndex()) {
            val n = line[i] ?: continue
            val start = if (!stacked) 0.0 else if (n < 0) negative else positive
            if (n < 0) negative += n else positive += n
            val a = box.y(start)
            val b = box.y(start + n)
            val x = box.x(i) + if (stacked) 0f else (s - (count - 1) / 2f) * step
            val height = kotlin.math.abs(b - a)
            drawRect(colors.chart[s], Offset(x - width / 2, min(a, b)), Size(width, height))
            if (stacked && start != 0.0 && height > 2.dp.toPx()) {
                drawLine(colors.raised, Offset(x - width / 2, a), Offset(x + width / 2, a), 1.dp.toPx())
            }
            if (width >= 9.dp.toPx() && height >= 10.dp.toPx()) {
                mark(s, Offset(x, (a + b) / 2), 3.dp.toPx(), colors, reverse = true)
            }
        }
    }
}

private fun DrawScope.slice(box: PlotBox, i: Int, color: Color, radius: Float, width: Float) {
    drawArc(color, box.start(i) * 360 - 90, box.sweep(i), false, box.center - Offset(radius, radius),
        Size(radius * 2, radius * 2), style = Stroke(width))
}

private fun DrawScope.ring(box: PlotBox, colors: Colors) {
    for (i in box.data.ends.indices) {
        val radius = box.radius
        val sweep = box.sweep(i)
        if (sweep <= 0f) continue
        slice(box, i, colors.chart[i % 6], radius, radius * .42f)
        if (sweep * PI / 180 * radius < 12.dp.toPx()) continue
        val angle = (box.start(i) * 360 + sweep / 2 - 90) * PI / 180
        val at = box.center + Offset(cos(angle).toFloat(), sin(angle).toFloat()) * radius
        mark(i, at, 5.dp.toPx(), colors, reverse = true)
    }
}

// A ring may have eight parts. The last two reuse ink, never a mark.
private fun DrawScope.mark(i: Int, at: Offset, r: Float, colors: Colors, reverse: Boolean = false) {
    val ink = if (reverse) colors.raised else colors.chart[i % 6]
    val stroke = r * .55f
    when (i) {
        0 -> drawCircle(ink, r, at)
        1 -> drawRect(ink, at - Offset(r, r), Size(2 * r, 2 * r))
        2, 3 -> drawPath(Path().apply {
            moveTo(at.x, at.y - r * 1.25f)
            lineTo(at.x + r, if (i == 2) at.y + r else at.y)
            if (i == 3) lineTo(at.x, at.y + r * 1.25f)
            lineTo(at.x - r, if (i == 2) at.y + r else at.y)
            close()
        }, ink)
        4, 5 -> {
            val a = if (i == 4) Offset(r, 0f) else Offset(r, r)
            val b = Offset(-a.y, a.x)
            drawLine(ink, at - a, at + a, stroke)
            drawLine(ink, at - b, at + b, stroke)
        }
        6 -> drawCircle(ink, r, at, style = Stroke(stroke))
        7 -> drawRect(ink, at - Offset(r, r), Size(2 * r, 2 * r), style = Stroke(stroke))
    }
}
