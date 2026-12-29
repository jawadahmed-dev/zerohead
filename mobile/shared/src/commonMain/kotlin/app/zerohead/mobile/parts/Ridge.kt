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
import app.zerohead.mobile.resources.ashfall_dark
import app.zerohead.mobile.resources.ashfall_dark_small
import app.zerohead.mobile.resources.ashfall_light
import app.zerohead.mobile.resources.ashfall_light_small
import app.zerohead.mobile.resources.photocopy_dark
import app.zerohead.mobile.resources.photocopy_dark_small
import app.zerohead.mobile.resources.photocopy_light
import app.zerohead.mobile.resources.photocopy_light_small
import app.zerohead.mobile.theme.Ease
import app.zerohead.mobile.theme.Look
import app.zerohead.mobile.theme.Zh
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.imageResource
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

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

private fun sepia() = matrix(
    0.393f, 0.769f, 0.189f, 0f, 0f,
    0.349f, 0.686f, 0.168f, 0f, 0f,
    0.272f, 0.534f, 0.131f, 0f, 0f,
    0f, 0f, 0f, 1f, 0f,
)

private fun contrast(c: Float) = (127.5f * (1 - c)).let { matrix(c, 0f, 0f, 0f, it, 0f, c, 0f, 0f, it, 0f, 0f, c, 0f, it, 0f, 0f, 0f, 1f, 0f) }

private fun turnHue(degrees: Float): ColorMatrix {
    val c = cos(degrees * PI.toFloat() / 180)
    val s = sin(degrees * PI.toFloat() / 180)
    return matrix(
        0.213f + c * 0.787f - s * 0.213f, 0.715f - c * 0.715f - s * 0.715f, 0.072f - c * 0.072f + s * 0.928f, 0f, 0f,
        0.213f - c * 0.213f + s * 0.143f, 0.715f + c * 0.285f + s * 0.140f, 0.072f - c * 0.072f - s * 0.283f, 0f, 0f,
        0.213f - c * 0.213f - s * 0.787f, 0.715f - c * 0.715f + s * 0.715f, 0.072f + c * 0.928f + s * 0.072f, 0f, 0f,
        0f, 0f, 0f, 1f, 0f,
    )
}

/** The coat of a character in each look (`--fur`, `--fur-needs`). */
private val AshFur = ColorFilter.colorMatrix(saturate(0.74f).then(brightness(0.95f)))
private val CopyFur = ColorFilter.colorMatrix(saturate(0f).then(contrast(1.35f)))
private val RedFur = ColorFilter.colorMatrix(saturate(0f).then(brightness(0.55f)).then(sepia()).then(turnHue(-46f)).then(saturate(3.4f)).then(brightness(1.5f)))

internal fun fur(look: Look, needs: Boolean): ColorFilter = if (!look.printed) AshFur else if (needs) RedFur else CopyFur

/** The mountains of the look (`design/art`). */
internal fun mountains(look: Look): DrawableResource = when {
    look.printed -> if (look.dark) Res.drawable.photocopy_dark else Res.drawable.photocopy_light
    else -> if (look.dark) Res.drawable.ashfall_dark else Res.drawable.ashfall_light
}

private fun smallMountains(look: Look): DrawableResource = when {
    look.printed -> if (look.dark) Res.drawable.photocopy_dark_small else Res.drawable.photocopy_light_small
    else -> if (look.dark) Res.drawable.ashfall_dark_small else Res.drawable.ashfall_light_small
}

/**
 * The mountains of a dialog over [sky]: as wide as the box or [wide], with [at] of
 * what does not fit above it. They rise into place unless the owner asked for less motion.
 */
@Composable
internal fun Ridge(sky: Color?, at: Float, modifier: Modifier = Modifier, wide: Dp? = null, rises: Boolean = false) {
    val image = imageResource(smallMountains(Zh.look))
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
