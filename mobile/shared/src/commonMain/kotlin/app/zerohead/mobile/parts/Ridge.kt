package app.zerohead.mobile.parts

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import app.zerohead.mobile.resources.Res
import app.zerohead.mobile.resources.ridge_small
import app.zerohead.mobile.theme.Ease
import app.zerohead.mobile.theme.Zh
import org.jetbrains.compose.resources.imageResource
import kotlin.math.roundToInt

/* CSS's own filter functions as matrices, so the picture has the web's tones. */

private fun matrix(vararg rows: Float) = ColorMatrix(rows)

internal fun saturate(s: Float) = matrix(
    0.213f + 0.787f * s, 0.715f - 0.715f * s, 0.072f - 0.072f * s, 0f, 0f,
    0.213f - 0.213f * s, 0.715f + 0.285f * s, 0.072f - 0.072f * s, 0f, 0f,
    0.213f - 0.213f * s, 0.715f - 0.715f * s, 0.072f + 0.928f * s, 0f, 0f,
    0f, 0f, 0f, 1f, 0f,
)

internal fun brightness(b: Float) = matrix(b, 0f, 0f, 0f, 0f, 0f, b, 0f, 0f, 0f, 0f, 0f, b, 0f, 0f, 0f, 0f, 0f, 1f, 0f)

/** First this one, then [next]. */
internal fun ColorMatrix.then(next: ColorMatrix) = ColorMatrix(next.values.copyOf()).also { it *= this }

/** At night the hills are darker, or they would shine. */
internal val NightTone = saturate(0.85f).then(brightness(0.72f))

/**
 * The mountains (`design/ridge-small.webp`) over [sky]: as wide as the box or [wide], with [at] of
 * what does not fit above it. They rise into place unless the owner asked for less motion.
 */
@Composable
internal fun Ridge(sky: Color?, at: Float, modifier: Modifier = Modifier, wide: Dp? = null, rises: Boolean = false) {
    val image = imageResource(Res.drawable.ridge_small)
    val still = Zh.still
    val place = remember { Animatable(if (rises && !still) 1.3f else at) }
    if (rises && !still) LaunchedEffect(Unit) { place.animateTo(at, tween(800, easing = Ease)) }
    Canvas(modifier.clipToBounds()) {
        if (sky != null) drawRect(sky)
        val width = wide?.toPx() ?: size.width
        val height = width * image.height / image.width
        drawImage(
            image,
            dstOffset = IntOffset(0, ((size.height - height) * place.value).roundToInt()),
            dstSize = IntSize(width.roundToInt(), height.roundToInt()),
            filterQuality = FilterQuality.Medium,
        )
    }
}
