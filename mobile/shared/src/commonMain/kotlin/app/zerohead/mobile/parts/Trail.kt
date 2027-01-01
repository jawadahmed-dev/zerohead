package app.zerohead.mobile.parts

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/* The path that Today, the Inbox and Approvals are drawn on, on a phone. */

/** What needs the owner, where it stands on the path. */
internal val NeedShape: Shape @Composable get() = corner(16.dp)

/** One bend to the side and back. It begins and ends straight, so that every piece fits the next. */
internal fun Path.bend(x: Float, by: Float, top: Float, bottom: Float) {
    val quarter = (bottom - top) / 4
    moveTo(x, top)
    cubicTo(x, top + quarter, x + by, top + quarter, x + by, top + 2 * quarter)
    cubicTo(x + by, top + 3 * quarter, x, top + 3 * quarter, x, bottom)
}

/** Solid, or [dotted] with a dot at both ends, so that the dots of two pieces meet as one. */
internal fun DrawScope.trail(path: Path, color: Color, dotted: Boolean = false) {
    val dots = if (!dotted) null else {
        val long = PathMeasure().apply { setPath(path, false) }.length
        PathEffect.dashPathEffect(floatArrayOf(0.1f, long / maxOf(1, (long / 8.dp.toPx()).roundToInt()) - 0.1f))
    }
    drawPath(path, color, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round, pathEffect = dots))
}
