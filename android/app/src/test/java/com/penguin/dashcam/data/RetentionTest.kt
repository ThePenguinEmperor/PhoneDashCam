package com.penguin.dashcam.data

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Covers which clips the loop may delete.
 *
 * Run: ./gradlew testDebugUnitTest --tests "*RetentionTest"
 */
class RetentionTest {
    private val dayMs = 86_400_000L
    private val old = clip("old", 0)
    private val pinned = clip("pinned", 1).copy(events = listOf(ClipEvent(1, "Hit")))
    private val saved = clip("saved", 2).copy(isSaved = true)
    private val recent = clip("recent", 9 * dayMs)
    private val all = listOf(recent, saved, pinned, old)

    // region tests
    @Test
    fun expiresOnlyOldUnprotectedClips() {
        val expired = Retention.expired(all, 10 * dayMs, 7)
        assertEquals(listOf(old), expired)
    }

    @Test
    fun freesTheOldestFirst() {
        assertEquals(listOf(old), Retention.toFreeSpace(all, 0, 100))
        assertEquals(listOf(old, recent), Retention.toFreeSpace(all, 0, 101))
    }

    @Test
    fun deletesNothingWhenThereIsRoom() {
        val chosen = Retention.toFreeSpace(all, 500, 500)
        assertEquals(emptyList<Clip>(), chosen)
    }
    // endregion tests

    private fun clip(name: String, startMs: Long) = Clip(File(name), startMs, startMs + 1000, 100, emptyList(), false)
}
