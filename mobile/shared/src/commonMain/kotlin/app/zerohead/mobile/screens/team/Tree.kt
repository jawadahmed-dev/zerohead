package app.zerohead.mobile.screens.team

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.theme.Zh

/* The dotted line that the team hangs on, on a phone. It is the path of Today, drawn as a tree. */

/** How far down in a row the line turns off to who stands there. */
internal val TURN = 34.dp

/** A dotted line down from [from] to [to], or to the end of the row, and with [until] a branch to the side at [TURN]. */
internal fun Modifier.dotted(color: Color, x: Dp, from: Dp = 0.dp, to: Dp? = null, until: Dp? = null, turn: Dp = TURN): Modifier = drawBehind {
    val dots = PathEffect.dashPathEffect(floatArrayOf(0.1f, 6.dp.toPx()))
    val wide = 2.dp.toPx()
    val end = to?.toPx() ?: size.height
    if (end > from.toPx()) drawLine(color, Offset(x.toPx(), from.toPx()), Offset(x.toPx(), end), wide, StrokeCap.Round, dots)
    if (until != null) drawLine(color, Offset(x.toPx(), turn.toPx()), Offset(until.toPx(), turn.toPx()), wide, StrokeCap.Round, dots)
}

/** Where a team begins on the line. */
@Composable
internal fun Knot(modifier: Modifier = Modifier, strong: Boolean = false) =
    Box(modifier.size(13.dp).background(Zh.colors.page, CircleShape).border(2.5.dp, if (strong) Zh.colors.text else Zh.colors.fieldLine, CircleShape))
