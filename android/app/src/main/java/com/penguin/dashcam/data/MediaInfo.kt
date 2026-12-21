package com.penguin.dashcam.data

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.util.Log
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** Reads facts and pictures from finished clips. */
object MediaInfo {
    private const val TAG = "MediaInfo"
    private const val THUMB_WIDTH = 320
    private const val THUMB_HEIGHT = 180
    private val durations = ConcurrentHashMap<String, Long>()

    // region reading
    /** Returns the length of a clip, or 0 when it cannot be read. Results are cached. */
    fun durationMs(file: File): Long {
        val key = file.path + file.length()
        return durations.getOrPut(key) {
            val text = read(file) { it.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION) }
            text?.toLongOrNull() ?: 0L
        }
    }

    /** Returns a small picture from [offsetMs] into the clip, or null when it cannot be read. */
    fun thumbnail(file: File, offsetMs: Long): Bitmap? {
        return read(file) {
            val frame = it.getFrameAtTime(maxOf(0L, offsetMs) * 1000)
            if (frame == null) null else shrink(frame)
        }
    }

    private fun shrink(frame: Bitmap): Bitmap {
        val scale = minOf(THUMB_WIDTH.toFloat() / frame.width, THUMB_HEIGHT.toFloat() / frame.height)
        val width = maxOf(1, (frame.width * scale).toInt())
        return Bitmap.createScaledBitmap(frame, width, maxOf(1, (frame.height * scale).toInt()), true)
    }

    private fun <T> read(file: File, block: (MediaMetadataRetriever) -> T?): T? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.path)
            block(retriever)
        } catch (e: RuntimeException) {
            Log.e(TAG, "read " + file.name + ": " + e.message)
            null
        } finally {
            retriever.release()
        }
    }
    // endregion reading
}
