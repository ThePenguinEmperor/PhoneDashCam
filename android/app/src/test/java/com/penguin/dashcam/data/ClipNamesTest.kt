package com.penguin.dashcam.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Covers building and reading clip file names.
 *
 * Run: ./gradlew testDebugUnitTest --tests "*ClipNamesTest"
 */
class ClipNamesTest {
    private val startMs = 1_766_000_000_000L

    // region tests
    @Test
    fun readsBackTheStartTime() {
        val name = ClipNames.build(ClipNames.CLIP_PREFIX, startMs)
        assertEquals(startMs, ClipNames.parseStart(name))
    }

    @Test
    fun readsSavedParts() {
        val name = ClipNames.build(ClipNames.SAVED_PREFIX, startMs)
        assertEquals(startMs, ClipNames.parseStart(name))
    }

    @Test
    fun rejectsOtherFiles() {
        assertNull(ClipNames.parseStart("IMG_20261217_073000.mp4"))
        assertNull(ClipNames.parseStart("DashCam_20261217_073000.mp4.events"))
        assertNull(ClipNames.parseStart("DashCam_20261399_073000.mp4"))
        assertNull(ClipNames.parseStart("DashCam_.mp4"))
    }
    // endregion tests
}
