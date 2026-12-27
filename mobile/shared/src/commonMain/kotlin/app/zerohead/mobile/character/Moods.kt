package app.zerohead.mobile.character

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sin

/** What a character acts out. Each is a pose of its own, with something in its paws where it helps. */
enum class Mood {
    IDLE, LISTEN, THINK, READ, SEARCH, WRITE, BUILD, ASK, NEEDS, DONE, FAILED, TIRED, BROKE, SLEEP;

    /** A calm mood is drawn less often. */
    internal val calm: Boolean get() = this == IDLE || this == SLEEP || this == TIRED

    /** It does something right now. */
    internal val working: Boolean get() = this in setOf(THINK, READ, SEARCH, WRITE, BUILD, ASK)
}

/** One pose, resting as it is made. Places are in the character's own 100 by 100 box. */
internal class Pose {
    var tilt = 0f

    /** Stretched and moved as a whole. */
    var sx = 1f
    var sy = 1f
    var dx = 0f
    var dy = 0f

    /** Where it looks, -1 to 1. */
    var lookX = 0f
    var lookY = 0f
    var eyeH = 1f
    var eyeW = 1f

    /** How far the lid is down, and its slope: below 0 is sad, above is set on something. */
    var lid = 0f
    var lidSlope = 0f

    /** Eyes closed: 1 laughing, or 1 asleep. */
    var laugh = 0f
    var asleep = 0f
    var brow = 0f
    var browY = 0f
    var browSlope = 0f

    /** -1 a frown, 1 a wide smile. */
    var smile = 0.5f
    var mouthW = 8f
    var mouthOpen = 0f
    var tongue = 0f
    var blush = 0.3f
    var leftX = 20f
    var leftY = 91f
    var rightX = 80f
    var rightY = 91f

    companion object {
        /** Paws and hops go to their place faster than the rest. */
        private val QUICK = setOf(Pose::mouthOpen, Pose::leftX, Pose::leftY, Pose::rightX, Pose::rightY, Pose::dy)
        val JOINTS = QUICK.map { it to true } + listOf(
            Pose::tilt, Pose::sx, Pose::sy, Pose::dx, Pose::lookX, Pose::lookY, Pose::eyeH, Pose::eyeW, Pose::lid, Pose::lidSlope, Pose::laugh,
            Pose::asleep, Pose::brow, Pose::browY, Pose::browSlope, Pose::smile, Pose::mouthW, Pose::tongue, Pose::blush,
        ).map { it to false }
    }
}

/** 0 to 1, again and again, every [period] seconds. */
internal fun turn(t: Float, period: Float) = t % period / period

