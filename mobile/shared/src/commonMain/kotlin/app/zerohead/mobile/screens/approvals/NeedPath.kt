package app.zerohead.mobile.screens.approvals

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zerohead.mobile.character.AgentFace
import app.zerohead.mobile.character.Mood
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.corner
import app.zerohead.mobile.screens.home.largeLetters
import app.zerohead.mobile.theme.Zh

/* How the Inbox and Approvals look on a phone: the path of Today, with who asks standing on it. */

private val Gutter: Dp @Composable get() = if (largeLetters) 44.dp else 58.dp

/** Many thin layers, so that it has no edge: the shadow of the system has one. */
private fun DrawScope.softShadow(corner: Dp, each: Float) {
    for (layer in 0..9) {
        val out = (layer * 1.7f).dp.toPx()
        val down = 5.dp.toPx()
        drawRoundRect(
            Color.Black.copy(alpha = each), Offset(-out, down - out), Size(size.width + 2 * out, size.height + 2 * out), CornerRadius(corner.toPx() + out),
        )
    }
}

/** What needs the owner lies over the page, with a soft shadow. Photocopy has a line in its place. */
@Composable
internal fun Modifier.needs(): Modifier {
    val shape = corner(18.dp)
    val dark = Zh.look.dark
    return fillMaxWidth().then(if (Zh.look.printed) Modifier else Modifier.drawBehind { softShadow(18.dp, if (dark) 0.03f else 0.011f) }).background(Zh.colors.raised, shape)
        .then(if (Zh.look.printed) Modifier.border(1.dp, Zh.colors.fieldLine, shape) else Modifier)
}

/** One piece of the path. [at] lets it swing from side to side, and the [node] stands on it. */
@Composable
internal fun PathStep(
    at: Int = 0, modifier: Modifier = Modifier, first: Boolean = false, last: Boolean = false, node: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val color = Zh.colors.fieldLine
    val gutter = Gutter
    Row(
        modifier.fillMaxWidth().drawBehind {
            val x = (gutter / 2).toPx()
            val from = if (first) 22.dp.toPx() else 0f
            val to = if (last) 22.dp.toPx() else size.height
            val by = (if (at % 2 == 0) 6 else -6).dp.toPx()
            val line = Path().apply {
                moveTo(x, from)
                cubicTo(x + by, from + (to - from) / 3, x + by, from + (to - from) * 2 / 3, x, to)
            }
            drawPath(line, color, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round, pathEffect = if (last) PathEffect.dashPathEffect(floatArrayOf(0.1f, 8.dp.toPx())) else null))
        },
    ) {
        Box(Modifier.width(gutter), Alignment.TopCenter) { node?.invoke() }
        Column(Modifier.weight(1f), content = content)
    }
}

/** The name of a part of the path. With a [sun] these things need the owner, and else a ring stands there. */
@Composable
internal fun PathName(title: String, sun: Int = 0, first: Boolean = false) = PathStep(first = first, node = {
    Box(Modifier.size(44.dp).background(Zh.colors.page, CircleShape), Alignment.Center) {
        if (sun > 0) Box(Modifier.size(34.dp).background(Zh.colors.needsDisc, CircleShape), Alignment.Center) {
            Text(if (sun > 99) "99+" else "$sun", style = Zh.type.body.copy(fontSize = if (sun > 99) 12.sp else 16.sp, lineHeight = 20.sp, fontWeight = FontWeight(700)), color = Zh.colors.needsDiscText)
        } else Box(Modifier.size(13.dp).border(2.5.dp, Zh.colors.fieldLine, CircleShape))
    }
}) { Text(title, Modifier.padding(top = 9.dp, bottom = 12.dp).semantics { heading() }, Zh.type.label) }

/** Who it is from. Somebody who waits for an answer is larger and waves. */
@Composable
internal fun PathFace(agent: String?, name: String, asks: Boolean) = Box(Modifier.padding(top = 4.dp).size(if (asks) 54.dp else 40.dp).background(Zh.colors.page, CircleShape), Alignment.Center) {
    val small = largeLetters
    AgentFace(agent, name, mood = if (asks) Mood.NEEDS else Mood.IDLE, size = if (!asks) 28.dp else if (small) 30.dp else 38.dp)
}

/** Over a page about one thing of an agent: who it is, as large as in its chat. */
@Composable
internal fun AskerFace(agent: String?, name: String, asks: Boolean) {
    if (!agent.isNullOrBlank()) Box(Modifier.padding(start = 2.dp, top = 8.dp, bottom = 12.dp).size(72.dp).background(Zh.colors.raised, CircleShape), Alignment.Center) {
        AgentFace(agent, name, mood = if (asks) Mood.NEEDS else Mood.IDLE, size = 50.dp)
    }
}
