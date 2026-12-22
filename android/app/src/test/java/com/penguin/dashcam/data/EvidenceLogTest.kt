package com.penguin.dashcam.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * Covers how the evidence lines are chained.
 *
 * Run: ./gradlew testDebugUnitTest --tests "*EvidenceLogTest"
 */
class EvidenceLogTest {

    // region tests
    @Test
    fun keepsTheFactsReadable() {
        val line = EvidenceLog.line(null, "a.mp4", 7, "ff")
        assertEquals("a.mp4|7|ff", line.substringBeforeLast("|"))
    }

    @Test
    fun sealsDependOnTheLineBefore() {
        val first = EvidenceLog.line(null, "a.mp4", 7, "ff")
        val other = EvidenceLog.line(null, "a.mp4", 8, "ff")
        assertNotEquals(EvidenceLog.line(first, "b.mp4", 1, "00"), EvidenceLog.line(other, "b.mp4", 1, "00"))
    }
    // endregion tests
}
