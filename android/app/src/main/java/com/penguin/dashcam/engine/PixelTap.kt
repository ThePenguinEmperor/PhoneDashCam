package com.penguin.dashcam.engine

/** A small copy of the camera picture, 4 bytes per pixel (red, green, blue, alpha), top row first. */
class Pixels(val width: Int, val height: Int, val rgba: ByteArray) {

    /** Returns the brightness of one pixel, 0 to 255. */
    fun brightness(x: Int, y: Int): Int {
        val start = (y * width + x) * 4
        val red = rgba[start].toInt() and 0xFF
        val green = rgba[start + 1].toInt() and 0xFF
        val blue = rgba[start + 2].toInt() and 0xFF
        return (red * 77 + green * 150 + blue * 29) shr 8
    }
}

/**
 * Asks the engine for small copies of the picture. [onPixels] runs on the engine's thread and must be quick.
 * @property longSide Length of the longer side in pixels; the shape follows the video.
 * @property hasOverlay False leaves the running clock out, which matters for motion detection.
 */
class PixelTap(val longSide: Int, val intervalMs: Long, val hasOverlay: Boolean, val onPixels: (Pixels) -> Unit) {
    var lastMs = 0L
}
