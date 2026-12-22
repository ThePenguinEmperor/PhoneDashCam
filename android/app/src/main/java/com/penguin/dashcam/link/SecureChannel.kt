package com.penguin.dashcam.link

import org.json.JSONException
import org.json.JSONObject
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** A message: a few named values, and optional raw bytes such as a picture. */
class Message(val head: JSONObject, val body: ByteArray = ByteArray(0))

/**
 * Sends and receives encrypted messages with the paired PC.
 *
 * Both sides send a random start value. Each direction then gets its own AES-256-GCM key, made from the shared secret and
 * both values, and counts its messages. So nobody without the secret can read, change, replay or join the connection.
 */
class SecureChannel(input: InputStream, output: OutputStream, secret: ByteArray) {
    private val source = DataInputStream(input.buffered())
    private val sink = DataOutputStream(output.buffered())
    private val sendKey: SecretKeySpec
    private val receiveKey: SecretKeySpec
    private var sent = 0L
    private var received = 0L

    init {
        val mine = ByteArray(START_BYTES).also { SecureRandom().nextBytes(it) }
        sink.write(MARK)
        sink.write(mine)
        sink.flush()
        val theirs = ByteArray(START_BYTES)
        source.readFully(theirs)
        sendKey = key(secret, "phone", mine, theirs)
        receiveKey = key(secret, "pc", mine, theirs)
    }

    // region messages
    /** Sends one message. Safe to call from any thread. */
    @Synchronized
    fun send(message: Message) {
        val head = message.head.toString().toByteArray()
        val plain = ByteBuffer.allocate(4 + head.size + message.body.size).putInt(head.size).put(head).put(message.body).array()
        val sealed = crypt(Cipher.ENCRYPT_MODE, sendKey, sent++, plain)
        sink.writeInt(sealed.size)
        sink.write(sealed)
        sink.flush()
    }

    /** Waits for the next message. Throws an IOException when the connection ends or the other side has no valid key. */
    fun receive(): Message {
        val size = source.readInt()
        if (size !in 1..MOST_BYTES) throw IOException("bad message size")
        val sealed = ByteArray(size)
        source.readFully(sealed)
        val plain = ByteBuffer.wrap(crypt(Cipher.DECRYPT_MODE, receiveKey, received++, sealed))
        val headSize = if (plain.remaining() >= 4) plain.getInt() else -1
        if (headSize !in 2..plain.remaining()) throw IOException("bad message head")
        val head = ByteArray(headSize).also { plain.get(it) }
        val body = ByteArray(plain.remaining()).also { plain.get(it) }
        try {
            return Message(JSONObject(String(head)), body)
        } catch (e: JSONException) {
            throw IOException("bad message text", e)
        }
    }
    // endregion messages

    // region keys
    private fun key(secret: ByteArray, side: String, phone: ByteArray, pc: ByteArray): SecretKeySpec {
        val mac = hmac(secret, side.toByteArray() + phone + pc)
        return SecretKeySpec(mac, "AES")
    }

    private fun crypt(mode: Int, key: SecretKeySpec, count: Long, data: ByteArray): ByteArray {
        val nonce = ByteBuffer.allocate(12).putInt(0).putLong(count).array()
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(mode, key, GCMParameterSpec(128, nonce))
            return cipher.doFinal(data)
        } catch (e: GeneralSecurityException) {
            throw IOException("wrong key or changed data", e)
        }
    }
    // endregion keys

    companion object {
        const val START_BYTES = 32
        private const val MOST_BYTES = 4 * 1024 * 1024
        private val MARK = "DCL1".toByteArray()

        /** Returns the HMAC-SHA256 of [data]. */
        fun hmac(secret: ByteArray, data: ByteArray): ByteArray {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(secret, "HmacSHA256"))
            return mac.doFinal(data)
        }
    }
}
