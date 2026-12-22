package com.penguin.dashcam.engine

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import android.util.Size
import android.view.Surface
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** What to record with. */
data class RecorderConfig(
    val lens: Lens,
    val size: Size,
    val useHevc: Boolean,
    val clipMinutes: Int,
    val recordSound: Boolean,
    val showOverlay: Boolean,
    val isGated: Boolean
)

/** What the engine asks from, and tells to, its owner. Calls come from the engine's threads. */
interface RecorderHost {
    /** Returns the file for a clip that starts at [startMs], or null when nothing can be stored. */
    fun nextClipFile(startMs: Long): File?

    /** Tells that a clip is complete. */
    fun onClipClosed(file: File)

    /** Returns the current position, or null when there is no fix. */
    fun position(): Pair<Double, Double>?

    /** Tells whether the camera is delivering pictures. */
    fun onCameraState(isWorking: Boolean)

    /** Tells that recording stopped because clips cannot be written. */
    fun onRecordingFailed(reason: String)
}

/**
 * Runs the camera for the live view and for recording.
 *
 * The camera stays open while either is wanted, and is reopened when another app takes it.
 */
class RecorderEngine(private val context: Context, private val host: RecorderHost) {
    private val tag = "RecorderEngine"
    private val glThread = HandlerThread("engine").apply { start() }
    private val writerThread = HandlerThread("writer").apply { start() }
    private val handler = Handler(glThread.looper)
    private val writerHandler = Handler(writerThread.looper)
    private val camera = CameraSession(context, handler) { scheduleRetry() }
    private val overlay = OverlayText()
    private val retry = Runnable { openCamera() }
    private val watch = Runnable { checkFrames() }
    private var config: RecorderConfig? = null
    private var stage: GlStage? = null
    private var stageSurface: Surface? = null
    private var previewSurface: Surface? = null
    private var previewRotation = 0
    private var videoRotation = 90
    private var isRecording = false
    private var writer: ClipWriter? = null
    private var encoder: VideoEncoder? = null
    private var sound: SoundRecorder? = null
    private var clockOffsetNs = Long.MIN_VALUE
    private var lastFrameMs = 0L
    private var lastOverlaySecond = 0L
    private val taps = mutableMapOf<String, PixelTap>()

    // region control
    /** Sets what to record with. A running recording moves to a new clip with the new settings. */
    fun configure(next: RecorderConfig) = onEngine {
        if (next == config) return@onEngine
        val wasEncoding = encoder != null
        stopEncoding()
        closeCamera()
        config = next
        update()
        if (wasEncoding && encoder == null) startEncoding()
    }

    /** Shows the live view on [surface], turned for a display rotated by [rotation] degrees. */
    fun showPreview(surface: Surface, rotation: Int) = onEngine {
        previewSurface = surface
        previewRotation = rotation
        stage?.setPreview(surface, rotation)
        update()
    }

    /** Stops the live view. Returns only when the surface is no longer in use. */
    fun hidePreview() {
        val done = CountDownLatch(1)
        onEngine {
            previewSurface = null
            stage?.setPreview(null, 0)
            update()
            done.countDown()
        }
        done.await(SURFACE_WAIT_MS, TimeUnit.MILLISECONDS)
    }

    /** Starts recording clips. */
    fun startRecording() = onEngine {
        isRecording = true
        update()
        if (encoder == null) startEncoding()
    }

    /** Stops recording and closes the last clip, then runs [onDone]. */
    fun stopRecording(onDone: () -> Unit) = onEngine {
        isRecording = false
        stopEncoding()
        update()
        onDone()
    }

    /** Sets which way up the phone is held, in degrees. A change starts a new clip. */
    fun setVideoRotation(rotation: Int) = onEngine {
        if (rotation == videoRotation) return@onEngine
        videoRotation = rotation
        if (encoder != null) {
            stopEncoding()
            startEncoding()
        }
    }

    /** Keeps a gated recording saving for the next 30 seconds, including the seconds before this call. */
    fun trigger() = onEngine {
        val current = writer ?: return@onEngine
        writerHandler.post { current.hold(System.nanoTime() / 1000 + HOLD_MS * 1000) }
    }

    /** Starts or, with null, stops handing out small copies of the picture. The camera runs while there is any tap. */
    fun setTap(name: String, tap: PixelTap?) = onEngine {
        if (tap == null) taps.remove(name) else taps[name] = tap
        update()
    }

    /** Switches the lamp next to the current lens. */
    fun setTorch(isOn: Boolean) = onEngine { camera.setTorch(isOn) }

    /** Stops everything and ends the engine's threads. */
    fun release() = onEngine {
        isRecording = false
        previewSurface = null
        taps.clear()
        stopEncoding()
        closeCamera()
        writerThread.quitSafely()
        glThread.quitSafely()
    }

    private fun onEngine(action: () -> Unit) {
        handler.post(action)
    }
    // endregion control

    // region camera
    private fun update() {
        val isWanted = isRecording || previewSurface != null || taps.isNotEmpty()
        if (isWanted && stage == null) createStage()
        if (!isWanted) closeCamera()
    }

