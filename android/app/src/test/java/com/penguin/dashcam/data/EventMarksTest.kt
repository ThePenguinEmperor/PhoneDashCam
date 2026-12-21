package com.penguin.dashcam.data

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Covers the marker file text.
 *
 * Run: ./gradlew testDebugUnitTest --tests "*EventMarksTest"
 */
class EventMarksTest {

    // region tests
    @Test
    fun readsBackWrittenEvents() {
        val events = listOf(ClipEvent(10, "Pinned by hand"), ClipEvent(20, "", false))
        assertEquals(events, EventMarks.parse(events.joinToString("") { EventMarks.toLine(it) }))
    }

    @Test
    fun skipsDamagedLines() {
        val events = EventMarks.parse("junk\n\n30|Hit\n4")
        assertEquals(listOf(ClipEvent(30, "Hit"), ClipEvent(4, "")), events)
    }

    @Test
    fun keepsAReasonOnOneLine() {
        val line = EventMarks.toLine(ClipEvent(5, "a|b\nc"))
        assertEquals("5|a b c|1\n", line)
    }
    // endregion tests
}
