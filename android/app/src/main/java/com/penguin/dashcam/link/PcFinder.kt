package com.penguin.dashcam.link

import android.util.Log
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.security.MessageDigest
import java.security.SecureRandom

/** Looks for the paired PC on the same Wi-Fi with one broadcast. Only a PC that knows the secret can answer it. */
object PcFinder {
    private const val TAG = "PcFinder"
    private const val WAIT_MS = 1500
    private const val PROOF_BYTES = 16
    private val question = "DCQ1".toByteArray()
    private val answer = "DCA1".toByteArray()

    /** Returns the PC's address, or null when it does not answer. */
    fun find(pairing: Pairing): String? {
        val start = ByteArray(PROOF_BYTES).also { SecureRandom().nextBytes(it) }
        val proof = SecureChannel.hmac(pairing.secret, "find".toByteArray() + start).copyOf(PROOF_BYTES)
        val expected = answer + SecureChannel.hmac(pairing.secret, "here".toByteArray() + start).copyOf(PROOF_BYTES)
        try {
            DatagramSocket().use { socket ->
                socket.broadcast = true
                socket.soTimeout = WAIT_MS
                val data = question + start + proof
                socket.send(DatagramPacket(data, data.size, InetAddress.getByName("255.255.255.255"), pairing.port))
                val reply = DatagramPacket(ByteArray(64), 64)
                socket.receive(reply)
                val isGenuine = MessageDigest.isEqual(reply.data.copyOf(reply.length), expected)
                return if (isGenuine) reply.address.hostAddress else null
            }
        } catch (e: IOException) {
            Log.i(TAG, "find: " + e.message)
            return null
        }
    }
}
