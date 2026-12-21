package com.penguin.dashcam.engine

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Covers what the pre-event memory keeps.
 *
 * Run: ./gradlew testDebugUnitTest --tests "*SampleRingTest"
 */
class SampleRingTest {

    // region tests
    @Test
    fun keepsAtLeastTheAskedLengthFromAKeyFrame() {
        val ring = SampleRing(10)
        for (time in 0L..30L) ring.add(Sample(true, time % 5 == 0L, time, ByteArray(1)))
        assertEquals(20L, ring.drain().first().timeUs)
    }

    @Test
    fun dropsSoundBeforeTheFirstPicture() {
        val ring = SampleRing(10)
        ring.add(Sample(false, false, 0, ByteArray(1)))
        ring.add(Sample(true, true, 1, ByteArray(1)))
        assertEquals(listOf(1L), ring.drain().map { it.timeUs })
    }
    // endregion tests
}
