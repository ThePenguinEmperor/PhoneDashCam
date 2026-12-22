package com.penguin.dashcam.safety

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Covers movement, watched zones, light changes and a covered lens.
 *
 * Run: ./gradlew testDebugUnitTest --tests "*MotionDetectorTest"
 */
class MotionDetectorTest {
    private val size = MotionDetector.COLUMNS * MotionDetector.ROWS

    // region tests
    @Test
    fun noticesMovement() {
        assertEquals(Sight.MOTION, moveIn(MotionDetector(emptyList(), 4)))
    }

    @Test
    fun ignoresMovementOutsideTheZones() {
        val zones = List(16 * 9) { it % 16 >= 8 }
        assertEquals(Sight.NOTHING, moveIn(MotionDetector(zones, 4)))
    }

    @Test
    fun ignoresAChangeOfLight() {
        val detector = MotionDetector(emptyList(), 4)
        detector.lookAt(FloatArray(size) { 60f })
        detector.lookAt(FloatArray(size) { 120f })
        assertEquals(Sight.NOTHING, detector.lookAt(FloatArray(size) { 120f }))
    }

    @Test
    fun reportsACoveredLensOnce() {
        val detector = MotionDetector(emptyList(), 4)
        detector.lookAt(FloatArray(size) { 100f })
        val sights = List(20) { detector.lookAt(FloatArray(size) { 2f }) }
        assertEquals(1, sights.count { it == Sight.COVERED })
    }
    // endregion tests

    private fun moveIn(detector: MotionDetector): Sight {
        detector.lookAt(FloatArray(size) { 100f })
        val moved = FloatArray(size) { if (it % MotionDetector.COLUMNS < 8) 200f else 100f }
        detector.lookAt(moved)
        return detector.lookAt(moved)
    }
}
