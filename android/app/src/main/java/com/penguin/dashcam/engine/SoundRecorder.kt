package com.penguin.dashcam.engine

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaRecorder
import android.os.Handler
import android.util.Log
import java.nio.ByteBuffer
import kotlin.concurrent.thread

/** Records the microphone as AAC and hands it to a [ClipWriter] on [handler]. Failure only costs the sound. */
class SoundRecorder(private val writer: ClipWriter, private val handler: Handler) {
    private val tag = "SoundRecorder"
    @Volatile private var isRunning = true
    private val worker = thread(name = "sound") { run() }

    // region control
    /** Stops recording and waits until the microphone is free. */
    fun release() {
        isRunning = false
        worker.join(STOP_WAIT_MS)
    }

    private fun run() {
        try {
            record()
        } catch (e: IllegalStateException) {
            Log.e(tag, "run: " + e.message)
        } catch (e: IllegalArgumentException) {
            Log.e(tag, "run: " + e.message)
        } catch (e: java.io.IOException) {
            Log.e(tag, "run: " + e.message)
        }
    }
    // endregion control

    // region recording
    @SuppressLint("MissingPermission")
    private fun record() {
        val minimum = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val microphone = AudioRecord(
            MediaRecorder.AudioSource.CAMCORDER, RATE, AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT, maxOf(minimum, RATE)
        )
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        try {
            codec.configure(soundFormat(), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            microphone.startRecording()
            pump(microphone, codec)
            microphone.stop()
            codec.stop()
        } finally {
            microphone.release()
            codec.release()
        }
    }

    /**
     * Moves sound from the microphone to the encoder until stopped.
     *
     * Time is counted from samples, and set back to the clock when the two drift apart.
     */
    private fun pump(microphone: AudioRecord, codec: MediaCodec) {
        var timeUs = System.nanoTime() / 1000
        while (isRunning) {
            val index = codec.dequeueInputBuffer(WAIT_US)
            val input = if (index >= 0) codec.getInputBuffer(index) else null
            if (input != null) {
                val size = microphone.read(input, minOf(input.remaining(), CHUNK_BYTES))
                val lengthUs = maxOf(0, size) / 2 * 1_000_000L / RATE
                val clockUs = System.nanoTime() / 1000 - lengthUs
                if (Math.abs(clockUs - timeUs) > MAX_DRIFT_US) timeUs = clockUs
                codec.queueInputBuffer(index, 0, maxOf(0, size), timeUs, 0)
                timeUs += lengthUs
                check(size >= 0) { "microphone error " + size }
            }
            drain(codec)
        }
    }

    private fun drain(codec: MediaCodec) {
        val info = MediaCodec.BufferInfo()
        while (true) {
            val index = codec.dequeueOutputBuffer(info, 0)
            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                val format = codec.outputFormat
                handler.post { writer.setSoundFormat(format) }
            } else if (index >= 0) {
                deliver(codec, index, info)
            } else {
                return
            }
        }
    }

    private fun deliver(codec: MediaCodec, index: Int, info: MediaCodec.BufferInfo) {
        val data = codec.getOutputBuffer(index)
        val isConfig = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
        if (data != null && !isConfig && info.size > 0) {
            val copy = ByteBuffer.allocateDirect(info.size)
            data.position(info.offset).limit(info.offset + info.size)
            copy.put(data).flip()
            val copyInfo = MediaCodec.BufferInfo()
            copyInfo.set(0, info.size, info.presentationTimeUs, info.flags)
            handler.post { writer.writeSound(copy, copyInfo) }
        }
        codec.releaseOutputBuffer(index, false)
    }

    private fun soundFormat(): MediaFormat {
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, RATE, 1)
        format.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
        format.setInteger(MediaFormat.KEY_BIT_RATE, BIT_RATE)
        format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, CHUNK_BYTES)
        return format
    }
    // endregion recording

    private companion object {
        const val RATE = 48_000
        const val BIT_RATE = 96_000
        const val CHUNK_BYTES = 4096
        const val WAIT_US = 10_000L
        const val MAX_DRIFT_US = 200_000L
        const val STOP_WAIT_MS = 1000L
    }
}
