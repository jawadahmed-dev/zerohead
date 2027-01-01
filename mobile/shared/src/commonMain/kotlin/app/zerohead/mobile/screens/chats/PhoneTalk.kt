package app.zerohead.mobile.screens.chats

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.sp
import app.zerohead.mobile.desktop.Shortcut
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.parts.IconButton
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.Tone
import app.zerohead.mobile.parts.corner
import app.zerohead.mobile.parts.press
import app.zerohead.mobile.screens.approvals.needs
import app.zerohead.mobile.theme.Ease
import app.zerohead.mobile.theme.Zh
import kotlin.math.roundToInt

/*
 * How a chat and a task look: who it is with stands over the messages, work hangs on a dotted line,
 * and only what needs the owner has a card. In a window a task has a head of its own (`TaskTalk.kt`).
 */

/** The keyboard has half of the phone. */
internal val typingOnPhone: Boolean @Composable get() = WindowInsets.ime.getBottom(LocalDensity.current) > 0

/** How much of the messages the head covers. It lies over them, so they stay where they are when it gets small. */
@Stable
internal class HeadRoom {
    var tall by mutableStateOf(138.dp)
    var low by mutableStateOf(56.dp)
}

private val Large: Dp @Composable get() = if (Zh.desk) 88.dp else 72.dp
private val Small = 44.dp

/** Lies over the messages, which go under its lower edge. */
@Composable
internal fun Modifier.overTalk(): Modifier {
    val page = Zh.colors.page
    return drawBehind {
        drawRect(page)
        val fade = 14.dp.toPx()
        drawRect(Brush.verticalGradient(listOf(page, page.copy(alpha = 0f)), size.height, size.height + fade), Offset(0f, size.height), Size(size.width, fade))
    }
}

/**
 * The top of a conversation: the way back, the character in the middle with its name and what it does
 * now, and [acts] on the right. [small] puts all of it in one row. Pressing the character or its name
 * does [onOpen], which [open] says.
 */
