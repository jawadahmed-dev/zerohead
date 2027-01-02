package app.zerohead.mobile.parts

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.CollectionInfo
import androidx.compose.ui.semantics.CollectionItemInfo
import androidx.compose.ui.semantics.collectionInfo
import androidx.compose.ui.semantics.collectionItemInfo
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.theme.Zh
import com.mikepenz.markdown.annotator.annotatorSettings
import com.mikepenz.markdown.annotator.buildMarkdownAnnotatedString
import com.mikepenz.markdown.compose.components.MarkdownComponentModel
import kotlinx.coroutines.launch
import org.intellij.markdown.flavours.gfm.GFMElementTypes
import org.intellij.markdown.flavours.gfm.GFMTokenTypes

@Composable
internal fun ChatTable(table: MarkdownComponentModel) {
    val rows = remember(table.node) {
        table.node.children.filter { it.type == GFMElementTypes.HEADER || it.type == GFMElementTypes.ROW }
            .map { row -> row.children.filter { it.type == GFMTokenTypes.CELL } }
    }
    val columns = rows.maxOfOrNull { it.size } ?: return
    if (columns == 0) return
    val settings = annotatorSettings()
    val scroll = rememberScrollState()
    val overflow = scroll.maxValue in 1 until Int.MAX_VALUE
    val scope = rememberCoroutineScope()
    var focused by remember { mutableStateOf(false) }
    val shape = corner(8.dp)
    val keys = Modifier.onFocusChanged { focused = it.isFocused }.onKeyEvent { event ->
        if (!focused || event.type != KeyEventType.KeyDown) return@onKeyEvent false
        val way = when (event.key) {
            Key.DirectionLeft -> -1
            Key.DirectionRight -> 1
            else -> return@onKeyEvent false
        }
        scope.launch { scroll.scrollBy(way * scroll.viewportSize * 0.8f) }
        true
    }.focusable(enabled = overflow)
    Column {
        Layout(
            modifier = Modifier.fillMaxWidth().background(Zh.colors.hover, shape)
                .then(if (focused) Modifier.border(2.dp, Zh.colors.text, shape) else Modifier)
                .semantics { collectionInfo = CollectionInfo(rows.size, columns) }
                .then(keys).horizontalScroll(scroll),
            contents = rows.mapIndexed { index, row ->
                @Composable {
                    val body = table.typography.table
                    val style = if (index == 0) body.copy(fontWeight = FontWeight.Bold) else body
                    row.forEachIndexed { col, cell ->
                        val words = table.content.buildMarkdownAnnotatedString(cell, style, settings)
                        BasicText(words, Modifier.semantics {
                            collectionItemInfo = CollectionItemInfo(index, 1, col, 1)
                            if (index == 0) heading()
                        }.heightIn(min = Finger).padding(8.dp), style)
                    }
                    if (index > 0) Hairline()
                }
            },
        ) { cells, constraints ->
            // The scroll viewport passes its width as the minimum. Share it across all rows,
            // reserving each column's longest word before dividing up the space for prose.
            val words = cells.mapIndexed { index, row -> if (index == 0) row else row.dropLast(1) }
            val widths = IntArray(columns)
            val readable = 144.dp.roundToPx()
            // A measurement result has 24 bits per axis. Pathologically wide tables can
            // still wrap inside the cells without building an enormous fixed constraint.
            val limit = minOf(8192, 0xffffff / columns)
            for (row in words) row.forEachIndexed { col, cell ->
                val word = cell.minIntrinsicWidth(Constraints.Infinity)
                val preferred = if (columns <= 3) word else maxOf(word, minOf(readable, cell.maxIntrinsicWidth(Constraints.Infinity)))
                widths[col] = maxOf(widths[col], preferred.coerceIn(1, limit))
            }
            var spare = (constraints.minWidth - widths.sum()).coerceAtLeast(0)
            widths.indices.forEach { col ->
                val extra = spare / (columns - col)
                widths[col] += extra
                spare -= extra
            }
            val width = widths.sum()
            val lines = cells.drop(1).map { it.last().measure(Constraints.fitPrioritizingWidth(width, width, 0, Constraints.Infinity)) }
            val placed = words.map { row -> row.mapIndexed { col, cell -> cell.measure(Constraints.fixedWidth(widths[col])) } }
            val heights = placed.map { row -> row.maxOfOrNull { it.height } ?: 0 }
            layout(width, heights.sum() + lines.sumOf { it.height }) {
                var y = 0
                placed.forEachIndexed { index, row ->
                    if (index > 0) {
                        val line = lines[index - 1]
                        line.placeRelative(0, y)
                        y += line.height
                    }
                    var x = 0
                    row.forEachIndexed { col, cell ->
                        cell.placeRelative(x, y)
                        x += widths[col]
                    }
                    y += heights[index]
                }
            }
        }
        if (Zh.desk && overflow) TableBar(scroll)
    }
}

@Composable
private fun TableBar(scroll: ScrollState) {
    val ink = Zh.colors.textMuted
    val viewport = scroll.viewportSize.toFloat()
    val thumb = maxOf(viewport * viewport / (viewport + scroll.maxValue), viewport * 0.05f)
    val travel = (viewport - thumb).coerceAtLeast(1f)
    val drag = rememberDraggableState { delta ->
        val _ = scroll.dispatchRawDelta(delta * scroll.maxValue / travel)
    }
    Canvas(Modifier.fillMaxWidth().height(12.dp).draggable(drag, Orientation.Horizontal)) {
        val left = travel * scroll.value / scroll.maxValue.coerceAtLeast(1)
        drawRect(ink, Offset(left, 3.dp.toPx()), Size(thumb, 5.dp.toPx()))
    }
}
