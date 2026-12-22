package com.penguin.dashcam.engine

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Handler
import android.util.Log
import android.util.Size
import android.view.Surface

/** Compresses the pictures drawn on [surface] and hands the result to a [ClipWriter] on [handler]. */
class VideoEncoder(size: Size, useHevc: Boolean, private val writer: ClipWriter, handler: Handler) {
    private val tag = "VideoEncoder"
    private val codec: MediaCodec
    val surface: Surface

    init {
        val mime = if (useHevc && canEncodeHevc(size)) {
            MediaFormat.MIMETYPE_VIDEO_HEVC
        } else {
            MediaFormat.MIMETYPE_VIDEO_AVC
        }
        val frames = CameraSession.FRAMES_PER_SECOND
        val format = MediaFormat.createVideoFormat(mime, size.width, size.height)
        val bitRate = LensMath.bitRate(size.width, size.height, frames, mime == MediaFormat.MIMETYPE_VIDEO_HEVC)
        format.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
        format.setInteger(MediaFormat.KEY_BIT_RATE, bitRate)
        format.setInteger(MediaFormat.KEY_FRAME_RATE, frames)
        format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        codec = MediaCodec.createEncoderByType(mime)
        codec.setCallback(callback(), handler)
        try {
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            surface = codec.createInputSurface()
            codec.start()
        } catch (e: IllegalStateException) {
            codec.release()
            throw e
        } catch (e: IllegalArgumentException) {
            codec.release()
            throw e
        }
    }

    // region control
    /** Stops the encoder and frees its surface. */
    fun release() {
        try {
            codec.stop()
        } catch (e: IllegalStateException) {
            Log.e(tag, "release: " + e.message)
        }
        codec.release()
        surface.release()
    }

    private fun canEncodeHevc(size: Size): Boolean {
        val mime = MediaFormat.MIMETYPE_VIDEO_HEVC
        val encoders = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { it.isEncoder && mime in it.supportedTypes }
        return encoders.any { it.getCapabilitiesForType(mime).videoCapabilities?.isSizeSupported(size.width, size.height) == true }
    }
    // endregion control

    // region callback
    private fun callback() = object : MediaCodec.Callback() {
        override fun onInputBufferAvailable(codec: MediaCodec, index: Int) = Unit

        override fun onOutputBufferAvailable(codec: MediaCodec, index: Int, info: MediaCodec.BufferInfo) {
            try {
                val data = codec.getOutputBuffer(index)
                val isConfig = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                if (data != null && !isConfig && info.size > 0) writer.writeVideo(data, info)
                codec.releaseOutputBuffer(index, false)
            } catch (e: IllegalStateException) {
                Log.e(tag, "onOutputBufferAvailable: " + e.message)
            }
        }

        override fun onOutputFormatChanged(codec: MediaCodec, format: MediaFormat) = writer.setVideoFormat(format)

        override fun onError(codec: MediaCodec, e: MediaCodec.CodecException) {
            Log.e(tag, "onError: " + e.diagnosticInfo)
        }
    }
    // endregion callback
}
