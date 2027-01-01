package app.zerohead.mobile.shell

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.dp
import androidx.navigation.NavBackStackEntry
import androidx.navigationevent.NavigationEvent
import app.zerohead.mobile.desktop.LocalWay
import app.zerohead.mobile.desktop.slidesIn
import app.zerohead.mobile.theme.Zh

/** Draws the bars and the notices around a screen. */
internal typealias Frame = @Composable (whole: Boolean, entry: NavBackStackEntry, content: @Composable () -> Unit) -> Unit

internal val LocalFrame = staticCompositionLocalOf<Frame> { { _, _, content -> content() } }

/**
 * One screen with its bars, as one sheet that nothing shines through. The bars belong to it, so
 * that a swipe back moves all of it and nothing jumps when the finger lets go.
 */
@PublishedApi
@Composable
internal fun Page(whole: Boolean, entry: NavBackStackEntry, content: @Composable () -> Unit) {
    val edge = Zh.colors.line
    Box(
        // A window has no such sheet: nothing is swiped there, and its line would be seen.
        Modifier.fillMaxSize().then(if (Zh.desk) Modifier.slidesIn(entry.id, way = LocalWay.current) else Modifier.drawBehind {
            // Just outside the phone until the sheet moves.
            val line = Size(1.dp.toPx(), size.height)
            drawRect(edge, Offset(-line.width, 0f), line)
            drawRect(edge, Offset(size.width, 0f), line)
        }.background(Zh.colors.page)),
    ) { LocalFrame.current(whole, entry, content) }
}

private const val SWIPE = 300

/** Away from the edge the finger came from. */
private fun side(edge: Int) = if (edge == NavigationEvent.EDGE_RIGHT) -1 else 1

/** The screen that is left follows the finger, so its way is even. */
internal fun swipeOut(edge: Int, still: Boolean): ExitTransition =
    // With less motion it stays where it is, and is gone once the finger lets go.
    if (still) fadeOut(tween(1, delayMillis = 99)) else slideOutHorizontally(tween(SWIPE, easing = LinearEasing)) { side(edge) * it }

/** The one under it comes along a little. */
internal fun swipeIn(edge: Int, still: Boolean): EnterTransition =
    if (still) EnterTransition.None else slideInHorizontally(tween(SWIPE, easing = LinearEasing)) { -side(edge) * it / 4 }
