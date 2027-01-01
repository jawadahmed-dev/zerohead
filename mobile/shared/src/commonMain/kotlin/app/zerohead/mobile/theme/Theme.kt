package app.zerohead.mobile.theme

import androidx.compose.animation.core.CubicBezierEasing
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
import app.zerohead.mobile.parts.PressIndication
import app.zerohead.mobile.resources.Res
import app.zerohead.mobile.resources.anton
import app.zerohead.mobile.resources.bricolage
import app.zerohead.mobile.resources.figtree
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
    /** What somebody needs, on its card (`.slip-say`). */
    val slip: TextStyle,
    /** Money and other big numbers. */
    val figure: TextStyle,
)

@Immutable
class Look(val dark: Boolean, val choice: LookChoice) {
    /** Photocopy: no round corner but the characters' own, and everybody is a copy. */
    val printed: Boolean get() = choice == LookChoice.PHOTOCOPY
}

private val LocalColors = staticCompositionLocalOf<Colors> { error("no theme") }
private val LocalType = staticCompositionLocalOf<Type> { error("no theme") }
private val LocalLook = staticCompositionLocalOf<Look> { error("no theme") }
private val LocalInk = compositionLocalOf { Color.Unspecified }
private val LocalStill = staticCompositionLocalOf { false }
private val LocalMouse = staticCompositionLocalOf { false }

object Zh {
    val colors: Colors @Composable get() = LocalColors.current
    val type: Type @Composable get() = LocalType.current
    val look: Look @Composable get() = LocalLook.current

    /** The colour text and icons have here unless they name one, as `color` is inherited on the web. */
    val ink: Color @Composable get() = LocalInk.current

    /** The owner asked the phone for less motion: nothing moves. */
    val still: Boolean @Composable get() = LocalStill.current

    /** The desktop app: a mouse and a keyboard, a wide window, and things to press as small as on the web. */
    val desk: Boolean @Composable get() = LocalMouse.current
}

/** The app's easing: `cubic-bezier(0.16, 1, 0.3, 1)`. */
val Ease = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)

@Composable
fun ZeroheadTheme(dark: Boolean = isSystemInDarkTheme(), choice: LookChoice = LookChoice.ASHFALL, still: Boolean = false, desk: Boolean = false, content: @Composable () -> Unit) {
    val look = remember(dark, choice) { Look(dark, choice) }
    val type = rememberType(look.printed, desk)
    val colors = colorsOf(look)
    CompositionLocalProvider(LocalLook provides look, LocalType provides type, LocalStill provides still, LocalMouse provides desk) {
        Painted(colors, content)
    }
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

private fun colorsOf(look: Look) = if (look.printed) if (look.dark) PhotocopyDark else PhotocopyLight else if (look.dark) AshfallDark else AshfallLight

/**
 * What floats over the page in a window is raised itself. Then what is a [Colors.page] in it is the
 * surface it stands on, and what is [Colors.raised] is one step back. Off, and in a dialog, all is as usual.
 */
@Composable
internal fun Turned(on: Boolean, content: @Composable () -> Unit) {
    val look = Zh.look
    Painted(remember(look, on) { colorsOf(look).let { if (on) it.turned() else it } }, content)
}

/** Another colour for the words and icons inside. */
@Composable
fun Ink(color: Color, content: @Composable () -> Unit) = CompositionLocalProvider(LocalInk provides color, content = content)

@Composable
private fun rememberType(printed: Boolean, desk: Boolean): Type {
    val figtree = FontFamily(
        listOf(400, 500, 600, 650, 700).map {
            Font(Res.font.figtree, FontWeight(it), variationSettings = FontVariation.Settings(FontVariation.weight(it)))
        },
    )
    // Each has one weight, given as the one that is asked for, so that nothing thickens it.
    val titles = FontFamily(Font(if (printed) Res.font.anton else Res.font.bricolage, FontWeight(600)))
    val mono = FontFamily(Font(Res.font.plex_mono))
    return remember(figtree, titles, mono, desk) {
        // A line keeps its whole height at the top and the bottom of a text too, as on the web.
        val whole = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None)
        // Figures all have one width, so times and costs line up and do not jump.
        val body = TextStyle(fontFamily = figtree, fontSize = 15.sp, lineHeight = 1.5.em, fontFeatureSettings = "tnum", lineHeightStyle = whole)
        val title = TextStyle(fontFamily = titles, fontWeight = FontWeight(600), letterSpacing = if (printed) 0.005.em else (-0.012).em, lineHeightStyle = whole)
        Type(
            say = title.copy(fontSize = if (desk) 34.sp else 28.sp, lineHeight = 1.12.em),
            sub = body.copy(fontSize = 15.5.sp),
            label = title.copy(fontSize = 19.sp, lineHeight = 1.3.em),
            body = body,
            strong = body.copy(fontSize = 15.sp, fontWeight = FontWeight(650), lineHeight = 1.4.em),
            small = body.copy(fontSize = 13.sp, lineHeight = 1.4.em),
            button = body.copy(fontSize = 13.5.sp, fontWeight = FontWeight(600), lineHeight = 1.25.em),
            field = body.copy(fontSize = if (desk) 15.sp else 16.sp, lineHeight = 1.4.em),
            code = body.copy(fontFamily = mono, fontSize = 13.sp, lineHeight = 1.5.em),
            ticketTitle = title.copy(fontSize = if (desk) 27.sp else 25.sp, lineHeight = 1.16.em),
            ticketTitleLong = title.copy(fontSize = 20.sp, lineHeight = 1.2.em),
            cardTitle = title.copy(fontSize = 16.sp, lineHeight = 1.35.em),
            slip = title.copy(fontSize = 19.sp, lineHeight = 1.3.em),
            figure = title.copy(fontSize = 34.sp, lineHeight = 1.15.em, fontFeatureSettings = "tnum"),
        )
    }
}
