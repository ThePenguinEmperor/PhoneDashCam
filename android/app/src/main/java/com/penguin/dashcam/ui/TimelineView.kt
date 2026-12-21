package com.penguin.dashcam.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import com.penguin.dashcam.R
import com.penguin.dashcam.data.Clip
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** One long strip of time. Drag to move, pinch to zoom; the line in the middle is the picture shown. */
class TimelineView(context: Context, attributes: AttributeSet?) : View(context, attributes) {
    private val clock = SimpleDateFormat("HH:mm", Locale.US)
    private val density = resources.displayMetrics.density
    private val clipPaint = paint(R.color.timeline_clip)
    private val eventPaint = paint(R.color.event)
    private val cutPaint = paint(R.color.cut)
    private val centerPaint = paint(R.color.text)
    private val labelPaint = paint(R.color.text_dim).apply { textSize = 12 * density }
    private var clips: List<Clip> = emptyList()
    private var msPerPixel = HOUR_MS / (720f * density)
    private var isDragging = false
    private var centerMs = 0L

    /** The start of the part to save; 0 means not set. The part ends at the middle line. */
    var cutFromMs = 0L
        set(value) {
            field = value
            invalidate()
        }

    /** Called when a drag or tap ends, with the time now under the middle line. */
    var onSeek: ((Long) -> Unit)? = null

    private val drag = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true

        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, distanceX: Float, distanceY: Float): Boolean {
            isDragging = true
            moveBy((distanceX * msPerPixel).toLong())
            return true
        }

        override fun onSingleTapUp(e: MotionEvent): Boolean {
            moveBy(((e.x - width / 2f) * msPerPixel).toLong())
            onSeek?.invoke(centerMs)
            return true
        }
    })

    private val zoom = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            msPerPixel = (msPerPixel / detector.scaleFactor).coerceIn(MINUTE_MS / (120f * density), HOUR_MS / (12f * density))
            invalidate()
            return true
        }
    })

    // region content
    /** Sets the clips to show. */
    fun setClips(next: List<Clip>) {
        clips = next
        invalidate()
    }

    /** Moves the strip to a time, unless the user is dragging it. */
    fun follow(timeMs: Long) {
        if (isDragging) return
        centerMs = timeMs
        invalidate()
    }

    private fun moveBy(deltaMs: Long) {
        val first = clips.firstOrNull() ?: return
        centerMs = (centerMs + deltaMs).coerceIn(first.startMs, maxOf(first.startMs, clips.last().endMs))
        invalidate()
    }
    // endregion content

    // region View
    override fun onTouchEvent(event: MotionEvent): Boolean {
        zoom.onTouchEvent(event)
        if (!zoom.isInProgress) drag.onTouchEvent(event)
        val isEnd = event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL
        if (isEnd && isDragging) {
            isDragging = false
            onSeek?.invoke(centerMs)
        }
        return true
    }

    override fun onDraw(canvas: Canvas) {
        val top = 24 * density
        val bottom = height - 8 * density
        drawLabels(canvas)
        for (clip in clips) {
            val left = toX(clip.startMs)
            canvas.drawRect(left, top, maxOf(left + density, toX(clip.endMs) - density), bottom, clipPaint)
        }
        for (event in clips.flatMap { it.events }) {
            val middle = toX(event.timeMs)
            canvas.drawRect(middle - 1.5f * density, top, middle + 1.5f * density, bottom, eventPaint)
        }
        if (cutFromMs > 0) {
            val start = toX(cutFromMs)
            canvas.drawRect(minOf(start, width / 2f), bottom - 8 * density, maxOf(start, width / 2f), bottom, cutPaint)
        }
        canvas.drawRect(width / 2f - density, top - 4 * density, width / 2f + density, bottom + 4 * density, centerPaint)
    }
    // endregion View

    // region drawing
    private fun drawLabels(canvas: Canvas) {
        val halfMs = (width * msPerPixel / 2).toLong()
        val step = STEPS_MS.firstOrNull { it / msPerPixel >= 64 * density } ?: STEPS_MS.last()
        var mark = (centerMs - halfMs) / step * step
        while (mark < centerMs + halfMs) {
            canvas.drawText(clock.format(Date(mark)), toX(mark), 16 * density, labelPaint)
            mark += step
        }
    }

    private fun toX(timeMs: Long): Float {
        val fromCenter = (timeMs - centerMs) / msPerPixel
        return width / 2f + fromCenter
    }

    private fun paint(color: Int): Paint {
        val created = Paint(Paint.ANTI_ALIAS_FLAG)
        created.color = context.getColor(color)
        return created
    }
    // endregion drawing

    private companion object {
        const val MINUTE_MS = 60_000f
        const val HOUR_MS = 3_600_000f
        val STEPS_MS = listOf(1L, 5L, 10L, 30L, 60L, 180L, 360L).map { it * 60_000 }
    }
}
