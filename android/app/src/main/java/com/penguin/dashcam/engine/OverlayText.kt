package com.penguin.dashcam.engine

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.ceil

/** Makes the line of text that is burned into the video. */
class OverlayText {
    private val clock = SimpleDateFormat("yyyy-MM-dd HH:mm:ss XXX", Locale.US)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = TEXT_SIZE
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    }

    // region text
    /** Returns the local time with its UTC offset, and the position when it is known. */
    fun line(nowMs: Long, latitude: Double?, longitude: Double?): String {
        val time = clock.format(Date(nowMs))
        if (latitude == null || longitude == null) return time
        return time + String.format(Locale.US, "  %.5f, %.5f", latitude, longitude)
    }

    /** Draws a line of text on a half-transparent black strip. */
    fun picture(line: String): Bitmap {
        val width = ceil(paint.measureText(line)).toInt() + 2 * PADDING
        val bitmap = Bitmap.createBitmap(width, HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.argb(140, 0, 0, 0))
        val baseline = HEIGHT / 2f - (paint.ascent() + paint.descent()) / 2f
        canvas.drawText(line, PADDING.toFloat(), baseline, paint)
        return bitmap
    }
    // endregion text

    private companion object {
        const val TEXT_SIZE = 40f
        const val HEIGHT = 56
        const val PADDING = 16
    }
}
