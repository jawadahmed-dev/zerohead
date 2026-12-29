package app.zerohead.mobile.character

import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.zerohead.mobile.parts.fur
import app.zerohead.mobile.theme.Zh
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.random.Random

/** A second in which each pose says what it is, for one that stands still. */
private const val STILL_AT = 1.6f

/** The web draws its fur at no more than two pixels for each of its own. The eyes stay sharp. */
private const val MOST_DENSE = 2f

/** Seconds between two pictures. */
private const val QUICK = 1 / 32f
private const val CALM = 1 / 12f

/** One character on the screen. */
@Stable
internal class Actor {
    var mood = Mood.IDLE
    var small = false
    var seen = false

    /** So that two beside each other do not move alike. */
    private val off = Random.nextFloat() * 13
    private var moving: Moving? = null
    private var drawnAt = 0f
    private var blinkAt = 0f

    /** Read where it is drawn, so a new picture draws only this one and composes nothing. */
    var picture by mutableIntStateOf(0)
        private set
    var t = STILL_AT
        private set
    var blink = 1f
        private set

    /** Null until it moved: then it stands in the pose of what it does. */
    val pose: Pose? get() = moving?.pose

    val dueAt: Float get() = drawnAt + if (small && mood.calm) CALM else QUICK

    fun step(now: Float) {
        t = now + off
        val moving = moving ?: Moving(mood, t).also { moving = it }
        moving.step(mood, t, (now - drawnAt).coerceIn(0f, 0.05f))
        drawnAt = now
        if (now > blinkAt + 0.16f) blinkAt = now + 2 + Random.nextFloat() * 3.5f
        blink = if (now > blinkAt) abs((now - blinkAt) / 0.16f * 2 - 1) else 1f
        picture++
    }
}

/** One clock for all of them. It sleeps between two pictures, and rests while none is on the screen. */
@Stable
class CharacterClock internal constructor(paintOn: CoroutineDispatcher) {
    internal val furs = Furs(paintOn)
    internal val actors = mutableSetOf<Actor>()
    private val wake = Channel<Unit>(Channel.CONFLATED)

    internal fun wake() {
        wake.trySend(Unit)
    }

    internal suspend fun run(): Nothing {
        var now = 0f
        while (true) {
            val next = actors.filter { it.seen }.minOfOrNull { it.dueAt }
            if (next == null) {
                wake.receive()
                continue
            }
            // The last stretch is waited for with the screen's own frame.
            val rest = next - now - 0.012f
            if (rest > 0) delay((rest * 1000).toLong())
            withInfiniteAnimationFrameNanos { nanos ->
                now = (nanos / 1_000_000 % 100_000_000) / 1000f
                for (actor in actors) if (actor.seen && now >= actor.dueAt - 0.004f) actor.step(now)
            }
        }
    }
}

private val LocalClock = staticCompositionLocalOf { CharacterClock(Dispatchers.Default) }

/**
 * Around everything that shows a character. Behind another app nothing is drawn, and with less
 * motion they all stand still. Without it they stand still too. [paintOn] is for tests.
 */
@Composable
fun CharacterStage(paintOn: CoroutineDispatcher = Dispatchers.Default, content: @Composable () -> Unit) {
    val clock = remember { CharacterClock(paintOn) }
    val lifecycle = LocalLifecycleOwner.current
    if (!Zh.still) LaunchedEffect(clock, lifecycle) { lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { clock.run() } }
    CompositionLocalProvider(LocalClock provides clock, content = content)
}

/**
 * A bot's character, as wide as it is given. What it does is always said in words beside it, so a
 * screen reader does not hear of it. [small] is for a list, where the face is drawn larger. It has the
 * coat of the look, or its own colours where they are chosen ([asItIs]).
 */
@Composable
fun Character(look: CharacterLook, modifier: Modifier = Modifier, mood: Mood = Mood.IDLE, small: Boolean = false, asItIs: Boolean = false) {
    val clock = LocalClock.current
    val density = LocalDensity.current.density
    val still = Zh.still
    val text = Zh.ink
    val tone = if (asItIs) null else fur(Zh.look, needs = mood == Mood.NEEDS)
    val paint = remember(tone) { Paint().apply { colorFilter = tone } }
    val actor = remember { Actor() }
    SideEffect {
        actor.mood = mood
        actor.small = small
    }
    DisposableEffect(clock) {
        clock.actors += actor
        onDispose { clock.actors -= actor }
    }
    var side by remember { mutableIntStateOf(0) }
    var coat by remember { mutableStateOf<Coat?>(null) }
    LaunchedEffect(clock, look, side, density) {
        val px = (side * minOf(1f, MOST_DENSE / density)).roundToInt()
        if (px > 0) coat = clock.furs.coat(look, px)
    }
    val letters = rememberTextMeasurer(2)
    val family = Zh.type.body.fontFamily
    val style = remember(family) { TextStyle(fontFamily = family, fontWeight = FontWeight(700), fontSize = 20.sp) }
    val pen = remember { Pen() }
    Canvas(
        modifier.aspectRatio(1f).clearAndSetSemantics {}.onSizeChanged { side = it.width }.onGloballyPositioned {
            val seen = !it.boundsInWindow().isEmpty
            if (seen != actor.seen) {
                actor.seen = seen
                clock.wake()
            }
        },
    ) {
        val fur = coat ?: return@Canvas
        actor.picture
        val pose = actor.pose.takeIf { !still }
        val scene = Scene(
            look, mood, pose ?: poseOf(mood, STILL_AT), if (pose != null) actor.t else STILL_AT, small, if (pose != null) actor.blink else 1f, still, text,
        )
        drawIntoCanvas { canvas ->
            pen.canvas = canvas
            if (tone != null) canvas.saveLayer(Rect(Offset.Zero, size), paint)
            pen.character(scene, fur, size.width) { letter, x, y, high, color -> write(letters, letter, style, x, y, high, color) }
            if (tone != null) canvas.restore()
        }
    }
}

/** One measured size, scaled: measuring for each picture would cost more than drawing it. */
private fun DrawScope.write(letters: TextMeasurer, letter: String, style: TextStyle, x: Float, y: Float, high: Float, color: Color) {
    val laid: TextLayoutResult = letters.measure(letter, style)
    val part = high / style.fontSize.toPx()
    val middle = letter == "?"
    val left = if (middle) x - laid.size.width * part / 2 else x
    val top = if (middle) y - laid.size.height * part / 2 else y - laid.firstBaseline * part
    translate(left, top) { scale(part, Offset.Zero) { drawText(laid, color) } }
}
