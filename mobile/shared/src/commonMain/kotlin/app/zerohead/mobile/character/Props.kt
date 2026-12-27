package app.zerohead.mobile.character

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/* What the characters hold and what stands around them. */

internal val INK = Color(0xFF1D1A20)
private val TEAR = Color(0xFF7CC4EE)
private val PAPER = Color(0xFFFBF7EE)
private val RULE = Color(0xFFB9B0A2)
private val CONFETTI = listOf(Color(0xFFF26B5B), Color(0xFFF4B93E), Color(0xFF4FB36B), Color(0xFF3F9BF5), Color(0xFFB07BF2))
private val SIDES = floatArrayOf(-1f, 1f)

/** Draws a letter: its text, where it stands, its size and its colour. A `?` stands by its middle, a `z` on its line. */
internal typealias Letter = (text: String, x: Float, y: Float, size: Float, color: Color) -> Unit

internal fun Pen.drop(x: Float, y: Float, size: Float) {
    begin()
    path.moveTo(x, y - 5.5f * size)
    path.quadraticTo(x + 4.6f * size, y + 1.5f, x, y + 3.4f * size)
    path.quadraticTo(x - 4.6f * size, y + 1.5f, x, y - 5.5f * size)
    fill(TEAR)
}

/** A speech bubble whose point goes from [from] down to [to]. */
private fun Pen.bubble(x: Float, y: Float, w: Float, h: Float, from: Float, to: Float) {
    box(x, y, w, h, 8f, PAPER)
    stroke(INK, 2f)
    begin()
    path.moveTo(from, y + h - 1.2f)
    path.lineTo(to, y + h + 6)
    path.lineTo(from + 7, y + h - 1.2f)
    fill(PAPER)
    stroke(INK, 2f)
    box(from + 0.6f, y + h - 3, 6f, 2.6f, 0f, PAPER)
}

/** Drawn before the paws, so the paws hold it. */
internal fun Pen.behind(mood: Mood, t: Float, text: Color) = saved {
    when (mood) {
        Mood.THINK -> listOf(Triple(84f, 22f, 2.6f), Triple(92f, 12f, 4f), Triple(103f, -1f, 8f)).forEachIndexed { i, (x, y, r) ->
            alpha = (turn(t, 3f) * 5 - i).coerceIn(0f, 1f)
            circle(x, y + sin(t * 2 + i) * 1.2f, r, PAPER)
            stroke(INK, 1.8f)
        }
        Mood.READ -> {
            translate(50f, 86f)
            scale(1.18f)
            box(-27f, -13f, 54f, 26f, 3f, Color(0xFFC9564A))
            for (side in SIDES) {
                begin()
                path.moveTo(0f, -10f)
                path.quadraticTo(side * 12, -17f, side * 24, -12f)
                path.lineTo(side * 24, 9f)
                path.quadraticTo(side * 12, 4f, 0f, 11f)
                fill(PAPER)
            }
            for (side in SIDES) for (y in floatArrayOf(-7f, -2f, 3f)) line(side * 5, y, side * 19, y - 1.5f, RULE, 1.3f)
            // Now and then a page is turned.
            val at = turn(t, 3.4f)
            if (at > 0.82f) {
                val x = cos((at - 0.82f) / 0.18f * PI.toFloat())
                begin()
                path.moveTo(0f, -10f)
                path.quadraticTo(x * 12, -21f, x * 24, -14f)
                path.lineTo(x * 24, 7f)
                path.quadraticTo(x * 12, 1f, 0f, 11f)
                fill(Color.White)
                stroke(RULE, 1.3f)
            }
        }
        Mood.WRITE -> {
            translate(52f, 90f)
            scale(1.25f)
            rotate(-0.05f)
            box(-26f, -11f, 50f, 19f, 2f, PAPER)
            stroke(Color(0xFFCFC6B6), 1.2f)
            val lines = turn(t, 4f) * 3
            for (i in 0..2) {
                val long = (lines - i).coerceIn(0f, 1f) * 36
                if (long > 0) line(-20f, -6f + i * 5, -20 + long, -6f + i * 5, Color(0xFF6B7BD6), 1.7f)
            }
        }
        Mood.BUILD -> {
            translate(50f, 88f)
            scale(1.15f)
            begin()
            path.moveTo(-24f, -17f)
            path.lineTo(24f, -17f)
            path.lineTo(27f, 8f)
            path.lineTo(-27f, 8f)
            fill(Color(0xFFCFD4DC))
            box(-31f, 6f, 62f, 5f, 2.5f, Color(0xFFAAB1BD))
            circle(0f, -5f, 3.4f, Color(0xFF8D95A3))
        }
        Mood.TIRED -> {
            translate(94f, 16f)
            rotate(0.12f)
            box(-13f, -7f, 24f, 14f, 3.5f, Color.Transparent)
            stroke(text, 2.2f)
            box(12f, -3f, 3f, 6f, 1f, text)
            if (sin(t * 4) > -0.3f) box(-10f, -4f, 4.5f, 8f, 1f, Color(0xFFE5533D))
        }
        Mood.BROKE -> {
            translate(50f, 88f)
            scale(1.15f)
            begin()
            path.moveTo(-17f, -10f)
            path.quadraticTo(-25f, 12f, 0f, 13f)
            path.quadraticTo(25f, 12f, 17f, -10f)
            fill(Color(0xFF8A5A3C))
            ellipse(0f, -10f, 17f, 4.5f, Color(0xFF5F3B26))
            circle(0f, 1f, 2.6f, Color(0xFFE2B34A))
        }
        else -> Unit
    }
}

