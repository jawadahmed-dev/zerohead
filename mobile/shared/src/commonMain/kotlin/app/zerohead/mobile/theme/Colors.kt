package app.zerohead.mobile.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver

/**
 * One look in light or dark, from `design/tokens.css`, under the names it has there. `TokensTest` fails when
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
    val chart: List<Color>,
    val action: Color,
    val actionText: Color,
    val actionHover: Color,
    val fieldLine: Color,
    val sky: Color,
    val sceneGround: Color,
    val groundText: Color,
    val groundMuted: Color,
    val overlay: Color,
    val needsDisc: Color,
    val needsDiscText: Color,
) {
    /** With the page and what is raised in each other's place (`Turned`). */
    internal fun turned() = Colors(
        page = raised, side = raised, raised = page, hover = hover, current = current, line = line, text = text, textSecondary = textSecondary, textMuted = textMuted, water = water, light = light, done = done, chart = chart, action = action, actionText = actionText, actionHover = actionHover, fieldLine = fieldLine, sky = sky, sceneGround = sceneGround, groundText = groundText, groundMuted = groundMuted, overlay = overlay, needsDisc = needsDisc, needsDiscText = needsDiscText,
    )

    /** The sky behind a dialog's ridge. [calm] is the one for what stops or goes. */
    internal fun ticketSky(calm: Boolean): Color = if (calm) sky.copy(alpha = 0.6f).compositeOver(raised) else sky
}

val AshfallDark = Colors(
    page = Color(0xFF151413),
    side = Color(0xFF0E0D0D),
    raised = Color(0xFF22201E),
    hover = Color(235, 230, 223, 15),
    current = Color(235, 230, 223, 26),
    line = Color(235, 230, 223, 33),
    text = Color(0xFFEBE6DF),
    textSecondary = Color(0xFFB0A99F),
    textMuted = Color(0xFFAAA39A),
    water = Color(0xFF8FB3B0),
    light = Color(0xFFFF8A55),
    done = Color(0xFFA3B86C),
    chart = listOf(Color(0xFF83C9FF), Color(0xFFF3C36B), Color(0xFFCE90CE), Color(0xFF67B5A8), Color(0xFFED927C), Color(0xFFEEE5D6)),
    action = Color(0xFFEBE6DF),
    actionText = Color(0xFF151413),
    actionHover = Color(0xFFFFFAF2),
    fieldLine = Color(0xFF827B73),
    sky = Color(0xFF3A2E28),
    sceneGround = Color(0xFF0A0909),
    groundText = Color(0xFFEBE6DF),
    groundMuted = Color(0xFFB0A99F),
    overlay = Color(5, 4, 4, 189),
    needsDisc = Color(0xFFFF6A2B),
    needsDiscText = Color(0xFF150A05),
)

val AshfallLight = Colors(
    page = Color(0xFFF3F0EC),
    side = Color(0xFFE6E1DB),
    raised = Color(0xFFFDFBF8),
    hover = Color(33, 29, 26, 13),
    current = Color(33, 29, 26, 26),
    line = Color(33, 29, 26, 36),
    text = Color(0xFF211D1A),
    textSecondary = Color(0xFF554D46),
    textMuted = Color(0xFF5A524B),
    water = Color(0xFF3A6B67),
    light = Color(0xFF9C3508),
    done = Color(0xFF435810),
    chart = listOf(Color(0xFF174875), Color(0xFF865600), Color(0xFF792659), Color(0xFF006560), Color(0xFF9D402B), Color(0xFF282421)),
    action = Color(0xFF211D1A),
    actionText = Color(0xFFFDFBF8),
    actionHover = Color(0xFF3D3630),
    fieldLine = Color(0xFF7D746B),
    sky = Color(0xFFD9CFC5),
    sceneGround = Color(0xFF211D1A),
    groundText = Color(0xFFEBE6DF),
    groundMuted = Color(0xFFB0A99F),
    overlay = Color(33, 29, 26, 112),
    needsDisc = Color(0xFFFF6A2B),
    needsDiscText = Color(0xFF150A05),
)

val PhotocopyDark = Colors(
    page = Color(0xFF0D0D0D),
    side = Color(0xFF000000),
    raised = Color(0xFF1D1D1C),
    hover = Color(242, 239, 230, 18),
    current = Color(242, 239, 230, 31),
    line = Color(242, 239, 230, 51),
    text = Color(0xFFF2EFE6),
    textSecondary = Color(0xFFB1AEA5),
    textMuted = Color(0xFFA8A59C),
    water = Color(0xFFF2EFE6),
    light = Color(0xFFFF7E74),
    done = Color(0xFFF2EFE6),
    chart = listOf(Color(0xFFF2EFE6), Color(0xFF80ADD6), Color(0xFFE6B56B), Color(0xFFBC92C4), Color(0xFF99D2C9), Color(0xFFABABAB)),
    action = Color(0xFFF2EFE6),
    actionText = Color(0xFF0D0D0D),
    actionHover = Color(0xFFFFFFFF),
    fieldLine = Color(0xFF85827A),
    sky = Color(0xFF141414),
    sceneGround = Color(0xFF000000),
    groundText = Color(0xFFF2EFE6),
    groundMuted = Color(0xFFB1AEA5),
    overlay = Color(0, 0, 0, 199),
    needsDisc = Color(0xFFFF3B2F),
    needsDiscText = Color(0xFF0D0000),
)

val PhotocopyLight = Colors(
    page = Color(0xFFF4F2EC),
    side = Color(0xFFE6E3DA),
    raised = Color(0xFFFFFEFA),
    hover = Color(13, 13, 13, 15),
    current = Color(13, 13, 13, 28),
    line = Color(13, 13, 13, 56),
    text = Color(0xFF0D0D0D),
    textSecondary = Color(0xFF45433E),
    textMuted = Color(0xFF4D4B45),
    water = Color(0xFF0D0D0D),
    light = Color(0xFFA1120A),
    done = Color(0xFF0D0D0D),
    chart = listOf(Color(0xFF0D0D0D), Color(0xFF265989), Color(0xFF845309), Color(0xFF672E77), Color(0xFF005753), Color(0xFF646464)),
    action = Color(0xFF0D0D0D),
    actionText = Color(0xFFF4F2EC),
    actionHover = Color(0xFF33312D),
    fieldLine = Color(0xFF77746B),
    sky = Color(0xFFE9E6DC),
    sceneGround = Color(0xFF0D0D0D),
    groundText = Color(0xFFF2EFE6),
    groundMuted = Color(0xFFB1AEA5),
    overlay = Color(13, 13, 13, 128),
    needsDisc = Color(0xFFFF3B2F),
    needsDiscText = Color(0xFF0D0000),
)
