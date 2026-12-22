package com.penguin.dashcam.data

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Covers how marked clips become the event list.
 *
 * Run: ./gradlew testDebugUnitTest --tests "*EventListTest"
 */
class EventListTest {
    private val hit = ClipEvent(1500, "Crash")

    // region tests
    @Test
    fun showsASharedEventOnceOnTheClipThatHoldsIt() {
        val rows = EventList.rows(listOf(clip("a", 0, hit), clip("b", 1000, hit), clip("c", 2000, hit)))
        assertEquals(listOf("b"), rows.map { it.clip.file.name })
    }

    @Test
    fun putsTheNewestFirstAndAddsSavedParts() {
        val saved = clip("s", 5000).copy(isSaved = true)
        val rows = EventList.rows(listOf(clip("b", 1000, hit), saved))
        assertEquals(listOf(5000L, 1500L), rows.map { it.timeMs })
    }
    // endregion tests

    private fun clip(name: String, startMs: Long, vararg events: ClipEvent) =
        Clip(File(name), startMs, startMs + 999, 1, events.toList(), false)
}
