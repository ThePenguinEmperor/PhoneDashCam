package com.penguin.dashcam.link

import android.graphics.Bitmap
import com.penguin.dashcam.engine.PixelTap
import com.penguin.dashcam.engine.Pixels
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** Turns small camera pictures into JPEGs and sends them to the PC, dropping pictures while the connection is slow. */
class LiveView(private val link: PcLink) {
    private val worker = Executors.newSingleThreadExecutor()
    private val isBusy = AtomicBoolean(false)

    // region pictures
    /** Returns the tap that feeds the live view. */
    fun tap(): PixelTap {
        val head = JSONObject().put("type", "frame")
        return PixelTap(LONG_SIDE, INTERVAL_MS, true) { send(head, it) }
    }

    /** Sends one picture with [head], unless an earlier one is still on its way. */
    fun send(head: JSONObject, pixels: Pixels) {
        if (!isBusy.compareAndSet(false, true)) return
        worker.execute {
            link.send(Message(head, jpeg(pixels)))
            isBusy.set(false)
        }
    }

    /** Sends one picture with [head], waiting for earlier ones. */
    fun sendSurely(head: JSONObject, pixels: Pixels) {
        worker.execute { link.send(Message(head, jpeg(pixels))) }
    }

    private fun jpeg(pixels: Pixels): ByteArray {
        val bitmap = Bitmap.createBitmap(pixels.width, pixels.height, Bitmap.Config.ARGB_8888)
        bitmap.copyPixelsFromBuffer(ByteBuffer.wrap(pixels.rgba))
        val output = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, QUALITY, output)
        bitmap.recycle()
        return output.toByteArray()
    }
    // endregion pictures

    private companion object {
        const val LONG_SIDE = 640
        const val INTERVAL_MS = 125L
        const val QUALITY = 60
    }
}
