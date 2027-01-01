package app.zerohead.mobile.character

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import app.zerohead.mobile.parts.fur
import app.zerohead.mobile.theme.Look
import kotlinx.coroutines.Dispatchers

/** Kept, so an update of the notification does not paint the same fur again. */
private val furs = Furs(Dispatchers.Default)

/** For what has no colour of its own, on a surface nobody knows. */
private val ON_ANY = Color(0xFF8A837B)

/** One picture of a character that stands still, [side] pixels wide, for a place outside the app's screens. */
internal suspend fun portrait(look: CharacterLook, mood: Mood, side: Int, small: Boolean, of: Look, letter: (Canvas) -> Letter): ImageBitmap {
    val coat = furs.coat(look, side)
    val image = ImageBitmap(side, side)
    val canvas = Canvas(image)
    val scene = Scene(look, mood, poseOf(mood, STILL_AT), STILL_AT, small, 1f, true, ON_ANY)
    canvas.saveLayer(Rect(0f, 0f, side.toFloat(), side.toFloat()), Paint().apply { colorFilter = fur(of, needs = mood == Mood.NEEDS) })
    Pen().apply { this.canvas = canvas }.character(scene, coat, side.toFloat(), letter(canvas))
    canvas.restore()
    return image
}
