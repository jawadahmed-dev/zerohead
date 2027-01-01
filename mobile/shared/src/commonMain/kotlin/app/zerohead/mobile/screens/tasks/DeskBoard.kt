package app.zerohead.mobile.screens.tasks

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.desktop.Bar
import app.zerohead.mobile.desktop.LocalDesk
import app.zerohead.mobile.desktop.Shortcut
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.taskStatus
import app.zerohead.mobile.model.Task
import app.zerohead.mobile.parts.CardShape
import app.zerohead.mobile.parts.IconButton
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.QuietHead
import app.zerohead.mobile.parts.wider
import app.zerohead.mobile.theme.Zh
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

private val LEAST = 248.dp
private val MOST = 310.dp
private val GAP = 20.dp

/** The fill of a column that takes a card goes so far over it. */
private val OVER_IT = 8.dp

/** The card in the owner's hand and the columns it can be put in. All places are in the window. */
@Stable
private class Hand {
    var task by mutableStateOf<Task?>(null)

    /** Where the mouse took hold of the card. */
    var held by mutableStateOf(Offset.Zero)
    var mouse by mutableStateOf(Offset.Zero)
    val columns = mutableStateMapOf<String, Rect>()

    /** The column under the mouse, unless the card is from there. */
    val over: String? get() = task?.let { task -> columns.entries.firstOrNull { mouse in it.value }?.key?.takeIf { it != task.status } }

    fun clear() {
        task = null
    }
}

/**
 * The board in a window: every column scrolls by itself, and a card moves with the mouse, with
 * Alt+← and Alt+→, or with its own menu. [move] says itself when a task cannot go there.
 */
@Composable
internal fun DeskBoard(
    columns: List<String>, tasks: List<Task>, enabled: Boolean, empty: (String) -> String?, canAdd: (String) -> Boolean,
    modifier: Modifier, onAdd: (String) -> Unit, move: (Task, String) -> Unit, card: @Composable (Task) -> Unit,
) {
    val hand = remember { Hand() }
    val across = rememberScrollState()
    var board by remember { mutableStateOf(Rect.Zero) }
    // Its new column makes another card of it, which takes the focus of the one before.
    var follow by remember { mutableStateOf<String?>(null) }
    AtTheEdge(hand, across) { board }
    BoxWithConstraints(modifier.fillMaxWidth().onGloballyPositioned { board = it.boundsInRoot() }.semantics { paneTitle = "Task board" }) {
        val width = ((maxWidth - GAP * (columns.size - 1)) / columns.size).coerceIn(LEAST, MOST)
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.weight(1f).fillMaxWidth().wider(OVER_IT).horizontalScroll(across).padding(horizontal = OVER_IT), Arrangement.spacedBy(GAP)) {
                for (status in columns) BoardColumn(
                    status, tasks.filter { it.status == status }, hand, enabled, empty(status), Modifier.width(width),
                    onAdd = if (canAdd(status)) ({ onAdd(status) }) else null,
                    drop = { task, to -> move(task, to) },
                    step = { task, by ->
                        columns.getOrNull(columns.indexOf(task.status) + by)?.let {
                            follow = task.id
                            move(task, it)
                        }
                    },
                    follow = follow, followed = { follow = null }, card = card,
                )
            }
            AcrossBar(across)
        }
        hand.task?.let { task ->
            val at = hand.mouse - hand.held - board.topLeft
            Box(Modifier.offset { IntOffset(at.x.roundToInt(), at.y.roundToInt()) }.width(width).alpha(0.92f).clearAndSetSemantics {}) {
                Box(Modifier.fillMaxWidth().background(Zh.colors.raised, CardShape).border(1.dp, Zh.colors.text, CardShape)) { card(task) }
            }
        }
    }
}

