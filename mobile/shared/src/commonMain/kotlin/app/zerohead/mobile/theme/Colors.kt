package app.zerohead.mobile.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import app.zerohead.mobile.lib.AgentsState

/** The three surfaces that the agents' state tints. */
@Immutable
data class Surfaces(val page: Color, val side: Color, val raised: Color)

/**
 * One theme of `design/tokens.css`, under the names it has there. `TokensTest` fails when a colour
 * differs, so change it there first. Amber ([light]) is only for what needs the owner and [water]
 * only for running work.
 */
@Immutable
class ThemeColors(
    val working: Surfaces,
    val quiet: Surfaces,
    val needs: Surfaces,
    val stopped: Surfaces,
    val hover: Color,
    val current: Color,
    val line: Color,
    val text: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val water: Color,
    val light: Color,
    val done: Color,
    val action: Color,
    val actionText: Color,
    val actionHover: Color,
    val fieldLine: Color,
    val overlay: Color,
    val editorial: Color,
) {
    fun surfaces(state: AgentsState?): Surfaces = when (state) {
        AgentsState.QUIET -> quiet
        AgentsState.NEEDS -> needs
        AgentsState.STOPPED -> stopped
        AgentsState.WORKING, null -> working
    }
}

/** The pine rail, the pine dialogs of Alpine and the dot of the mark: the same in light and dark. */
object Pine {
    val pine = Color(0xFF10362F)
    val pineText = Color(0xFFF4F7EF)
    val pineMuted = Color(0xFFC2D9CD)
    val pineCurrent = Color(0xFF29574C)
    val pineWater = Color(0xFF8CD7BE)
    val pineLight = Color(0xFFFFCE91)
    val pineDone = Color(0xFFA9DD74)
    val pineSky = Color(0xFFE9EFE0)
    val pineSkyCalm = Color(0xFF8FA79D)
    val sun = Color(0xFFE85A30)
}

/** What is drawn with: a theme with the surfaces of now, which fade over when the state changes. */
@Stable
class Colors internal constructor(theme: ThemeColors, private val surfaces: () -> Surfaces) {
    val page: Color get() = surfaces().page
    val side: Color get() = surfaces().side
    val raised: Color get() = surfaces().raised
    val hover = theme.hover
    val current = theme.current
    val line = theme.line
    val text = theme.text
    val textSecondary = theme.textSecondary
    val textMuted = theme.textMuted
    val water = theme.water
    val light = theme.light
    val done = theme.done
    val action = theme.action
    val actionText = theme.actionText
    val actionHover = theme.actionHover
    val fieldLine = theme.fieldLine
    val overlay = theme.overlay
    val editorial = theme.editorial
}

/** The sky behind a dialog's ridge. [calm] is the one for what stops or goes. */
internal fun ticketSky(design: Design, dark: Boolean, colors: Colors, calm: Boolean): Color = when {
    design == Design.ALPINE -> if (calm) Pine.pineSkyCalm else Pine.pineSky
    else -> colors.text.copy(alpha = if (dark) 0.20f else 0.09f).compositeOver(colors.raised)
}

val ClassicDark = ThemeColors(
    working = Surfaces(Color(0xFF191917), Color(0xFF141412), Color(0xFF272623)),
    quiet = Surfaces(Color(0xFF16171A), Color(0xFF111215), Color(0xFF242529)),
    needs = Surfaces(Color(0xFF1B1A17), Color(0xFF151412), Color(0xFF292723)),
    stopped = Surfaces(Color(0xFF111214), Color(0xFF0C0D0F), Color(0xFF1F2023)),
    hover = Color(236, 231, 220, 15),
    current = Color(236, 231, 220, 23),
    line = Color(236, 231, 220, 31),
    text = Color(0xFFECE7DC),
    textSecondary = Color(0xFFC2BCAF),
    textMuted = Color(0xFFA8A295),
    water = Color(0xFF9FCDC4),
    light = Color(0xFFE9A43E),
    done = Color(0xFF8FCE5C),
    action = Color(0xFFECE7DC),
    actionText = Color(0xFF191917),
    actionHover = Color(0xFFFBF7EE),
    fieldLine = Color(0xFF7A756C),
    overlay = Color(8, 8, 7, 178),
    editorial = Color(0xFFE9A43E),
)

