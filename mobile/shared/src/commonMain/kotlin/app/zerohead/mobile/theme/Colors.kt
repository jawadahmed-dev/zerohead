package app.zerohead.mobile.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver

/**
 * One theme of base camp in `design/tokens.css`, under the names it has there. `TokensTest` fails when
 * a colour differs, so change it there first. The sun ([needsDisc]) and [light] are only for what needs
 * the owner, always with a number or words, and [water] only for running work.
 */
@Immutable
class Colors(
    val page: Color,
    val side: Color,
    val raised: Color,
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
    val sky: Color,
    val sceneGround: Color,
    val overlay: Color,
    val needsDisc: Color,
    val needsDiscText: Color,
) {
    /** The sky behind a dialog's ridge. [calm] is the one for what stops or goes. */
    internal fun ticketSky(calm: Boolean): Color = if (calm) sky.copy(alpha = 0.6f).compositeOver(raised) else sky
}

/** What stands on the ground of the landscape, and the sun over it: the same in light and dark. */
object Pine {
    val pineText = Color(0xFFF4F7EF)
    val pineMuted = Color(0xFFC2D9CD)
    val sun = Color(0xFFE85A30)
}

val CampDark = Colors(
    page = Color(0xFF0F211D),
    side = Color(0xFF0B1A17),
    raised = Color(0xFF18302A),
    hover = Color(234, 242, 236, 15),
    current = Color(234, 242, 236, 26),
    line = Color(234, 242, 236, 33),
    text = Color(0xFFEAF2EC),
    textSecondary = Color(0xFFA9C2B7),
    textMuted = Color(0xFFA9C2B7),
    water = Color(0xFF7FCDB9),
    light = Color(0xFFFF9F7C),
    done = Color(0xFF8FCE5C),
    action = Color(0xFFBFE6CD),
    actionText = Color(0xFF0F211D),
    actionHover = Color(0xFFD9F3E2),
    fieldLine = Color(0xFF7C968B),
    sky = Color(0xFF16343C),
    sceneGround = Color(0xFF0C2A23),
    overlay = Color(4, 12, 10, 178),
    needsDisc = Color(0xFFF2683A),
    needsDiscText = Color(0xFF0C211B),
)

val CampLight = Colors(
    page = Color(0xFFF6F9F5),
    side = Color(0xFFE6EEE7),
    raised = Color(0xFFFFFFFF),
    hover = Color(20, 50, 42, 13),
    current = Color(20, 50, 42, 26),
    line = Color(20, 50, 42, 33),
    text = Color(0xFF14322A),
    textSecondary = Color(0xFF456059),
    textMuted = Color(0xFF456059),
    water = Color(0xFF1C7365),
    light = Color(0xFFA33710),
    done = Color(0xFF2F6115),
    action = Color(0xFF14513F),
    actionText = Color(0xFFFFFFFF),
    actionHover = Color(0xFF0D3E30),
    fieldLine = Color(0xFF6B8278),
    sky = Color(0xFFCFE5E4),
    sceneGround = Color(0xFF10352E),
    overlay = Color(20, 50, 42, 107),
    needsDisc = Color(0xFFF2683A),
    needsDiscText = Color(0xFF0C211B),
)