@Composable
internal fun TalkHead(
    title: String, line: AnnotatedString, small: Boolean, room: HeadRoom, onBack: (() -> Unit)?, face: @Composable (size: Dp) -> Unit,
    open: String? = null, onOpen: () -> Unit = {}, backTo: String = "Back", backKey: Shortcut? = null, under: (@Composable ColumnScope.() -> Unit)? = null, acts: @Composable RowScope.() -> Unit,
) {
    val p by animateFloatAsState(if (small) 1f else 0f, if (Zh.still) snap() else tween(220, easing = Ease), label = "head")
    val density = LocalDensity.current
    val desk = Zh.desk
    val large = Large
    // Without a way back a window has nothing before the face in the row.
    val lead = if (desk && onBack == null) 8.dp else Small
    Column(
        Modifier.fillMaxWidth().onSizeChanged {
            val height = with(density) { it.height.toDp() }
            if (p == 0f) room.tall = height else if (p == 1f) room.low = height
        }.overTalk(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val align = if (p < 0.5f) TextAlign.Center else TextAlign.Start
        Layout({
            Box { if (onBack != null) IconButton(Lucide.ArrowLeft, backTo, color = Zh.colors.textSecondary, size = if (desk) 18.dp else 20.dp, key = backKey, onClick = onBack) }
            Row { acts() }
            Box(Modifier.fillMaxSize(), Alignment.Center) {
                if (!desk) Box(Modifier.fillMaxSize().background(Zh.colors.raised.copy(alpha = 1 - p), CircleShape))
                face(lerp(if (desk) 68.dp else 50.dp, 30.dp, p))
            }
            Text(title, Modifier.semantics { heading() }, Zh.type.label.copy(fontSize = lerp(20.sp, 16.sp, p)), align = align, maxLines = if (p < 0.5f) 2 else 1)
            Text(line, style = Zh.type.small, color = Zh.colors.textSecondary, align = align, maxLines = if (p < 0.5f) 2 else 1)
            Box(if (open == null) Modifier else Modifier.press(shape = corner(14.dp), onClick = onOpen).semantics { contentDescription = open })
        }, Modifier.fillMaxWidth()) { (backs, actions, faces, titles, lines, presses), constraints ->
            val width = constraints.maxWidth
            val loose = Constraints(maxWidth = width)
            fun between(from: Int, to: Int) = (from + (to - from) * p).roundToInt()
            val edge = 6.dp.roundToPx()
            val back = backs.measure(loose)
            val act = actions.measure(loose)
            val size = lerp(large, Small, p).roundToPx()
            val who = faces.measure(Constraints.fixed(size, size))
            val beside = edge + lead.roundToPx() + Small.roundToPx() + 4.dp.roundToPx()
            val words = Constraints(maxWidth = between((width - 48.dp.roundToPx()).coerceAtLeast(0), (width - beside - act.width - edge).coerceAtLeast(0)))
            val name = titles.measure(words)
            val now = lines.measure(words)
            val row = maxOf(52.dp.roundToPx(), name.height + now.height + 6.dp.roundToPx())
            // What it holds up goes over its place.
            val high = (if (desk) 14.dp else 7.dp).roundToPx()
            val top = between(high, (row - Small.roundToPx()) / 2)
            val nameY = between(high + large.roundToPx() + 5.dp.roundToPx(), (row - name.height - now.height) / 2)
            val faceX = between((width - size) / 2, edge + lead.roundToPx())
            val nameX = between((width - name.width) / 2, beside)
            val nowX = between((width - now.width) / 2, beside)
            val height = between(nameY + name.height + now.height + 8.dp.roundToPx(), row)
            val left = minOf(faceX, nameX, nowX)
            val from = minOf(top, nameY)
            val whole = presses.measure(
                Constraints.fixed(maxOf(faceX + size, nameX + name.width, nowX + now.width) - left, maxOf(top + size, nameY + name.height + now.height) - from),
            )
            layout(width, height) {
                // Under the words, which are not pressed themselves.
                whole.place(left, from)
                back.place(edge, between(7.dp.roundToPx(), (row - back.height) / 2))
                act.place(width - edge - act.width, between(7.dp.roundToPx(), (row - act.height) / 2))
                who.place(faceX, top)
                name.place(nameX, nameY)
                now.place(nowX, nameY + name.height)
            }
        }
        under?.invoke(this)
    }
}

private operator fun <T> List<T>.component6(): T = this[5]

/** The colour a state has on the line. The words beside it always say the same. */
internal val Tone.branch: Color
    @Composable get() = when (this) {
        Tone.YOU -> Zh.colors.light
        Tone.ALIVE -> Zh.colors.water
        Tone.DONE -> Zh.colors.done
        Tone.NONE -> Zh.colors.textMuted
    }

internal fun workTone(state: String): Tone = when (state) {
    "working" -> Tone.ALIVE
    "done" -> Tone.DONE
    "asking", "needs", "review", "failed" -> Tone.YOU
    else -> Tone.NONE
}

/** How far down the branch goes off: in the middle of a first line that stands [HangTop] under the edge. */
internal val HangTop = 11.dp

/** A thread or a piece of work on the dotted line that comes down from what was said before it. Its branch has the colour of its state. */
@Composable
internal fun Hang(tone: Tone, last: Boolean, modifier: Modifier = Modifier, /** The room to the next one, which the line goes on through. */ gap: Dp = 0.dp, content: @Composable ColumnScope.() -> Unit) {
    val trunk = Zh.colors.textMuted
    val color = tone.branch
    Column(
        modifier.fillMaxWidth().drawBehind {
            val x = 9.dp.toPx()
            val at = HangTop.toPx() + 10.5.sp.toPx()
            val step = 5.dp.toPx()
            val end = if (last) at else size.height + gap.toPx()
            var y = at - step * (at / step).toInt()
            while (y <= end) { drawCircle(trunk, 1.dp.toPx(), Offset(x, y)); y += step }
            for (i in 1..3) drawCircle(color, 1.25.dp.toPx(), Offset(x + step * i, at))
        }.padding(start = 32.dp),
        content = content,
    )
}

/** What a bot asks the owner: a card with all of it and its buttons. */
@Composable
internal fun RequestCard(content: @Composable ColumnScope.() -> Unit) = Column(Modifier.needs().padding(16.dp), Arrangement.spacedBy(12.dp), content = content)

/** What is asked, on that card. */
internal val requestTitle: TextStyle @Composable get() = if (Zh.desk) Zh.type.strong.copy(fontSize = 16.5.sp) else Zh.type.slip
