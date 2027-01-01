package app.zerohead.mobile.android

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import android.os.Build
import androidx.annotation.RequiresApi
import app.zerohead.mobile.lib.LiveCard
import kotlin.math.roundToInt

private const val EMBER = 0xFFFF6A2B.toInt()
private const val INK = 0xFF211D1A.toInt()
private const val BONE = 0xFFEBE6DF.toInt()

/** The characters of a card: the large one, and the one that stands on the bar. */
class Faces(val large: Bitmap, val small: Bitmap)

/** Pixels of the two. */
internal fun Context.faceSides(): Pair<Int, Int> = resources.displayMetrics.density.let { (72 * it).roundToInt() to (32 * it).roundToInt() }

/**
 * Draws the live status as Android's own live card, which the phone can keep on the lock screen and
 * beside the clock. Older phones show the plain words with the character next to them. [open] leads
 * to a place in the app, or to the notification's own without one.
 */
internal fun Notification.Builder.liveCard(context: Context, card: LiveCard, faces: Faces?, open: (String?) -> PendingIntent): Notification.Builder {
    if (faces != null) setLargeIcon(faces.large)
    card.button?.let { addAction(Notification.Action.Builder(null as Icon?, it.label, open(it.path)).build()) }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) promoted(context, card, faces)
    return this
}

@RequiresApi(Build.VERSION_CODES.BAKLAVA)
private fun Notification.Builder.promoted(context: Context, card: LiveCard, faces: Faces?) {
    val night = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    val ink = if (night) BONE else INK
    setContentTitle(card.title)
    setContentText(card.text)
    setColor(if (card.button != null) EMBER else ink)
    setOngoing(true)
    card.chip?.let(::setShortCriticalText)
    // The setter came with Android 16's first update. The phone reads the same from here.
    extras.putBoolean(Notification.EXTRA_REQUEST_PROMOTED_ONGOING, true)
    val style = if (card.pieces.isEmpty()) Notification.BigTextStyle().bigText(card.text)
    else Notification.ProgressStyle()
        .setProgressSegments(card.pieces.map { Notification.ProgressStyle.Segment(it.length).setColor(if (it.kind == LiveCard.Kind.NEEDS) EMBER else ink) })
        .setProgress(card.at)
        .also { bar -> faces?.let { bar.setProgressTrackerIcon(Icon.createWithBitmap(it.small)) } }
    setStyle(style)
}
