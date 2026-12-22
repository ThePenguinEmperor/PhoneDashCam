package com.penguin.dashcam.safety

import kotlin.math.acos
import kotlin.math.sqrt

/** What a shake turned out to be. */
enum class Impact { CRASH, HARD_HIT, BUMP, MOVED }

/**
 * Tells crashes and bumps from normal shaking.
 *
 * A shake is judged [JUDGE_MS] after it starts. While driving it needs a sharp loss of GPS speed, or a very hard hit.
 * While standing still a light bump is enough, and a changed tilt means that someone moved the phone.
 * @param scale Multiplies every limit; above 1 is less sensitive.
 */
class ImpactDetector(private val scale: Float) {

    /** A shake waiting to be judged. */
    private class Shake(val startMs: Long, val gravity: FloatArray, val wasQuiet: Boolean, var peak: Float)

    private val gravity = FloatArray(3)
    private val speeds = ArrayDeque<Pair<Long, Float>>()
    private var lastMs = 0L
    private var lastNoisyMs = 0L
    private var quietEndedMs = 0L
    private var shake: Shake? = null

    // region input
    /** Adds a GPS speed in meters per second. */
    @Synchronized
    fun addSpeed(timeMs: Long, speed: Float) {
        speeds.addLast(Pair(timeMs, speed))
        while (speeds.first().first < timeMs - SPEED_KEPT_MS) speeds.removeFirst()
    }

    /**
     * Adds one accelerometer reading in m/s2.
     * @return The kind of impact and its start time, once a shake has been judged to be one.
     */
    @Synchronized
    fun addMotion(timeMs: Long, x: Float, y: Float, z: Float): Pair<Impact, Long>? {
        if (lastMs == 0L) {
            gravity[0] = x
            gravity[1] = y
            gravity[2] = z
            lastNoisyMs = timeMs
        }
        val force = length(x - gravity[0], y - gravity[1], z - gravity[2])
        followGravity(timeMs - lastMs, x, y, z)
        lastMs = timeMs
        val current = shake
        if (current == null) {
            watch(timeMs, force)
            return null
        }
        current.peak = maxOf(current.peak, force)
        if (timeMs - current.startMs < JUDGE_MS) return null
        shake = null
        lastNoisyMs = timeMs
        return judge(current)?.let { Pair(it, current.startMs) }
    }
    // endregion input

    // region judging
    private fun watch(timeMs: Long, force: Float) {
        if (force >= NOISE_FORCE && timeMs - lastNoisyMs >= QUIET_MS) quietEndedMs = timeMs
        if (force >= NOISE_FORCE) lastNoisyMs = timeMs
        val isQuiet = quietEndedMs > 0 && timeMs - quietEndedMs < ONSET_MS && !isMoving(timeMs)
        val limit = if (isQuiet) BUMP_FORCE else HIT_FORCE
        if (force >= limit * scale) shake = Shake(timeMs, gravity.copyOf(), isQuiet, force)
    }

    private fun judge(shake: Shake): Impact? {
        val before = speeds.filter { it.first in shake.startMs - BEFORE_MS..shake.startMs }.maxOfOrNull { it.second }
        val after = speeds.filter { it.first > shake.startMs }.minOfOrNull { it.second }
        val lost = if (before != null && after != null) before - after else 0f
        return when {
            shake.peak >= HIT_FORCE * scale && lost >= CRASH_SPEED_LOSS -> Impact.CRASH
            shake.peak >= HARD_FORCE * scale -> Impact.HARD_HIT
            !shake.wasQuiet -> null
            tilt(shake.gravity) >= MOVED_DEGREES -> Impact.MOVED
            else -> Impact.BUMP
        }
    }

    private fun isMoving(timeMs: Long): Boolean {
        val recent = speeds.lastOrNull() ?: return false
        return timeMs - recent.first < BEFORE_MS && recent.second > STANDING_SPEED
    }
    // endregion judging

    // region vectors
    private fun followGravity(stepMs: Long, x: Float, y: Float, z: Float) {
        val share = (stepMs / GRAVITY_MS).coerceIn(0f, 1f)
        gravity[0] += (x - gravity[0]) * share
        gravity[1] += (y - gravity[1]) * share
        gravity[2] += (z - gravity[2]) * share
    }

    private fun tilt(before: FloatArray): Double {
        val product = before[0] * gravity[0] + before[1] * gravity[1] + before[2] * gravity[2]
        val lengths = length(before[0], before[1], before[2]) * length(gravity[0], gravity[1], gravity[2])
        if (lengths == 0f) return 0.0
        return Math.toDegrees(acos((product / lengths).toDouble().coerceIn(-1.0, 1.0)))
    }

    private fun length(x: Float, y: Float, z: Float): Float {
        val squares = x * x + y * y + z * z
        return sqrt(squares)
    }
    // endregion vectors

    companion object {
        const val JUDGE_MS = 5000L
        const val QUIET_MS = 30_000L
        private const val ONSET_MS = 500L
        private const val BEFORE_MS = 5000L
        private const val SPEED_KEPT_MS = 15_000L
        private const val GRAVITY_MS = 800f
        private const val NOISE_FORCE = 1.5f
        private const val BUMP_FORCE = 4f
        private const val HIT_FORCE = 20f
        private const val HARD_FORCE = 40f
        private const val CRASH_SPEED_LOSS = 5.5f
        private const val STANDING_SPEED = 1.5f
        private const val MOVED_DEGREES = 20.0
    }
}
