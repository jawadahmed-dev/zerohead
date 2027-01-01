package app.zerohead.mobile.character

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import app.zerohead.mobile.platform.SettingsStore
import app.zerohead.mobile.theme.Appearance
import app.zerohead.mobile.theme.Look

/** A character for a notification, in the coat of the look the owner chose. */
suspend fun portrait(look: CharacterLook, mood: Mood, side: Int, small: Boolean, settings: SettingsStore): Bitmap {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.DEFAULT_BOLD }
    return portrait(look, mood, side, small, Look(dark = false, Appearance(settings).look)) { canvas ->
        { letter, x, y, size, color ->
            paint.textSize = size
            paint.color = color.toArgb()
            // A question mark is given by its middle, the rest by its left end on the line.
            val middle = letter == "?"
            paint.textAlign = if (middle) Paint.Align.CENTER else Paint.Align.LEFT
            canvas.nativeCanvas.drawText(letter, x, if (middle) y - (paint.ascent() + paint.descent()) / 2 else y, paint)
        }
    }.asAndroidBitmap()
}