internal fun poseOf(mood: Mood, t: Float): Pose = Pose().apply {
    when (mood) {
        // Looks left, looks right, hums a little.
        Mood.IDLE -> {
            val at = t % 13
            when {
                at < 3 -> Unit
                at < 5 -> { lookX = -0.8f; lookY = -0.1f; tilt = -4f }
                at < 7 -> { lookX = 0.8f; lookY = -0.5f; tilt = 4f; brow = 0.8f; browY = -3f }
                at < 10 -> { laugh = 1f; tilt = sin(t * 4) * 6; dy = -abs(sin(t * 4)) * 2; smile = 0.8f; blush = 0.6f }
                else -> { lookX = 0.2f; lookY = 0.3f }
            }
        }
        Mood.LISTEN -> {
            sx = 1.03f; sy = 1.04f; dy = -1f; lookY = 0.35f; eyeH = 1.2f; eyeW = 1.08f; brow = 1f; browY = -4f
            tilt = sin(t * 1.3f) * 7; smile = 0.4f; mouthW = 6f
        }
        Mood.THINK -> {
            lookX = 0.65f; lookY = -0.85f; tilt = 7f; brow = 1f; browY = if (sin(t * 2) > 0) -5f else -2f; browSlope = -0.15f; lid = 0.18f
            smile = -0.15f; mouthW = 6f; rightX = 64f; rightY = 80 + sin(t * 5) * 1.6f; sx = 0.99f
        }
        Mood.READ -> {
            lookX = -0.55f + turn(t, 1.7f) * 1.1f; lookY = 0.75f; lid = 0.22f; tilt = sin(t * 0.8f) * 3; smile = 0.25f; mouthW = 6f
            leftX = 17f; leftY = 88f; rightX = 83f; rightY = 88f
        }
        Mood.SEARCH -> {
            val x = sin(t * 1.5f)
            lookX = x * 0.85f; lookY = 0.15f + sin(t * 3) * 0.15f; eyeH = 1.12f; tilt = x * 7; dx = x * 4; brow = 1f; browY = -4f
            browSlope = 0.12f * x; smile = 0.1f; mouthW = 5f; mouthOpen = 0.2f; rightX = 62 + x * 17; rightY = 82f
        }
        Mood.WRITE -> {
            lookX = 0.25f + sin(t * 3) * 0.2f; lookY = 0.85f; lid = 0.2f; lidSlope = 0.12f; brow = 0.9f; browY = 1f; browSlope = 0.18f
            tongue = 1f; smile = 0.35f; mouthW = 7f; tilt = 5f; leftX = 18f; leftY = 93f
            rightX = 70 + sin(t * 3) * 7; rightY = 86 + sin(t * 19) * 1.8f
        }
        Mood.BUILD -> {
            lookX = sin(t * 1.7f) * 0.3f; lookY = 0.6f; lid = 0.22f; lidSlope = 0.22f; brow = 1f; browY = 1.5f; browSlope = 0.3f
            smile = 0.15f; mouthW = 7f; dy = -abs(sin(t * 13)) * 0.8f
            leftX = 18f; leftY = 90 - max(0f, sin(t * 17)) * 7; rightX = 82f; rightY = 90 - max(0f, sin(t * 17 + 2.6f)) * 6
        }
        Mood.ASK -> {
            lookX = 0.9f; lookY = -0.05f; tilt = 5f; dx = -4f; smile = 0.7f; mouthOpen = max(0f, sin(t * 9)) * 0.75f; brow = 0.8f
            browY = -3 + sin(t * 4) * 1.5f; rightX = 86f; rightY = 74 + sin(t * 6) * 4
        }
        // Hops and waves until he looks.
        Mood.NEEDS -> {
            val hop = max(0f, sin(t * 5))
            dy = -hop * 7; sy = 1 + hop * 0.05f; sx = 1 - hop * 0.03f; eyeH = 1.32f; eyeW = 1.22f; brow = 1f; browY = -6f
            browSlope = -0.32f; smile = 0.55f; mouthOpen = 0.45f; mouthW = 7f; tilt = sin(t * 2.5f) * 5
            rightX = 93 + sin(t * 12) * 5; rightY = 34f; blush = 0.6f
        }
        Mood.DONE -> {
            val hop = abs(sin(t * 3.6f))
            dy = -hop * 13; sy = 0.94f + hop * 0.1f; sx = 1.05f - hop * 0.07f; laugh = 1f; smile = 1f; mouthOpen = 0.9f; mouthW = 11f
            blush = 0.9f; tilt = sin(t * 3.6f) * 7; leftX = 7f; leftY = 40 - hop * 6; rightX = 93f; rightY = 40 - hop * 6
        }
        Mood.FAILED -> {
            sy = 0.9f; sx = 1.05f; dy = 3f; lookX = sin(t * 0.9f) * 0.25f; lookY = 0.6f; lid = 0.24f; lidSlope = -0.42f; brow = 1f
            browY = -2f; browSlope = -0.55f; smile = -0.95f; mouthW = 9f; tilt = -5 + if (t % 4 > 2.6f && t % 4 < 3.2f) sin(t * 30) * 2 else 0f
            blush = 0.1f; leftX = 32f; leftY = 95f; rightX = 68f; rightY = 95f
        }
        Mood.TIRED -> {
            sy = 0.93f + sin(t * 5) * 0.03f; sx = 1.04f; dy = 3f; lid = 0.52f; lidSlope = -0.12f; smile = -0.1f; mouthOpen = 0.5f
            tilt = 4 + sin(t * 1.2f) * 3; lookY = 0.25f; brow = 0.7f; browSlope = -0.25f; leftX = 14f; leftY = 96f; rightX = 72f; rightY = 92f
        }
        Mood.BROKE -> {
            lookX = 0.6f * sin(t * 1.7f); lookY = -0.3f + 0.3f * sin(t * 2.9f); brow = 1f; browY = -3f; browSlope = -0.35f; smile = -0.45f
            mouthW = 7f; eyeH = 1.1f; leftX = 24f; leftY = 90f; rightX = 76f; rightY = 90f; tilt = sin(t * 1.7f) * 3
        }
        Mood.SLEEP -> {
            asleep = 1f; sy = 0.93f + sin(t * 1.6f) * 0.045f; sx = 1.03f - sin(t * 1.6f) * 0.02f; dy = 3f; tilt = 8f; smile = 0.25f
            mouthW = 5f; mouthOpen = 0.15f + max(0f, sin(t * 1.6f)) * 0.25f; blush = 0.5f; leftX = 35f; leftY = 92f; rightX = 65f; rightY = 92f
        }
    }
}

/** One pose going over into the next, as on springs. */
internal class Moving(mood: Mood, t: Float) {
    val pose = poseOf(mood, t)
    private val speeds = FloatArray(Pose.JOINTS.size)

    fun step(mood: Mood, t: Float, dt: Float) {
        val to = poseOf(mood, t)
        // Two short steps: one long one would let the quick springs run away.
        repeat(2) {
            Pose.JOINTS.forEachIndexed { at, (joint, quick) ->
                val pull = if (quick) 420f else 130f
                val brake = if (quick) 30f else 15f
                val now = joint.get(pose)
                val speed = speeds[at] + ((joint.get(to) - now) * pull - speeds[at] * brake) * (dt / 2)
                speeds[at] = speed
                joint.set(pose, now + speed * (dt / 2))
            }
        }
    }
}
