package com.penguin.dashcam.safety

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Covers telling crashes, bumps and normal shaking apart.
 *
 * Run: ./gradlew testDebugUnitTest --tests "*ImpactDetectorTest"
 */
class ImpactDetectorTest {
    private val detector = ImpactDetector(1f)
    private var timeMs = 1000L

    // region tests
    @Test
    fun findsACrashWhenSpeedIsLost() {
        drive(20f, 10)
        rest(1)
        val found = hit(30f) ?: runAfter(0f)
        assertEquals(Impact.CRASH, found)
    }

    @Test
    fun ignoresAPotholeAtSteadySpeed() {
        drive(20f, 10)
        rest(1)
        assertNull(hit(30f) ?: runAfter(20f))
    }

    @Test
    fun findsABumpWhileStanding() {
        rest(35)
        assertEquals(Impact.BUMP, hit(6f) ?: runAfter(null))
    }

    @Test
    fun ignoresALightShakeRightAfterMovement() {
        rest(5)
        assertNull(hit(6f) ?: runAfter(null))
    }

    @Test
    fun noticesThatThePhoneWasTurned() {
        rest(35)
        hit(6f)
        assertEquals(Impact.MOVED, feed(6, 9.81f, 0f))
    }
    // endregion tests

    // region helpers
    private fun drive(speed: Float, seconds: Int) {
        repeat(seconds) { detector.addSpeed(timeMs - 1000L * (seconds - it), speed) }
    }

    private fun rest(seconds: Int): Impact? = feed(seconds, 0f, 9.81f)

    private fun hit(force: Float): Impact? {
        timeMs += 10
        return detector.addMotion(timeMs, force, 0f, 9.81f)?.first
    }

    private fun runAfter(speed: Float?): Impact? {
        if (speed != null) detector.addSpeed(timeMs + 2000, speed)
        return rest(6)
    }

    private fun feed(seconds: Int, x: Float, z: Float): Impact? {
        var found: Impact? = null
        repeat(seconds * 100) {
            timeMs += 10
            found = detector.addMotion(timeMs, x, 0f, z)?.first ?: found
        }
        return found
    }
    // endregion helpers
}
