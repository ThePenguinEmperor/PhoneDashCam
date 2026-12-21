package com.penguin.dashcam.data

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.util.Log
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer

/** Copies a time span out of one or more clips into a single new file, without re-encoding. */
class ClipCutter {
    private val tag = "ClipCutter"
    private val buffer = ByteBuffer.allocateDirect(BUFFER_BYTES)
    private val tracks = mutableMapOf<String, Int>()
    private val lastTimesUs = mutableMapOf<Int, Long>()

    // region cutting
    /**
     * Writes [fromMs]..[toMs] to [target]. The cut starts at the nearest earlier key frame.
     * @return False when nothing could be written, or the clips use different video settings.
     */
    fun cut(clips: List<Clip>, fromMs: Long, toMs: Long, target: File): Boolean {
        val parts = clips.filter { it.endMs > fromMs && it.startMs < toMs }.sortedBy { it.startMs }
        if (parts.isEmpty() || !haveSameVideo(parts)) return false
        val muxer = MediaMuxer(target.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        val isWritten = try {
            addTracks(muxer, parts.first())
            muxer.start()
            var baseUs = 0L
            for (part in parts) baseUs = copy(muxer, part, fromMs, toMs, baseUs)
            muxer.stop()
            baseUs > 0
        } catch (e: IOException) {
            Log.e(tag, "cut: " + e.message)
            false
        } catch (e: IllegalStateException) {
            Log.e(tag, "cut: " + e.message)
            false
        } finally {
            muxer.release()
        }
        if (!isWritten) target.delete()
        return isWritten
    }

    private fun addTracks(muxer: MediaMuxer, clip: Clip) {
        withExtractor(clip) { extractor ->
            for (index in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(index)
                tracks[kind(format)] = muxer.addTrack(format)
            }
        }
    }

    private fun copy(muxer: MediaMuxer, clip: Clip, fromMs: Long, toMs: Long, baseUs: Long): Long {
        return withExtractor(clip) { extractor ->
            val outputs = selectTracks(extractor)
            extractor.seekTo(maxOf(0L, fromMs - clip.startMs) * 1000, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            val firstUs = maxOf(0L, extractor.sampleTime)
            val untilUs = (toMs - clip.startMs) * 1000
            var endUs = baseUs
            while (extractor.sampleTime in 0..untilUs) {
                val timeUs = baseUs + extractor.sampleTime - firstUs
                writeSample(muxer, extractor, outputs.getValue(extractor.sampleTrackIndex), timeUs)
                endUs = maxOf(endUs, timeUs + FRAME_US)
                extractor.advance()
            }
            endUs
        }
    }

    private fun writeSample(muxer: MediaMuxer, extractor: MediaExtractor, track: Int, timeUs: Long) {
        val size = extractor.readSampleData(buffer, 0)
        if (size <= 0 || timeUs <= lastTimesUs.getOrDefault(track, -1L)) return
        val isKey = extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0
        val info = MediaCodec.BufferInfo()
        info.set(0, size, timeUs, if (isKey) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
        muxer.writeSampleData(track, buffer, info)
        lastTimesUs[track] = timeUs
    }
    // endregion cutting

    // region formats
    private fun haveSameVideo(parts: List<Clip>): Boolean {
        val shapes = parts.map { part ->
            withExtractor(part) { extractor ->
                (0 until extractor.trackCount).map { extractor.getTrackFormat(it) }
                    .filter { kind(it) == VIDEO }
                    .map { shape(it) }
            }
        }
        return shapes.first().isNotEmpty() && shapes.distinct().size == 1
    }

    private fun shape(format: MediaFormat): String {
        val size = format.getInteger(MediaFormat.KEY_WIDTH).toString() + "x" + format.getInteger(MediaFormat.KEY_HEIGHT)
        return format.getString(MediaFormat.KEY_MIME) + " " + size
    }

    private fun selectTracks(extractor: MediaExtractor): Map<Int, Int> {
        val outputs = mutableMapOf<Int, Int>()
        for (index in 0 until extractor.trackCount) {
            val output = tracks[kind(extractor.getTrackFormat(index))] ?: continue
            extractor.selectTrack(index)
            outputs[index] = output
        }
        return outputs
    }

    private fun kind(format: MediaFormat): String {
        val mime = format.getString(MediaFormat.KEY_MIME) ?: ""
        return mime.substringBefore("/")
    }

    private fun <T> withExtractor(clip: Clip, block: (MediaExtractor) -> T): T {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(clip.file.path)
            return block(extractor)
        } finally {
            extractor.release()
        }
    }
    // endregion formats

    private companion object {
        const val BUFFER_BYTES = 8 * 1024 * 1024
        const val FRAME_US = 33_333L
        const val VIDEO = "video"
    }
}
