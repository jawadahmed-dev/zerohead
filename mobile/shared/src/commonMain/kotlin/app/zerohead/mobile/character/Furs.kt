package app.zerohead.mobile.character

import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.graphics.vector.PathParser
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * A body stands in a box of 100 by 100 and the picture shows 136 of them, so ears, a hop and what it
 * holds have room. The fur is painted once for each body, colour and size, and then only placed, so
 * that many of them cost little.
 */

internal const val VIEW = 136f
internal const val LEFT = 18f
internal const val TOP = 19f

private val PAW = round(50f, 50f, 9.5f, 8.6f)

/** Three times the same fur, each lying a little differently. */
internal class Coat(val body: List<ImageBitmap>, val paw: List<ImageBitmap>)

internal class Furs(private val paintOn: CoroutineDispatcher) {
    private data class Part(val shape: Shape?, val fur: Fur, val px: Int)

    private val lock = Mutex()
    private val painted = LinkedHashMap<Part, List<ImageBitmap>>()

    /** One at a time, off the main thread. Each takes some milliseconds. */
    suspend fun coat(look: CharacterLook, px: Int): Coat = lock.withLock { Coat(part(Part(look.shape, look.fur, px)), part(Part(null, look.fur, px))) }

    private suspend fun part(part: Part): List<ImageBitmap> = painted[part] ?: withContext(paintOn) { paintFur(part.shape, part.fur, part.px) }.also {
        if (painted.size >= KEPT) painted.remove(painted.keys.first())
        painted[part] = it
    }

    private companion object {
        const val KEPT = 90
    }
}

/** The same numbers each time, so a bot keeps its fur. */
private class Numbers(private var state: Int) {
    fun next(): Float {
        state += 0x6D2B79F5
        var t = (state xor (state ushr 15)) * (1 or state)
        t = (t + (t xor (t ushr 7)) * (61 or t)) xor t
        return ((t xor (t ushr 14)).toUInt().toDouble() / 4294967296.0).toFloat()
    }
}

/** Whether a point is on the body. Compose's paths do not say, so the body is drawn and looked at. */
private class Inside(paths: List<Path>) {
    private val pixels: PixelMap = ImageBitmap(SIDE, SIDE).also { image ->
        val canvas = Canvas(image)
        canvas.scale(SCALE, SCALE)
        canvas.translate(-FROM, -FROM)
        val paint = Paint().apply { color = Color.Black }
        for (path in paths) canvas.drawPath(path, paint)
    }.toPixelMap()

    operator fun invoke(x: Float, y: Float): Boolean {
        val left = ((x - FROM) * SCALE).toInt()
        val top = ((y - FROM) * SCALE).toInt()
        return left in 0..<SIDE && top in 0..<SIDE && pixels[left, top].alpha > 0.5f
    }

    private companion object {
        const val FROM = -10f
        const val SCALE = 4f
        const val SIDE = 480
    }
}

private class Hair(
    val x: Float,
    val y: Float,
    /** Which way it lies. */
    val dx: Float,
    val dy: Float,
    val length: Float,
    val shade: Float,
    val sway: Float,
)

private fun hairs(inside: Inside, paw: Boolean, px: Int): List<Hair> {
    val numbers = Numbers(if (paw) 100 else 7)
    val middle = if (paw) 50f else 54f
    val radius = if (paw) 9.5f else 40f
    val wanted = if (paw) min(900f, 160 + px * 1.6f) else min(15_000f, 900 + px * px / 11f)
    val found = ArrayList<Hair>(wanted.toInt() + 3)
    while (found.size < wanted) {
        val x = if (paw) 36 + numbers.next() * 28 else numbers.next() * 100
        val y = if (paw) 36 + numbers.next() * 28 else numbers.next() * 102 - 2
        if (!inside(x, y)) continue
        val outX = (x - 50) / radius
        val outY = (y - middle) / radius
        // More of them at the edge, where they are seen.
        repeat(if (inside(x + outX * 5, y + outY * 5)) 1 else 3) {
            found += Hair(
                x, y,
                dx = outX + (numbers.next() - 0.5f) * 0.75f,
                dy = outY * 0.95f + 0.22f + (numbers.next() - 0.5f) * 0.75f,
                length = (if (paw) 2.6f else 3.6f) + numbers.next() * 3.2f,
                shade = numbers.next(),
                sway = numbers.next(),
            )
        }
    }
    return found.sortedByDescending { it.y }
}

internal fun hsl(hue: Float, saturation: Float, light: Float, alpha: Float = 1f) =
    Color.hsl((hue + 360) % 360, (saturation / 100).coerceIn(0f, 1f), (light / 100).coerceIn(0f, 1f), alpha)

/** [shape] null is a paw. */
internal fun paintFur(shape: Shape?, fur: Fur, px: Int): List<ImageBitmap> {
    val paw = shape == null
    // Paws stand out from the body.
    val light = if (paw) fur.light + (if (fur.light > 80) -9 else 9) else fur.light
    val paths = (shape?.paths?.toList() ?: listOf(PAW)).map { PathParser().parsePathString(it).toPath() }
    val scale = px / VIEW
    val middle = if (paw) 50f else 54f
    val radius = if (paw) 9.5f else 40f
    val all = hairs(Inside(paths), paw, px)
    val pen = Pen()
    return List(3) { frame ->
        ImageBitmap(px, px).also { image ->
            pen.canvas = Canvas(image)
            pen.scale(scale)
            pen.translate(LEFT, TOP)
            for (path in paths) {
                pen.begin()
                pen.path.addPath(path)
                pen.fill(hsl(fur.hue, fur.saturation, light - 15))
            }
            for (hair in all) {
                val far = sqrt(hair.dx * hair.dx + hair.dy * hair.dy).takeIf { it > 0 } ?: 1f
                val lit = -(hair.y - middle) / radius * 0.62f - (hair.x - 50) / radius * 0.28f
                val tone = (light + lit * 13 + (hair.shade - 0.5f) * 13).coerceIn(8f, 97f)
                val toX = hair.dx / far * hair.length
                val toY = hair.dy / far * hair.length
                pen.begin()
                pen.path.moveTo(hair.x, hair.y)
                pen.path.quadraticTo(
                    hair.x + toX * 0.55f, hair.y + toY * 0.55f,
                    hair.x + toX + sin(hair.sway * 2 * PI.toFloat() + frame * 2.1f) * 0.9f, hair.y + toY + 0.8f,
                )
                pen.stroke(hsl(fur.hue + (hair.shade - 0.5f) * 7, fur.saturation, tone), maxOf(0.8f / scale, 0.55f + hair.sway * 0.55f))
            }
            image.prepareToDraw()
        }
    }
}
