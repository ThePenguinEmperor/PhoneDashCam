package com.penguin.dashcam.link

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Covers the pairing text, the address rule and update offers.
 *
 * Run: ./gradlew testDebugUnitTest --tests "*PairingTest"
 */
class PairingTest {
    private val tailscale = listOf(100, 64, 0, 9).joinToString(".")
    private val key = "0f".repeat(16)

    // region tests
    @Test
    fun readsBackItsOwnText() {
        val text = "DASHCAM1|8771|192.168.1.2,$tailscale|$key"
        assertEquals(text, Pairing.parse(text)?.toText())
    }

    @Test
    fun refusesInternetAddressesAndNames() {
        assertEquals(listOf("10.0.0.1", "172.16.0.1"), Pairing.usable(listOf("8.8.8.8", "10.0.0.1", "example.com", "172.16.0.1", "172.32.0.1")))
        assertNull(Pairing.parse("DASHCAM1|8771|8.8.8.8|$key"))
    }

    @Test
    fun refusesDamagedCodes() {
        assertNull(Pairing.parse("DASHCAM1|8771|10.0.0.1|short"))
        assertNull(Pairing.parse("https://example.com"))
    }

    @Test
    fun offersOnlyNewerBuilds() {
        val sha256 = "a".repeat(64)
        assertEquals(Offer(5, 10, sha256), Updater.usable(5, 10, sha256, 4))
        assertNull(Updater.usable(4, 10, sha256, 4))
        assertNull(Updater.usable(5, 10, "bad", 4))
    }
    // endregion tests
}