    private fun createStage() {
        val current = config ?: return
        try {
            val created = GlStage(handler, current.size, current.lens.sensorOrientation) { onFrame() }
            stage = created
            stageSurface = Surface(created.cameraTarget)
            previewSurface?.let { created.setPreview(it, previewRotation) }
            openCamera()
        } catch (e: IllegalStateException) {
            Log.e(tag, "createStage: " + e.message)
            host.onCameraState(false)
        }
    }

    private fun openCamera() {
        val target = stageSurface ?: return
        val current = config ?: return
        handler.removeCallbacks(retry)
        handler.removeCallbacks(watch)
        lastFrameMs = SystemClock.elapsedRealtime()
        camera.open(current.lens, target)
        handler.postDelayed(watch, WATCH_MS)
    }

    private fun closeCamera() {
        handler.removeCallbacks(retry)
        handler.removeCallbacks(watch)
        camera.close()
        stageSurface?.release()
        stageSurface = null
        stage?.release()
        stage = null
    }

    private fun scheduleRetry() {
        host.onCameraState(false)
        handler.removeCallbacks(retry)
        handler.postDelayed(retry, RETRY_MS)
    }

    private fun checkFrames() {
        if (SystemClock.elapsedRealtime() - lastFrameMs > STALL_MS) {
            Log.e(tag, "checkFrames: no pictures, reopening the camera")
            camera.close()
            scheduleRetry()
        } else {
            handler.postDelayed(watch, WATCH_MS)
        }
    }
    // endregion camera

    // region frames
    private fun onFrame() {
        val current = stage ?: return
        val cameraTimeNs = current.takeFrame()
        lastFrameMs = SystemClock.elapsedRealtime()
        host.onCameraState(true)
        refreshOverlay(current)
        if (encoder != null) current.drawToEncoder(videoTime(cameraTimeNs))
        current.drawToPreview()
        serveTaps(current)
    }

    private fun serveTaps(current: GlStage) {
        for (tap in taps.values.toList()) {
            if (lastFrameMs - tap.lastMs < tap.intervalMs) continue
            tap.lastMs = lastFrameMs
            current.grab(tap.longSide, videoRotation, tap.hasOverlay)?.let { tap.onPixels(it) }
        }
    }

    /** Moves a camera timestamp onto the clock that the sound uses. */
    private fun videoTime(cameraTimeNs: Long): Long {
        val nowNs = System.nanoTime()
        if (clockOffsetNs == Long.MIN_VALUE || Math.abs(cameraTimeNs + clockOffsetNs - nowNs) > MAX_CLOCK_GAP_NS) {
            clockOffsetNs = nowNs - cameraTimeNs
        }
        return cameraTimeNs + clockOffsetNs
    }

    private fun refreshOverlay(current: GlStage) {
        val nowMs = System.currentTimeMillis()
        if (nowMs / 1000 == lastOverlaySecond) return
        lastOverlaySecond = nowMs / 1000
        if (config?.showOverlay != true) return current.setOverlay(null)
        val position = host.position()
        val picture = overlay.picture(overlay.line(nowMs, position?.first, position?.second))
        current.setOverlay(picture)
        picture.recycle()
    }
    // endregion frames

    // region encoding
    private fun startEncoding() {
        val current = config ?: return
        val currentStage = stage ?: return fail("the camera view could not start")
        val lengthUs = current.clipMinutes * 60_000_000L
        val created = ClipWriter(lengthUs, current.isGated, host::nextClipFile, host::onClipClosed, host::position) { fail(it) }
        try {
            val video = VideoEncoder(currentStage.pictureSize(videoRotation), current.useHevc, created, writerHandler)
            currentStage.setEncoder(video.surface, videoRotation)
            encoder = video
            writer = created
            sound = if (current.recordSound) SoundRecorder(created, writerHandler) else null
        } catch (e: IllegalStateException) {
            fail("startEncoding: " + e.message)
        } catch (e: IllegalArgumentException) {
            fail("startEncoding: " + e.message)
        } catch (e: java.io.IOException) {
            fail("startEncoding: " + e.message)
        }
    }

    private fun stopEncoding() {
        stage?.setEncoder(null, 0)
        sound?.release()
        sound = null
        encoder?.release()
        encoder = null
        val closing = writer ?: return
        writer = null
        val done = CountDownLatch(1)
        writerHandler.post {
            closing.finish()
            done.countDown()
        }
        done.await(CLOSE_WAIT_MS, TimeUnit.MILLISECONDS)
    }

    private fun fail(reason: String) = onEngine {
        if (!isRecording) return@onEngine
        Log.e(tag, reason)
        isRecording = false
        stopEncoding()
        update()
        host.onRecordingFailed(reason)
    }
    // endregion encoding

    private companion object {
        const val HOLD_MS = 30_000L
        const val SURFACE_WAIT_MS = 1000L
        const val CLOSE_WAIT_MS = 5000L
        const val RETRY_MS = 1000L
        const val WATCH_MS = 3000L
        const val STALL_MS = 6000L
        const val MAX_CLOCK_GAP_NS = 500_000_000L
    }
}
