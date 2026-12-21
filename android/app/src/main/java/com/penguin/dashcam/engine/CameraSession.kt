package com.penguin.dashcam.engine

import android.annotation.SuppressLint
import android.content.Context
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.OutputConfiguration
import android.os.Build
import android.os.Handler
import android.util.Log
import android.util.Range
import android.view.Surface

/** Keeps one lens streaming into a surface. All calls and callbacks run on [handler]. */
class CameraSession(
    context: Context,
    private val handler: Handler,
    private val onFailure: () -> Unit
) {
    private val tag = "CameraSession"
    private val manager = context.getSystemService(CameraManager::class.java)
    private var device: CameraDevice? = null
    private var generation = 0
    private var session: CameraCaptureSession? = null
    private var request: CaptureRequest.Builder? = null
    private var isTorchOn = false

    // region lifecycle
    /** Opens the lens and starts streaming. Reports through onFailure when the camera is taken or breaks. */
    @SuppressLint("MissingPermission")
    fun open(lens: Lens, target: Surface) {
        close()
        val ticket = generation
        try {
            manager.openCamera(lens.cameraId, deviceCallback(ticket, lens, target), handler)
        } catch (e: CameraAccessException) {
            fail(ticket, "open: " + e.message)
        } catch (e: SecurityException) {
            fail(ticket, "open: " + e.message)
        } catch (e: IllegalArgumentException) {
            fail(ticket, "open: " + e.message)
        }
    }

    /** Releases the camera. Later callbacks from the old session are ignored. */
    fun close() {
        generation++
        session = null
        request = null
        device?.close()
        device = null
    }

    /** Switches the lamp next to this lens. It stays as set when the lens is opened again. */
    fun setTorch(isOn: Boolean) {
        isTorchOn = isOn
        val current = session ?: return
        stream(generation, current)
    }

    private fun fail(ticket: Int, reason: String) {
        if (ticket != generation) return
        Log.e(tag, reason)
        close()
        onFailure()
    }
    // endregion lifecycle

    // region callbacks
    private fun deviceCallback(ticket: Int, lens: Lens, target: Surface) = object : CameraDevice.StateCallback() {
        override fun onOpened(camera: CameraDevice) {
            if (ticket != generation) {
                camera.close()
                return
            }
            device = camera
            startStream(ticket, camera, lens, target)
        }

        override fun onDisconnected(camera: CameraDevice) {
            camera.close()
            fail(ticket, "camera taken by another app")
        }

        override fun onError(camera: CameraDevice, error: Int) {
            camera.close()
            fail(ticket, "camera error " + error)
        }
    }

    private fun startStream(ticket: Int, camera: CameraDevice, lens: Lens, target: Surface) {
        try {
            val output = OutputConfiguration(target)
            if (lens.physicalId != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                output.setPhysicalCameraId(lens.physicalId)
            }
            request = buildRequest(camera, lens, target)
            @Suppress("DEPRECATION")
            camera.createCaptureSessionByOutputConfigurations(listOf(output), sessionCallback(ticket), handler)
        } catch (e: CameraAccessException) {
            fail(ticket, "startStream: " + e.message)
        } catch (e: IllegalStateException) {
            fail(ticket, "startStream: " + e.message)
        } catch (e: IllegalArgumentException) {
            fail(ticket, "startStream: " + e.message)
        }
    }

    private fun sessionCallback(ticket: Int) = object : CameraCaptureSession.StateCallback() {
        override fun onConfigured(session: CameraCaptureSession) {
            if (ticket != generation) return
            this@CameraSession.session = session
            stream(ticket, session)
        }

        override fun onConfigureFailed(session: CameraCaptureSession) = fail(ticket, "session refused")
    }

    private fun stream(ticket: Int, current: CameraCaptureSession) {
        val builder = request ?: return
        val lamp = if (isTorchOn) CaptureRequest.FLASH_MODE_TORCH else CaptureRequest.FLASH_MODE_OFF
        builder.set(CaptureRequest.FLASH_MODE, lamp)
        try {
            current.setRepeatingRequest(builder.build(), null, handler)
        } catch (e: CameraAccessException) {
            fail(ticket, "stream: " + e.message)
        } catch (e: IllegalStateException) {
            fail(ticket, "stream: " + e.message)
        }
    }
    // endregion callbacks

    // region request
    private fun buildRequest(camera: CameraDevice, lens: Lens, target: Surface): CaptureRequest.Builder {
        val info = manager.getCameraCharacteristics(lens.physicalId ?: lens.cameraId)
        val builder = camera.createCaptureRequest(CameraDevice.TEMPLATE_RECORD)
        builder.addTarget(target)
        val focusModes = info.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES) ?: intArrayOf()
        if (CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO in focusModes) {
            builder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO)
        }
        frameRate(info)?.let { builder.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, it) }
        builder.set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_OFF)
        return builder
    }

    private fun frameRate(info: CameraCharacteristics): Range<Int>? {
        val ranges = info.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES) ?: return null
        return ranges.filter { it.upper == FRAMES_PER_SECOND }.maxByOrNull { it.lower }
    }
    // endregion request

    companion object {
        const val FRAMES_PER_SECOND = 30
    }
}
