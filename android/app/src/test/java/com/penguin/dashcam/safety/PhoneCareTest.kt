package com.penguin.dashcam.safety

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Covers when recording rests, and the armed hours.
 *
 * Run: ./gradlew testDebugUnitTest --tests "*PhoneCareTest"
 */
class PhoneCareTest {

    // region tests
    @Test
    fun restsWhenHotUntilClearlyCooler() {
        assertEquals(Rest.HOT, PhoneCare.rest(Battery(80, true, 50), null))
        assertEquals(Rest.HOT, PhoneCare.rest(Battery(80, true, 47), Rest.HOT))
        assertNull(PhoneCare.rest(Battery(80, true, 44), Rest.HOT))
    }

    @Test
    fun restsWhenEmptyUnlessCharging() {
        assertEquals(Rest.LOW, PhoneCare.rest(Battery(10, false, 30), null))
        assertNull(PhoneCare.rest(Battery(5, true, 30), Rest.LOW))
    }

    @Test
    fun armsOverMidnight() {
        val night = Schedule(22 * 60, 6 * 60)
        assertEquals(listOf(true, true, false), listOf(23 * 60, 60, 12 * 60).map { night.isArmed(it) })
    }

    @Test
    fun equalTimesMeanAlways() {
        val always = Schedule(0, 0)
        assertEquals(true, always.isArmed(700))
    }
    // endregion tests
}