@Composable
private fun BoardColumn(
    status: String, tasks: List<Task>, hand: Hand, enabled: Boolean, empty: String?, modifier: Modifier, onAdd: (() -> Unit)?,
    drop: (Task, String) -> Unit, step: (Task, Int) -> Unit, follow: String?, followed: () -> Unit, card: @Composable (Task) -> Unit,
) {
    val colors = Zh.colors
    val target = hand.over == status
    val printed = Zh.look.printed
    val list = rememberLazyListState()
    val cards = if (status == "done" || status == "cancelled") tasks.take(CARDS_OVER) else tasks
    Column(
        modifier.fillMaxHeight().onGloballyPositioned { hand.columns[status] = it.boundsInRoot() }
            .then(if (target) Modifier.drawBehind {
                val dash = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx()))
                val over = (OVER_IT - 1.dp).toPx()
                val (at, size) = Offset(-over, 0f) to Size(size.width + 2 * over, size.height)
                val round = CornerRadius(if (printed) 0f else 12.dp.toPx())
                drawRoundRect(colors.hover, at, size, round)
                drawRoundRect(colors.fieldLine, at, size, round, Stroke(1.dp.toPx(), pathEffect = dash))
            } else Modifier),
    ) {
        Row(Modifier.fillMaxWidth().heightIn(min = 34.dp), verticalAlignment = Alignment.CenterVertically) {
            QuietHead("${taskStatus(status)}, ${tasks.size}", Modifier.weight(1f))
            if (onAdd != null) IconButton(Lucide.Plus, "Add todo in ${taskStatus(status)}", onClick = onAdd)
        }
        Box(Modifier.weight(1f)) {
            LazyColumn(Modifier.fillMaxSize(), list) {
                if (cards.isEmpty() && empty != null) item("empty") { Note(empty, Modifier.padding(vertical = 8.dp)) }
                items(cards, key = { it.id }) { task -> BoardCard(task, hand, enabled, drop, step, follow == task.id, followed) { card(task) } }
                if (cards.size < tasks.size) item("more") { Note("The list has ${tasks.size - cards.size} more.", Modifier.padding(vertical = 10.dp)) }
            }
            Bar(list)
        }
    }
}

@Composable
private fun BoardCard(
    task: Task, hand: Hand, enabled: Boolean, drop: (Task, String) -> Unit, step: (Task, Int) -> Unit, follow: Boolean, followed: () -> Unit, content: @Composable () -> Unit,
) {
    val keys = LocalDesk.current?.keys
    val now by rememberUpdatedState(task)
    val put by rememberUpdatedState(drop)
    var place by remember { mutableStateOf(Rect.Zero) }
    val focus = remember { FocusRequester() }
    if (follow) LaunchedEffect(Unit) {
        withFrameNanos {}
        val _ = runCatching { focus.requestFocus(FocusDirection.Enter) }
        followed()
    }
    Box(
        Modifier.padding(top = 4.dp, bottom = 6.dp).fillMaxWidth().alpha(if (hand.task?.id == task.id) 0.35f else 1f)
            .onGloballyPositioned { place = it.boundsInRoot() }
            .onPreviewKeyEvent {
                when {
                    keys == null || !enabled -> false
                    keys.pressed(Shortcut.CARD_LEFT, it) -> true.also { step(task, -1) }
                    keys.pressed(Shortcut.CARD_RIGHT, it) -> true.also { step(task, 1) }
                    else -> false
                }
            }
            .then(if (enabled) Modifier.pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { at ->
                        hand.held = at
                        hand.mouse = place.topLeft + at
                        hand.task = now
                    },
                    onDragCancel = hand::clear,
                    onDragEnd = {
                        val to = hand.over
                        val held = hand.task
                        hand.clear()
                        if (to != null && held != null) put(held, to)
                    },
                ) { change, by ->
                    change.consume()
                    hand.mouse += by
                }
            } else Modifier)
            .focusRequester(focus)
            .background(Zh.colors.raised, CardShape),
    ) { content() }
}

/** While a card is held at the left or right end, the board moves on under it, as far as it goes. */
@Composable
private fun AtTheEdge(hand: Hand, across: ScrollState, board: () -> Rect) {
    val near = with(LocalDensity.current) { 56.dp.toPx() }
    val way by remember(hand, across, near) {
        derivedStateOf {
            val at = board()
            when {
                hand.task == null -> 0
                hand.mouse.x < at.left + near && across.canScrollBackward -> -1
                hand.mouse.x > at.right - near && across.canScrollForward -> 1
                else -> 0
            }
        }
    }
    if (way != 0) LaunchedEffect(way) { while (true) withFrameNanos {}.also { across.scrollBy(way * 10f) } }
}

/** Shows that there are more columns, because a mouse has no other way to them than Shift and its wheel. */
@Composable
private fun AcrossBar(scroll: ScrollState) {
    if (scroll.maxValue <= 0 || scroll.maxValue == Int.MAX_VALUE) return
    val scope = rememberCoroutineScope()
    val ink = Zh.colors.textMuted
    val printed = Zh.look.printed
    Canvas(
        Modifier.fillMaxWidth().height(12.dp).clearAndSetSemantics {}.pointerInput(scroll) {
            detectDragGestures { change, by ->
                change.consume()
                scope.launch { scroll.scrollBy(by.x * (scroll.maxValue + scroll.viewportSize) / size.width) }
            }
        },
    ) {
        val whole = (scroll.maxValue + scroll.viewportSize).toFloat()
        val high = 5.dp.toPx()
        drawRoundRect(ink.copy(alpha = 0.45f), Offset(scroll.value / whole * size.width, size.height - high - 2.dp.toPx()), Size(scroll.viewportSize / whole * size.width, high), CornerRadius(if (printed) 0f else high / 2))
    }
}
