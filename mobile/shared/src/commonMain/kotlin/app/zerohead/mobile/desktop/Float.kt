package app.zerohead.mobile.desktop

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.parts.corner
import app.zerohead.mobile.parts.mountains
import app.zerohead.mobile.resources.Res
import app.zerohead.mobile.resources.grain
import app.zerohead.mobile.screens.home.mountainScene
import app.zerohead.mobile.theme.Ease
import app.zerohead.mobile.theme.Zh
import org.jetbrains.compose.resources.imageResource

/* In a window the sidebar and what is opened beside a list float over the page, as the bar does on a phone. */

/** Between what floats and the edge of the window. */
internal val AIR = 10.dp

internal val FloatShape: Shape @Composable get() = corner(20.dp)

/** Photocopy has no shadow, so it has a line. */
@Composable
internal fun Modifier.floats(shade: Boolean = true): Modifier {
    val shape = FloatShape
    return if (Zh.look.printed) background(Zh.colors.raised, shape).border(1.dp, Zh.colors.fieldLine, shape)
    else then(if (shade) Modifier.shadow(SHADE, shape, clip = false) else Modifier).background(Zh.colors.raised, shape).border(1.dp, Zh.colors.line, shape)
}

private val SHADE = 12.dp

/** Only the shadow around something that floats, for where the page beside it is drawn later. */
@Composable
internal fun FloatShade(modifier: Modifier) {
    if (Zh.look.printed) return
    val shape = FloatShape
    Box(
        modifier.drawWithContent {
            val inside = Path().apply { addOutline(shape.createOutline(size, layoutDirection, this@drawWithContent)) }
            clipPath(inside, ClipOp.Difference) { this@drawWithContent.drawContent() }
        },
    ) { Box(Modifier.fillMaxSize().shadow(SHADE, shape, clip = false)) }
}

/** The landscape of Today lies under the sidebar too, so the window draws it and Today says how it stands. */
@Stable
internal class Backdrop {
    /** Today's list, which carries the landscape away with it. Null while another section is open. */
    var list by mutableStateOf<LazyListState?>(null)
    var sun by mutableStateOf(false)
}

internal val LocalBackdrop = staticCompositionLocalOf { Backdrop() }

/** How high it is. Today's first line stands in front of it. */
internal val BACKDROP = 216.dp

@Composable
internal fun Landscape(backdrop: Backdrop) {
    val list = backdrop.list ?: return
    val colors = Zh.colors
    val printed = Zh.look.printed
    val art = imageResource(mountains(Zh.look))
    val noise = imageResource(Res.drawable.grain)
    val grain = remember(noise) { ShaderBrush(ImageShader(noise, TileMode.Repeated, TileMode.Repeated)) }
    val up by animateFloatAsState(if (backdrop.sun) 0f else 1.5f, if (Zh.still) snap() else tween(1400, easing = Ease), label = "sun")
    Canvas(Modifier.fillMaxSize().clearAndSetSemantics {}) {
        val high = BACKDROP.toPx()
        val gone = if (list.firstVisibleItemIndex > 0) high else list.firstVisibleItemScrollOffset.toFloat()
        if (gone < high) clipRect(bottom = high - gone) {
            translate(top = -gone) { mountainScene(Size(size.width, high), colors, printed, art, grain, up, wide = 820.dp.toPx(), radius = 46.dp.toPx(), fade = 84.dp.toPx()) }
        }
    }
}