internal fun Pen.before(mood: Mood, t: Float, p: Pose, text: Color, letter: Letter) = saved {
    when (mood) {
        Mood.SEARCH -> {
            val x = p.rightX + 3
            val y = p.rightY - 13
            line(x, y + 10, x - 1, y + 3, Color(0xFF7A4B2C), 5f)
            circle(x - 2, y - 9, 12.5f, Color(210, 235, 255, 107))
            stroke(Color(0xFF4A4F5C), 3.6f)
            begin()
            path.addArc(Rect(x - 10.5f, y - 17.5f, x + 6.5f, y - 0.5f), 3.5f * DEGREES, DEGREES)
            stroke(Color.White.copy(alpha = 0.9f), 2f)
        }
        Mood.WRITE -> {
            translate(p.rightX - 3, p.rightY + 2)
            rotate(0.62f)
            box(-2.6f, -27f, 5.2f, 22f, 0f, Color(0xFFF2B533))
            box(-2.6f, -31f, 5.2f, 5f, 1.5f, Color(0xFFEF7F8F))
            begin()
            path.moveTo(-2.6f, -5f)
            path.lineTo(2.6f, -5f)
            path.lineTo(0f, 2f)
            fill(Color(0xFFF3DCB4))
        }
        Mood.ASK -> {
            bubble(84f, -6f, 32f, 20f, 90f, 87f)
            for (i in 0..2) circle(92f + i * 8, 4 - max(0f, sin(t * 7 - i)) * 2.6f, 2f, INK)
        }
        Mood.NEEDS -> {
            translate(18f, 4f)
            scale(1 + sin(t * 5) * 0.07f)
            rotate(-0.1f)
            bubble(-20f, -15f, 25f, 24f, -6f, 6f)
            letter("?", -7.5f, -2.2f, 19f, Color(0xFFC8462F))
        }
        Mood.DONE -> for (i in 0..13) {
            val at = (turn(t, 2.2f) + i * 0.071f) % 1
            saved {
                alpha = 1 - at
                translate(50 + cos(i * 2.4f) * (16 + at * 48), 16 + sin(i * 2.4f) * 20 - at * 22 + at * at * 66)
                rotate(t * 4 + i)
                box(-2.6f, -1.6f, 5.2f, 3.2f, 0f, CONFETTI[i % CONFETTI.size])
            }
        }
        Mood.TIRED -> {
            val at = turn(t, 1.9f)
            alpha = 1 - at * 0.8f
            drop(22 - at * 3, 26 + at * 22, 1.05f)
        }
        // A moth out of the empty purse.
        Mood.BROKE -> {
            val wing = abs(sin(t * 22))
            translate(54 + sin(t * 1.7f) * 32, 20 + sin(t * 2.9f) * 9)
            for (side in SIDES) ellipse(side * 4.4f * (0.35f + wing * 0.65f), -1f, 5 * (0.3f + wing * 0.7f), 3.8f, side * 0.5f, Color(0xFFB7A58C))
            box(-1.2f, -4f, 2.4f, 8f, 1.2f, Color(0xFF6D5C47))
        }
        Mood.SLEEP -> for (i in 0..2) {
            val at = (turn(t, 3.6f) + i / 3f) % 1
            letter("z", 82 + at * 18 + sin(at * 7) * 2, 26 - at * 34, 9 + at * 10, text.copy(alpha = text.alpha * min(1f, sin(at * PI.toFloat()))))
        }
        else -> Unit
    }
}
