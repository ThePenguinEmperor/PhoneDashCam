package com.penguin.dashcam.engine

import kotlin.math.atan
import kotlin.math.roundToInt

/** Plain calculations about lenses and video settings. */
object LensMath {
    private const val HEVC_BITS_PER_PIXEL = 0.13
    private const val AVC_BITS_PER_PIXEL = 0.19

    // region lenses
    /**
     * Returns the horizontal view angle in degrees.
     *
     * The physical size covers the whole pixel array, so it is scaled to the part the camera uses.
     */
    fun viewAngle(sensorWidthMm: Float, activeWidth: Int, arrayWidth: Int, focalMm: Float): Int {
        if (focalMm <= 0f || arrayWidth <= 0) return 0
        val usedWidth = sensorWidthMm * activeWidth / arrayWidth
        return Math.toDegrees(2.0 * atan(usedWidth / (2.0 * focalMm))).roundToInt()
    }
    // endregion lenses

    // region video
    /** Returns the video bit rate for a frame size, in bits per second. */
    fun bitRate(width: Int, height: Int, framesPerSecond: Int, useHevc: Boolean): Int {
        val bitsPerPixel = if (useHevc) HEVC_BITS_PER_PIXEL else AVC_BITS_PER_PIXEL
        return (width.toDouble() * height * framesPerSecond * bitsPerPixel).toInt()
    }

    /** Snaps a tilt reading to 0, 90, 180 or 270, and keeps [current] while the reading is between two sides. */
    fun snapRotation(tiltDegrees: Int, current: Int): Int {
        if (tiltDegrees < 0) return current
        val nearest = ((tiltDegrees + 45) / 90 % 4) * 90
        val distance = Math.floorMod(tiltDegrees - nearest + 180, 360) - 180
        return if (Math.abs(distance) <= 30) nearest else current
    }
    // endregion video
}
