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
import androidx.compose.ui.graphics.ColorFilter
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

internal fun grayscale(amount: Float): ColorMatrix = saturate(1 - amount)

internal fun saturate(s: Float) = matrix(
    0.213f + 0.787f * s, 0.715f - 0.715f * s, 0.072f - 0.072f * s, 0f, 0f,
    0.213f - 0.213f * s, 0.715f + 0.285f * s, 0.072f - 0.072f * s, 0f, 0f,
    0.213f - 0.213f * s, 0.715f - 0.715f * s, 0.072f + 0.928f * s, 0f, 0f,
    0f, 0f, 0f, 1f, 0f,
)

internal fun sepia(amount: Float): ColorMatrix {
    val a = 1 - amount
    return matrix(
        0.393f + 0.607f * a, 0.769f - 0.769f * a, 0.189f - 0.189f * a, 0f, 0f,
        0.349f - 0.349f * a, 0.686f + 0.314f * a, 0.168f - 0.168f * a, 0f, 0f,
        0.272f - 0.272f * a, 0.534f - 0.534f * a, 0.131f + 0.869f * a, 0f, 0f,
        0f, 0f, 0f, 1f, 0f,
    )
}

internal fun contrast(c: Float): ColorMatrix {
    val o = 127.5f * (1 - c)
    return matrix(c, 0f, 0f, 0f, o, 0f, c, 0f, 0f, o, 0f, 0f, c, 0f, o, 0f, 0f, 0f, 1f, 0f)
}

internal fun brightness(b: Float) = matrix(b, 0f, 0f, 0f, 0f, 0f, b, 0f, 0f, 0f, 0f, 0f, b, 0f, 0f, 0f, 0f, 0f, 1f, 0f)

/** First this one, then [next]. */
internal fun ColorMatrix.then(next: ColorMatrix) = ColorMatrix(next.values.copyOf()).also { it *= this }

internal fun Color.through(m: ColorMatrix): Color {
    fun row(at: Int) = (m[at, 0] * red + m[at, 1] * green + m[at, 2] * blue + m[at, 4] / 255f).coerceIn(0f, 1f)
    return Color(row(0), row(1), row(2), alpha)
}

/** `--ridge-filter`, which gives the illustration Classic's greys. */
private val ClassicTone = grayscale(0.85f).then(sepia(0.32f)).then(contrast(1.08f))

/** What stops or goes is greyed in Alpine too. */
private val CalmTone = saturate(0.55f).then(brightness(0.8f))

/**
 * The mountains (`design/ridge-small.webp`) over [sky]: as wide as the box or [wide], with [at] of
 * what does not fit above it. They rise into place unless the owner asked for less motion.
 */
@Composable
internal fun Ridge(sky: Color?, at: Float, modifier: Modifier = Modifier, wide: Dp? = null, calm: Boolean = false, rises: Boolean = false) {
    val image = imageResource(Res.drawable.ridge_small)
    val alpine = Zh.look.alpine
    val still = Zh.still
    val tone = if (!alpine) ClassicTone else if (calm) CalmTone else null
    val place = remember { Animatable(if (rises && !still) 1.3f else at) }
    if (rises && !still) LaunchedEffect(Unit) { place.animateTo(at, tween(800, easing = Ease)) }
    val filter = remember(tone) { tone?.let(ColorFilter::colorMatrix) }
    val behind = if (sky != null && alpine && calm) sky.through(CalmTone) else sky
    Canvas(modifier.clipToBounds()) {
        if (behind != null) drawRect(behind)
        val width = wide?.toPx() ?: size.width
        val height = width * image.height / image.width
        drawImage(
            image,
            dstOffset = IntOffset(0, ((size.height - height) * place.value).roundToInt()),
            dstSize = IntSize(width.roundToInt(), height.roundToInt()),
            colorFilter = filter,
            filterQuality = FilterQuality.Medium,
        )
    }
}
