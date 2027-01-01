package app.zerohead.mobile.desktop

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.theme.Ease
import app.zerohead.mobile.theme.Zh

/* In a window what is opened slides in from the side it lies on. With less motion it is there at once. */

private const val LONG = 320
private const val SHORT = 180

/** From which side the next screen comes: 1 from the right, and -1 from the left, as on the way back. */
internal val LocalWay = staticCompositionLocalOf { { 1 } }

/** Slides in by [by] whenever it is there for the first time or [key] is another one. */
@Composable
internal fun Modifier.slidesIn(key: Any?, by: Dp = 56.dp, way: () -> Int = { 1 }): Modifier {
    if (Zh.still) return this
    val from = remember(key) { way() }
    val at = remember(key) { Animatable(0f) }
    LaunchedEffect(at) { at.animateTo(1f, tween(LONG, easing = Ease)) }
    return graphicsLayer {
        translationX = from * by.toPx() * (1 - at.value)
        alpha = at.value
    }
}

/** A panel at the side pushes the words over, and goes the same way. */
internal val sideIn: EnterTransition
    @Composable get() = if (Zh.still) EnterTransition.None else expandHorizontally(tween(LONG, easing = Ease), Alignment.Start) + fadeIn(tween(LONG))
internal val sideOut: ExitTransition
    @Composable get() = if (Zh.still) ExitTransition.None else shrinkHorizontally(tween(SHORT), Alignment.Start) + fadeOut(tween(SHORT))

/** What comes out of the bar at the foot. */
internal val upIn: EnterTransition
    @Composable get() = if (Zh.still) EnterTransition.None else slideInVertically(tween(LONG, easing = Ease)) { it / 5 } + fadeIn(tween(SHORT))
internal val downOut: ExitTransition
    @Composable get() = if (Zh.still) ExitTransition.None else slideOutVertically(tween(SHORT)) { it / 5 } + fadeOut(tween(SHORT))