val ClassicLight = ThemeColors(
    working = Surfaces(Color(0xFFF3F1EC), Color(0xFFE9E6DF), Color(0xFFFCFBF8)),
    quiet = Surfaces(Color(0xFFF1F2F3), Color(0xFFE7E8EA), Color(0xFFFBFBFC)),
    needs = Surfaces(Color(0xFFF4F1EA), Color(0xFFEAE6DD), Color(0xFFFDFBF7)),
    stopped = Surfaces(Color(0xFFECEEEF), Color(0xFFE2E4E6), Color(0xFFF7F8F9)),
    hover = Color(29, 28, 25, 13),
    current = Color(29, 28, 25, 20),
    line = Color(29, 28, 25, 31),
    text = Color(0xFF1D1C19),
    textSecondary = Color(0xFF4A463F),
    textMuted = Color(0xFF5F5A50),
    water = Color(0xFF3C7F74),
    light = Color(0xFF824D06),
    done = Color(0xFF2F6115),
    action = Color(0xFF1D1C19),
    actionText = Color(0xFFF3F1EC),
    actionHover = Color(0xFF33312C),
    fieldLine = Color(0xFF7F7A70),
    overlay = Color(29, 28, 25, 102),
    editorial = Color(0xFF824D06),
)

val AlpineDark = ThemeColors(
    working = Surfaces(Color(0xFF152724), Color(0xFF10231F), Color(0xFF1D3430)),
    quiet = Surfaces(Color(0xFF132422), Color(0xFF10211F), Color(0xFF1A302D)),
    needs = Surfaces(Color(0xFF1D2B25), Color(0xFF17231F), Color(0xFF25382F)),
    stopped = Surfaces(Color(0xFF101F1E), Color(0xFF0D1A19), Color(0xFF192D2B)),
    hover = Color(233, 238, 230, 15),
    current = Color(233, 238, 230, 23),
    line = Color(233, 238, 230, 31),
    text = Color(0xFFE9EEE6),
    textSecondary = Color(0xFFC6DAD0),
    textMuted = Color(0xFFB7CABE),
    water = Color(0xFF8CD7BE),
    light = Color(0xFFF4B869),
    done = Color(0xFF8FCE5C),
    action = Color(0xFFB4E4C4),
    actionText = Color(0xFF102F2B),
    actionHover = Color(0xFFD7F4DC),
    fieldLine = Color(0xFF839B91),
    overlay = Color(8, 8, 7, 178),
    editorial = Color(0xFFFFB294),
)

val AlpineLight = ThemeColors(
    working = Surfaces(Color(0xFFFAF9F3), Color(0xFFEDF0E8), Color(0xFFFFFEF9)),
    quiet = Surfaces(Color(0xFFF6F8F3), Color(0xFFE8EEE6), Color(0xFFFEFFF9)),
    needs = Surfaces(Color(0xFFFAF7EE), Color(0xFFEFECE1), Color(0xFFFFFDF6)),
    stopped = Surfaces(Color(0xFFF0F4EE), Color(0xFFE1E9E2), Color(0xFFF9FCF7)),
    hover = Color(21, 53, 46, 13),
    current = Color(21, 53, 46, 20),
    line = Color(21, 53, 46, 31),
    text = Color(0xFF15352E),
    textSecondary = Color(0xFF38554C),
    textMuted = Color(0xFF475E54),
    water = Color(0xFF247465),
    light = Color(0xFF854317),
    done = Color(0xFF2F6115),
    action = Color(0xFF185344),
    actionText = Color(0xFFFFFEF9),
    actionHover = Color(0xFF10362F),
    fieldLine = Color(0xFF728179),
    overlay = Color(21, 53, 46, 102),
    editorial = Color(0xFFA13A1E),
)

/** The top of the app and every dialog in Alpine: each role is a pine one (`.side`, `[data-paper]`). */
private val PineSurfaces = Surfaces(Pine.pine, Pine.pine, Pine.pine)
private val PineColors = ThemeColors(
    working = PineSurfaces,
    quiet = PineSurfaces,
    needs = PineSurfaces,
    stopped = PineSurfaces,
    hover = Pine.pineCurrent,
    current = Pine.pineCurrent,
    line = Pine.pineCurrent,
    text = Pine.pineText,
    textSecondary = Pine.pineText,
    textMuted = Pine.pineMuted,
    water = Pine.pineWater,
    light = Pine.pineLight,
    done = Pine.pineDone,
    action = Pine.pineText,
    actionText = Pine.pine,
    actionHover = Pine.pineMuted,
    fieldLine = Pine.pineMuted,
    overlay = AlpineDark.overlay,
    editorial = AlpineDark.editorial,
)

/** A dialog in Alpine. */
internal val PinePaper = Colors(PineColors) { PineSurfaces }

/** The top row in Alpine, whose raised surface is the current pine. */
internal val PineSide = PineSurfaces.copy(raised = Pine.pineCurrent).let { surfaces -> Colors(PineColors) { surfaces } }
