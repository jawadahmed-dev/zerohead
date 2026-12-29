package app.zerohead.mobile.desktop

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.theme.Zh
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** What part is seen and where it starts, both of the whole, 0 to 1. Null when all of it is seen. */
private class Seen(val from: Float, val part: Float, /** Pixels of the whole list. */ val whole: Float)

private fun ScrollState.seen(): Seen? =
    if (maxValue <= 0 || maxValue == Int.MAX_VALUE || viewportSize == 0) null
    else (maxValue + viewportSize).toFloat().let { Seen(value / it, viewportSize / it, it) }

/** A lazy list knows only what it shows, so the rest is taken to be as high as that on average. */
private fun LazyListState.seen(reversed: Boolean): Seen? {
    val layout = layoutInfo
    val shown = layout.visibleItemsInfo
    if (shown.isEmpty() || (!canScrollForward && !canScrollBackward)) return null
    val each = shown.sumOf { it.size + layout.mainAxisItemSpacing }.toFloat() / shown.size
    val view = (layout.viewportEndOffset - layout.viewportStartOffset).toFloat()
    val whole = maxOf(each * layout.totalItemsCount, view + 1)
    val from = ((shown.first().index * each - shown.first().offset + layout.viewportStartOffset) / whole).coerceIn(0f, 1f)
    val part = (view / whole).coerceIn(0f, 1f)
    val start = if (reversed) 1 - part - from else from
    return Seen(start.coerceIn(0f, 1 - part), part, whole)
}

/**
 * Where a long list is, at its right edge. It shows while the list moves or the mouse is at the
 * edge, and never otherwise (DESIGN.md, "Scrolling"), and can be dragged.
 */
@Composable
internal fun BoxScope.Bar(list: LazyListState, reversed: Boolean = false) = Bar(list, if (reversed) -1f else 1f) { list.seen(reversed) }

@Composable
internal fun BoxScope.Bar(scroll: ScrollState) = Bar(scroll, 1f) { scroll.seen() }

@Composable
private fun BoxScope.Bar(scroll: ScrollableState, way: Float, seen: () -> Seen?) {
    val now by remember(scroll) { derivedStateOf(seen) }
    val over = remember { MutableInteractionSource() }
    val hovered by over.collectIsHoveredAsState()
    var dragged by remember { mutableStateOf(false) }
    var moved by remember { mutableStateOf(false) }
    LaunchedEffect(scroll.isScrollInProgress) {
        if (scroll.isScrollInProgress) moved = true
        else {
            delay(900)
            moved = false
        }
    }
    val on = now != null && (hovered || dragged || moved)
    val shown by animateFloatAsState(if (on) 1f else 0f, label = "bar")
    val scope = rememberCoroutineScope()
    val ink = Zh.colors.textMuted
    val printed = Zh.look.printed
    Canvas(
        Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(12.dp).hoverable(over).clearAndSetSemantics {}.pointerInput(scroll) {
            detectDragGestures(
                onDragStart = { dragged = true }, onDragEnd = { dragged = false }, onDragCancel = { dragged = false },
            ) { change, by ->
                val at = now ?: return@detectDragGestures
                change.consume()
                scope.launch { scroll.scrollBy(way * by.y * at.whole / size.height) }
            }
        },
    ) {
        val at = now ?: return@Canvas
        if (shown == 0f) return@Canvas
        val high = maxOf(at.part * size.height, 28.dp.toPx())
        val top = (at.from / (1 - at.part).coerceAtLeast(0.0001f)).coerceIn(0f, 1f) * (size.height - high)
        val wide = (if (hovered || dragged) 7.dp else 5.dp).toPx()
        drawRoundRect(ink.copy(alpha = 0.55f * shown), Offset(size.width - wide - 2.dp.toPx(), top), Size(wide, high), CornerRadius(if (printed) 0f else wide / 2))
    }
}
