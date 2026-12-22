package com.penguin.dashcam.link

import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.NotFoundException
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.penguin.dashcam.engine.PixelTap
import com.penguin.dashcam.engine.Pixels

/** Looks for the PC's pairing code in the camera picture. [onFound] runs once, on the engine's thread. */
class PairScanner(private val onFound: (Pairing) -> Unit) {
    private val reader = MultiFormatReader().apply {
        setHints(mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE), DecodeHintType.TRY_HARDER to true))
    }
    private var isDone = false

    // region scanning
    /** Returns the tap that feeds the scanner. */
    fun tap(): PixelTap {
        val everyMs = 400L
        return PixelTap(LONG_SIDE, everyMs, false) { look(it) }
    }

    private fun look(pixels: Pixels) {
        if (isDone) return
        val colors = IntArray(pixels.width * pixels.height) {
            val gray = pixels.brightness(it % pixels.width, it / pixels.width)
            (gray shl 16) or (gray shl 8) or gray
        }
        val image = BinaryBitmap(HybridBinarizer(RGBLuminanceSource(pixels.width, pixels.height, colors)))
        val text = try {
            reader.decodeWithState(image).text
        } catch (_: NotFoundException) {
            return
        }
        val pairing = Pairing.parse(text) ?: return
        isDone = true
        onFound(pairing)
    }
    // endregion scanning

    private companion object {
        const val LONG_SIDE = 1280
    }
}
