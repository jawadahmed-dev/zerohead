package app.zerohead.mobile.theme

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.zerohead.mobile.lib.AgentsState
import app.zerohead.mobile.parts.PressIndication
import app.zerohead.mobile.resources.Res
import app.zerohead.mobile.resources.figtree
import app.zerohead.mobile.resources.newsreader
import app.zerohead.mobile.resources.plex_mono
import org.jetbrains.compose.resources.Font

/** The web's text sizes at phone width: one of its pixels is one sp here. None has a colour. */
@Immutable
class Type(
    /** A screen's sentence (`.say`). */
    val say: TextStyle,
    /** Under it (`.sub`). */
    val sub: TextStyle,
    /** The name of a part of a screen (`.label`). */
    val label: TextStyle,
    val body: TextStyle,
    val strong: TextStyle,
    val small: TextStyle,
    val button: TextStyle,
    /** What is typed: 16, or an iPhone would have zoomed in on the web. */
    val field: TextStyle,
    val code: TextStyle,
    val ticketTitle: TextStyle,
    val ticketTitleLong: TextStyle,
    /** The name in a card's head in Settings. */
    val cardTitle: TextStyle,
    /** Money and other big numbers. */
    val figure: TextStyle,
)

@Immutable
class Look(val design: Design, val dark: Boolean) {
    val alpine: Boolean get() = design == Design.ALPINE
}

private val LocalColors = staticCompositionLocalOf<Colors> { error("no theme") }
private val LocalType = staticCompositionLocalOf<Type> { error("no theme") }
private val LocalLook = staticCompositionLocalOf<Look> { error("no theme") }
private val LocalInk = compositionLocalOf { Color.Unspecified }
private val LocalStill = staticCompositionLocalOf { false }
private val LocalPageColors = staticCompositionLocalOf<Colors> { error("no theme") }

object Zh {
    val colors: Colors @Composable get() = LocalColors.current
    val type: Type @Composable get() = LocalType.current
    val look: Look @Composable get() = LocalLook.current

    /** The colour text and icons have here unless they name one, as `color` is inherited on the web. */
    val ink: Color @Composable get() = LocalInk.current

    /** The owner asked the phone for less motion: nothing moves. */
    val still: Boolean @Composable get() = LocalStill.current
}

/** The app's easing: `cubic-bezier(0.16, 1, 0.3, 1)`. */
val Ease = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)

@Composable
fun ZeroheadTheme(
    design: Design = Design.CLASSIC,
    dark: Boolean = isSystemInDarkTheme(),
    state: AgentsState? = null,
    still: Boolean = false,
    content: @Composable () -> Unit,
) {
    val theme = when (design) {
        Design.CLASSIC -> if (dark) ClassicDark else ClassicLight
        Design.ALPINE -> if (dark) AlpineDark else AlpineLight
    }
    val wanted = theme.surfaces(state)
    // Another state fades over. Another theme is there at once.
    val colors = androidx.compose.runtime.key(theme) {
        val spec = if (still) snap<Color>() else tween(500, easing = Ease)
        val page by animateColorAsState(wanted.page, spec, "page")
        val side by animateColorAsState(wanted.side, spec, "side")
        val raised by animateColorAsState(wanted.raised, spec, "raised")
        remember(theme) { Colors(theme) { Surfaces(page, side, raised) } }
    }
    val look = remember(design, dark) { Look(design, dark) }
    val type = rememberType(design)
    CompositionLocalProvider(
        LocalLook provides look,
        LocalType provides type,
        LocalStill provides still,
        LocalPageColors provides colors,
    ) { Painted(colors, content) }
}

@Composable
private fun Painted(colors: Colors, content: @Composable () -> Unit) {
    val selection = remember(colors) { TextSelectionColors(colors.text, colors.light.copy(alpha = 0.34f)) }
    val press = remember(colors) { PressIndication(colors.hover, colors.text) }
    CompositionLocalProvider(
        LocalColors provides colors,
        LocalInk provides colors.text,
        LocalTextSelectionColors provides selection,
        LocalIndication provides press,
        content = content,
    )
}

