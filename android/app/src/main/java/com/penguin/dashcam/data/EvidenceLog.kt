package com.penguin.dashcam.data

import android.util.Log
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/**
 * Lists the SHA-256 of every finished clip in one chain: each line's seal also covers the seal before it.
 * With a copy of the log kept elsewhere, a clip or line changed later no longer fits.
 *
 * A line is name|bytes|sha256|seal. Calls must come from one thread at a time.
 */
class EvidenceLog(private val file: File) {
    private val tag = "EvidenceLog"

    // region chain
    /** Adds a finished clip to the chain, unless it is listed already. */
    fun add(clip: File) {
        try {
            val lines = read().lines().filter { it.isNotEmpty() }
            if (lines.any { it.substringBefore("|") == clip.name }) return
            val hash = hash(clip)
            file.appendText(line(lines.lastOrNull(), clip.name, clip.length(), hash) + "\n")
        } catch (e: IOException) {
            Log.e(tag, "add " + clip.name + ": " + e.message)
        }
    }

    /** Returns the whole log. */
    fun read(): String {
        return if (file.isFile) file.readText() else ""
    }
    // endregion chain

    companion object {

        // region sums
        /** Builds the line that follows [previous], which is null for the first line. */
        fun line(previous: String?, name: String, bytes: Long, sha256: String): String {
            val before = previous?.substringAfterLast("|") ?: ""
            val facts = listOf(name, bytes.toString(), sha256).joinToString("|")
            val seal = hex(MessageDigest.getInstance("SHA-256").digest((before + "|" + facts).toByteArray()))
            return "$facts|$seal"
        }

        /** Returns the SHA-256 of a file as lower case hex. */
        fun hash(source: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            source.inputStream().use { input ->
                val buffer = ByteArray(1 shl 16)
                var count = input.read(buffer)
                while (count >= 0) {
                    digest.update(buffer, 0, count)
                    count = input.read(buffer)
                }
            }
            return hex(digest.digest())
        }

        private fun hex(bytes: ByteArray): String {
            val pairs = bytes.map { "%02x".format(it) }
            return pairs.joinToString("")
        }
        // endregion sums
    }
}
