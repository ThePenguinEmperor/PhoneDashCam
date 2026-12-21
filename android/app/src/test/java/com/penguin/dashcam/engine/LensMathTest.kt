package com.penguin.dashcam.engine

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Covers view angles, bit rates and tilt snapping.
 *
 * Run: ./gradlew testDebugUnitTest --tests "*LensMathTest"
 */
class LensMathTest {

    // region tests
    @Test
    fun findsTheViewAngle() {
        assertEquals(90, LensMath.viewAngle(8f, 4000, 4000, 4f))
        assertEquals(53, LensMath.viewAngle(8f, 2000, 4000, 4f))
        assertEquals(0, LensMath.viewAngle(8f, 4000, 4000, 0f))
    }

    @Test
    fun givesHevcALowerBitRate() {
        assertEquals(8_087_040, LensMath.bitRate(1920, 1080, 30, true))
        assertEquals(11_819_520, LensMath.bitRate(1920, 1080, 30, false))
    }

    @Test
    fun snapsToTheNearestSide() {
        assertEquals(90, LensMath.snapRotation(80, 0))
        assertEquals(0, LensMath.snapRotation(350, 270))
    }

    @Test
    fun keepsTheSideWhenTiltIsUnclear() {
        assertEquals(270, LensMath.snapRotation(45, 270))
        assertEquals(90, LensMath.snapRotation(-1, 90))
    }
    // endregion tests
}