/** Another colour for the words and icons inside. */
@Composable
fun Ink(color: Color, content: @Composable () -> Unit) = CompositionLocalProvider(LocalInk provides color, content = content)

/** A dialog's paper: the theme's raised surface in Classic, pine in Alpine (`[data-paper="ticket"]`). */
@Composable
fun TicketPaper(content: @Composable () -> Unit) = if (Zh.look.alpine) Painted(PinePaper, content) else content()

/** The top of the app: the theme's side in Classic, pine in Alpine (`.side`). */
@Composable
fun SidePaper(content: @Composable () -> Unit) = if (Zh.look.alpine) Painted(PineSide, content) else content()

/** A menu opened from the top has the page's colours again. */
@Composable
fun PagePaper(content: @Composable () -> Unit) = Painted(LocalPageColors.current, content)

@Composable
private fun rememberType(design: Design): Type {
    val figtree = FontFamily(
        listOf(400, 500, 600, 650, 700).map {
            Font(Res.font.figtree, FontWeight(it), variationSettings = FontVariation.Settings(FontVariation.weight(it)))
        },
    )
    val newsreader = FontFamily(
        listOf(400, 500).map {
            Font(Res.font.newsreader, FontWeight(it), variationSettings = FontVariation.Settings(FontVariation.weight(it)))
        },
    )
    val mono = FontFamily(Font(Res.font.plex_mono))
    return remember(design, figtree, newsreader, mono) {
        val alpine = design == Design.ALPINE
        // A line keeps its whole height at the top and the bottom of a text too, as on the web.
        val whole = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None)
        // Figures all have one width, so times and costs line up and do not jump.
        val body = TextStyle(fontFamily = figtree, fontSize = if (alpine) 15.sp else 14.5.sp, lineHeight = 1.5.em, fontFeatureSettings = "tnum", lineHeightStyle = whole)
        val title = TextStyle(fontFamily = newsreader, fontWeight = FontWeight(500), lineHeightStyle = whole)
        Type(
            say = if (alpine) {
                title.copy(fontSize = 36.sp, lineHeight = 1.09.em, letterSpacing = (-0.04).em)
            } else {
                title.copy(fontWeight = FontWeight(400), fontSize = 27.sp, lineHeight = 1.12.em, letterSpacing = (-0.015).em)
            },
            sub = body.copy(fontSize = 15.5.sp),
            label = if (alpine) {
                body.copy(fontSize = 19.sp, fontWeight = FontWeight(650), letterSpacing = (-0.025).em)
            } else {
                body.copy(fontSize = 13.sp, fontWeight = FontWeight(500))
            },
            body = body,
            strong = body.copy(fontSize = 15.sp, fontWeight = FontWeight(650), lineHeight = 1.4.em),
            small = body.copy(fontSize = 13.sp, lineHeight = 1.4.em),
            button = body.copy(fontSize = 13.5.sp, fontWeight = FontWeight(600), lineHeight = 1.25.em),
            field = body.copy(fontSize = 16.sp, lineHeight = 1.4.em),
            code = body.copy(fontFamily = mono, fontSize = 13.sp, lineHeight = 1.5.em),
            ticketTitle = title.copy(fontSize = 27.sp, lineHeight = 1.14.em, letterSpacing = (-0.02).em),
            ticketTitleLong = title.copy(fontSize = 20.sp, lineHeight = 1.2.em, letterSpacing = (-0.01).em),
            cardTitle = body.copy(fontSize = 14.sp, fontWeight = FontWeight(600), lineHeight = 1.43.em),
            figure = title.copy(fontSize = 34.sp, lineHeight = 1.15.em, letterSpacing = (-0.03).em, fontFeatureSettings = "tnum"),
        )
    }
}
