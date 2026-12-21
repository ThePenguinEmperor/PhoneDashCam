package com.penguin.dashcam.engine

import android.media.MediaCodec
import android.media.MediaFormat
import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.util.MediaFormatUtil
import androidx.media3.container.Mp4LocationData
import androidx.media3.container.Mp4TimestampData
import androidx.media3.muxer.BufferInfo
import androidx.media3.muxer.Mp4Muxer
import androidx.media3.muxer.MuxerException
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer

/**
 * Writes encoded video and sound into a chain of clips, starting a new clip on a key frame.
 *
 * The file index is refreshed every second, so a clip stays playable if the app is killed.
 * All calls must come from one thread.
 * @param isGated True writes nothing until [hold] is called; the seconds before that call are saved too.
 * @param nextFile Gives the file for a clip whose first picture was taken at the given time, or null when nothing can be stored.
 */
class ClipWriter(
    private val clipLengthUs: Long,
    private val isGated: Boolean,
    private val nextFile: (Long) -> File?,
    private val onClosed: (File) -> Unit,
    private val location: () -> Pair<Double, Double>?,
    private val onFailure: (String) -> Unit
) {
    private val tag = "ClipWriter"
    private var videoFormat: MediaFormat? = null
    private var soundFormat: MediaFormat? = null
    private var muxer: Mp4Muxer? = null
    private var currentFile: File? = null
    private var videoTrack = NO_TRACK
    private var soundTrack = NO_TRACK
    private var startUs = 0L
    private var lastSoundUs = -1L
    private var writtenBytes = 0L
    private var hasLocation = false
    private var holdUntilUs = 0L
    private val ring = SampleRing(BEFORE_US)

    // region input
    /** Sets the video format; must come before any video sample. */
    fun setVideoFormat(format: MediaFormat) {
        videoFormat = format
        if (muxer != null) finish()
    }

    /** Sets the sound format. Sound joins the current clip at once. */
    fun setSoundFormat(format: MediaFormat) {
        soundFormat = format
        addSoundTrack()
    }

    /** Writes one video sample, and first moves to a new clip when the current one is full. */
    fun writeVideo(data: ByteBuffer, info: MediaCodec.BufferInfo) {
        val isKey = info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
        if (isGated && muxer != null && info.presentationTimeUs > holdUntilUs) finish()
        if (isGated && muxer == null) return keep(true, isKey, data, info)
        val isFull = info.presentationTimeUs - startUs >= clipLengthUs || writtenBytes >= MAX_CLIP_BYTES
        if (isKey && (muxer == null || isFull)) {
            finish()
            begin(info.presentationTimeUs)
        }
        write(videoTrack, data, info)
    }

    /** Writes one sound sample. Sound from before the clip's first picture is dropped. */
    fun writeSound(data: ByteBuffer, info: MediaCodec.BufferInfo) {
        if (isGated && muxer == null) return keep(false, false, data, info)
        if (soundTrack == NO_TRACK || info.presentationTimeUs < startUs) return
        if (info.presentationTimeUs <= lastSoundUs) return
        lastSoundUs = info.presentationTimeUs
        write(soundTrack, data, info)
    }

    /** Saves a gated recording until [untilUs] on the video clock, starting with the seconds before this call. */
    fun hold(untilUs: Long) {
        holdUntilUs = untilUs
        if (!isGated || muxer != null) return
        val before = ring.drain()
        val first = before.firstOrNull() ?: return
        begin(first.timeUs)
        for (sample in before) {
            val info = MediaCodec.BufferInfo()
            info.set(0, sample.data.size, sample.timeUs, if (sample.isKey) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
            if (sample.isVideo) write(videoTrack, ByteBuffer.wrap(sample.data), info) else writeSound(ByteBuffer.wrap(sample.data), info)
        }
    }

    private fun keep(isVideo: Boolean, isKey: Boolean, data: ByteBuffer, info: MediaCodec.BufferInfo) {
        val bytes = ByteArray(info.size)
        val source = data.duplicate()
        source.position(info.offset).limit(info.offset + info.size)
        source.get(bytes)
        ring.add(Sample(isVideo, isKey, info.presentationTimeUs, bytes))
    }
    // endregion input

    // region clips
    /** Closes the current clip, and drops it when it holds nothing. The next key frame starts a new one. */
    fun finish() {
        val closing = muxer ?: return
        muxer = null
        videoTrack = NO_TRACK
        soundTrack = NO_TRACK
        try {
            closing.close()
        } catch (e: MuxerException) {
            Log.e(tag, "finish: " + e.message)
        }
        val file = currentFile ?: return
        if (file.length() == 0L) file.delete() else onClosed(file)
    }

    private fun begin(timeUs: Long) {
        val format = videoFormat ?: return
        val ageMs = (System.nanoTime() / 1000 - timeUs) / 1000
        val startMs = System.currentTimeMillis() - ageMs
        val file = nextFile(startMs) ?: return onFailure("no storage for a new clip")
        try {
            val created = Mp4Muxer.Builder(FileOutputStream(file)).experimentalSetFreeSpaceAfterFileTypeBox(INDEX_BYTES).build()
            val seconds = Mp4TimestampData.unixTimeToMp4TimeSeconds(startMs)
            created.addMetadataEntry(Mp4TimestampData(seconds, seconds))
            videoTrack = created.addTrack(MediaFormatUtil.createFormatFromMediaFormat(format))
            muxer = created
            currentFile = file
            startUs = timeUs
            writtenBytes = 0
            hasLocation = false
            addSoundTrack()
        } catch (e: IOException) {
            onFailure("begin: " + e.message)
        } catch (e: MuxerException) {
            onFailure("begin: " + e.message)
        }
    }

    private fun addSoundTrack() {
        val format = soundFormat ?: return
        val target = muxer ?: return
        if (soundTrack != NO_TRACK) return
        try {
            soundTrack = target.addTrack(MediaFormatUtil.createFormatFromMediaFormat(format))
        } catch (e: MuxerException) {
            Log.e(tag, "addSoundTrack: " + e.message)
        }
    }

    private fun write(track: Int, data: ByteBuffer, info: MediaCodec.BufferInfo) {
        val target = muxer ?: return
        val isKey = info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
        val sample = data.duplicate()
        sample.position(info.offset).limit(info.offset + info.size)
        try {
            addLocation(target)
            val flags = if (isKey) C.BUFFER_FLAG_KEY_FRAME else 0
            target.writeSampleData(track, sample, BufferInfo(info.presentationTimeUs - startUs, info.size, flags))
            writtenBytes += info.size
        } catch (e: MuxerException) {
            finish()
            onFailure("write: " + e.message)
        }
    }

    private fun addLocation(target: Mp4Muxer) {
        if (hasLocation) return
        val (latitude, longitude) = location() ?: return
        target.addMetadataEntry(Mp4LocationData(latitude.toFloat(), longitude.toFloat()))
        hasLocation = true
    }
    // endregion clips

    private companion object {
        const val BEFORE_US = 10_000_000L
        const val NO_TRACK = -1
        const val INDEX_BYTES = 600_000
        const val MAX_CLIP_BYTES = 3_500_000_000L
    }
}
