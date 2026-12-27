package app.zerohead.mobile.character

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

private val MOUTH = Color(0xFF5A1F2A)
private val TONGUE = Color(0xFFF28B95)
private val HAT = Color(0xFF5566C9)
private val HAT_FUR = Color(0xFFFBF7EE)

internal class Scene(
    val look: CharacterLook,
    val mood: Mood,
    val pose: Pose,
    /** Seconds. */
    val t: Float,
    /** In a list: the face is drawn a little larger, or it could not be read. */
    val small: Boolean,
    /** 1 open, 0 closed. */
    val blink: Float,
    val still: Boolean,
    /** The colour of the text around it, for what has no colour of its own. */
    val text: Color,
)

private val picture = Paint().apply { filterQuality = FilterQuality.Medium }

/** A picture of the whole 136 box, placed over it. */
private fun Pen.place(image: ImageBitmap, x: Float, y: Float) = saved {
    translate(x, y)
    scale(VIEW / image.width)
    canvas.drawImageRect(image, IntOffset.Zero, IntSize(image.width, image.height), IntOffset.Zero, IntSize(image.width, image.height), picture)
}

/** Draws into a square of [side] pixels. */
internal fun Pen.character(scene: Scene, coat: Coat, side: Float, letter: Letter) = saved {
    val p = scene.pose
    val t = scene.t
    val fur = scene.look.fur
    val frame = if (scene.still) 0 else (t * 5).toInt() % 3
    scale(side / VIEW)
    translate(LEFT, TOP)
    val big = if (scene.small) 1.3f else 1f

    ellipse(50 + p.dx, 98f, max(4f, 31 + p.dy * 0.7f), 3.6f, Color.Black.copy(alpha = 0.13f))

    saved {
        translate(50 + p.dx, 94 + p.dy)
        rotate(p.tilt * PI.toFloat() / 180)
        val breath = if (scene.still) 0f else sin(t * 2.1f) * 0.012f
        scale(p.sx - breath * 0.5f, p.sy + breath)
        translate(-50f, -94f)
        place(coat.body[frame], -LEFT, -TOP)

        val eyeY = scene.look.shape.eyes + p.lookY * 9
        val brow = hsl(fur.hue, fur.saturation, fur.light - 34)
        eye(p, -1, eyeY, big, scene.blink, brow)
        eye(p, 1, eyeY, big, scene.blink, brow)
        mouth(p, eyeY, big, scene.small)
        if (scene.mood == Mood.SLEEP) hat(scene.look.shape)
        if (scene.mood == Mood.FAILED) {
            val fall = turn(t, 2.4f)
            alpha = if (fall < 0.85f) 1f else (1 - fall) / 0.15f
            drop(50 + sin(-0.34f + p.lookX * 0.42f) * 39 - 3, eyeY + 7 + fall * 22, big)
        }
    }

    behind(scene.mood, t, scene.text)
    val size = if (scene.small) 1.12f else 1f
    for (left in booleanArrayOf(true, false)) saved {
        translate((if (left) p.leftX else p.rightX) + p.dx, (if (left) p.leftY else p.rightY) + p.dy * 0.9f)
        scale(size)
        place(coat.paw[frame], -50 - LEFT, -50 - TOP)
    }
    before(scene.mood, t, p, scene.text, letter)
}

/** The eyes sit on a ball: turned away they move to its side and get narrower. */
private fun Pen.eye(p: Pose, side: Int, y: Float, big: Float, blink: Float, brow: Color) {
    val angle = side * 0.34f + p.lookX * 0.42f
    val x = 50 + sin(angle) * 39
    val turned = cos(angle)
    val rx = 5 * big * p.eyeW * turned
    val ry = max(0.9f, 7.6f * big * p.eyeH * blink)

    ellipse(50 + sin(angle * 1.75f) * 38, y + 12, abs(6 * turned), 3.8f, Color.hsl(350f, 0.85f, 0.68f, (p.blush * 0.55f).coerceIn(0f, 1f)))

    if (p.laugh > 0.5f || p.asleep > 0.5f) {
        val bow = if (p.laugh > 0.5f) -7 * big else 5 * big
        val wide = 6 * big * turned
        begin()
        path.moveTo(x - wide, y - bow * 0.35f)
        path.quadraticTo(x, y + bow * 0.95f, x + wide, y - bow * 0.35f)
        stroke(INK, 3.2f * big)
    } else {
        saved {
            val lid = y - ry + p.lid * 2 * ry
            val slope = -p.lidSlope * side * 20
            begin()
            path.moveTo(x - 20, lid - slope)
            path.lineTo(x + 20, lid + slope)
            path.lineTo(x + 20, y + 30)
            path.lineTo(x - 20, y + 30)
            path.close()
            canvas.clipPath(path)
            ellipse(x, y, rx, ry, INK)
            if (ry > 3) {
                ellipse(x - rx * 0.28f + p.lookX * 1.4f, y - ry * 0.36f + p.lookY * 1.5f, rx * 0.34f, ry * 0.25f, Color.White)
                circle(x + rx * 0.32f + p.lookX, y + ry * 0.42f, rx * 0.17f, Color.White.copy(alpha = 0.6f))
            }
        }
    }

    if (p.brow > 0.05f) saved {
        alpha *= min(1f, p.brow)
        translate(x, y - 12.5f * big + p.browY)
        rotate(-p.browSlope * side)
        begin()
        path.moveTo(-5.4f * big * turned, 0.8f)
        path.quadraticTo(0f, -1.6f, 5.4f * big * turned, 0.8f)
        stroke(brow, 3.4f * big)
    }
}

private fun Pen.mouth(p: Pose, eyeY: Float, big: Float, small: Boolean) {
    val x = 50 + sin(p.lookX * 0.42f) * 39
    val y = eyeY + 14.5f * if (small) 1.1f else 1f
    val wide = p.mouthW * 0.72f * big
    if (p.mouthOpen > 0.12f) {
        val deep = p.mouthOpen * big
        begin()
        path.moveTo(x - wide, y)
        path.quadraticTo(x, y - 2 - if (p.smile < 0) 4 else 0, x + wide, y)
        path.quadraticTo(x + wide * 0.9f, y + 9 * deep, x, y + 10 * deep)
        path.quadraticTo(x - wide * 0.9f, y + 9 * deep, x - wide, y)
        fill(MOUTH)
        saved {
            canvas.clipPath(path)
            ellipse(x, y + 10 * deep, wide * 0.62f, 4.4f * deep, TONGUE)
        }
    } else {
        begin()
        path.moveTo(x - wide, y - p.smile * 1.6f)
        path.quadraticTo(x, y + p.smile * 6.4f * big, x + wide, y - p.smile * 1.6f)
        stroke(INK, 2.5f * big)
    }
    if (p.tongue > 0.5f) ellipse(x + wide * 0.55f, y + 3.2f, 2.9f * big, 3.8f * big, -0.25f, TONGUE)
}

private fun Pen.hat(shape: Shape) = saved {
    translate(if (shape == Shape.BUNNY) 50f else 46f, shape.hatY)
    rotate(-0.14f)
    begin()
    path.moveTo(-23f, 3f)
    path.quadraticTo(-8f, -34f, 34f, -13f)
    path.quadraticTo(15f, -13f, 21f, 3f)
    fill(HAT)
    box(-26f, 0f, 51f, 7f, 3.5f, HAT_FUR)
    circle(35f, -11f, 5f, HAT_FUR)
}
