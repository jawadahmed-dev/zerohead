package app.zerohead.mobile.character

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.PaintingStyle
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin

/** A canvas in the way of the web's, so the drawings read the same in both. */
internal class Pen {
    lateinit var canvas: Canvas
    private val paint = Paint().apply {
        isAntiAlias = true
        strokeCap = StrokeCap.Round
        strokeJoin = StrokeJoin.Round
    }
    val path = Path()
    var alpha = 1f

    /** Whatever is moved, turned or faded inside is as before after it. */
    inline fun saved(draw: () -> Unit) {
        val before = alpha
        canvas.save()
        draw()
        canvas.restore()
        alpha = before
    }

    fun translate(x: Float, y: Float) = canvas.translate(x, y)

    fun scale(x: Float, y: Float = x) = canvas.scale(x, y)

    /** In radians. */
    fun rotate(angle: Float) = canvas.rotate(angle * DEGREES)

    fun begin() = path.reset()

    fun fill(color: Color) {
        paint.style = PaintingStyle.Fill
        paint.color = color.copy(alpha = color.alpha * alpha)
        canvas.drawPath(path, paint)
    }

    fun stroke(color: Color, width: Float) {
        paint.style = PaintingStyle.Stroke
        paint.strokeWidth = width
        paint.color = color.copy(alpha = color.alpha * alpha)
        canvas.drawPath(path, paint)
    }

    fun line(x: Float, y: Float, toX: Float, toY: Float, color: Color, width: Float) {
        begin()
        path.moveTo(x, y)
        path.lineTo(toX, toY)
        stroke(color, width)
    }

    fun ellipse(x: Float, y: Float, rx: Float, ry: Float, color: Color) {
        begin()
        path.addOval(Rect(x - rx, y - ry, x + rx, y + ry))
        fill(color)
    }

    /** Turned by [angle] about its own middle. */
    fun ellipse(x: Float, y: Float, rx: Float, ry: Float, angle: Float, color: Color) = saved {
        translate(x, y)
        rotate(angle)
        ellipse(0f, 0f, rx, ry, color)
    }

    fun circle(x: Float, y: Float, r: Float, color: Color) = ellipse(x, y, r, r, color)

    /** Its outline is then in [path]. */
    fun box(x: Float, y: Float, w: Float, h: Float, r: Float, color: Color) {
        begin()
        path.addRoundRect(RoundRect(Rect(Offset(x, y), Offset(x + w, y + h)), CornerRadius(r)))
        fill(color)
    }
}

internal const val DEGREES = 57.29578f
