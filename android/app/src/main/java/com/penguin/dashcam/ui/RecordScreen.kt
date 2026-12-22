package com.penguin.dashcam.ui

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.display.DisplayManager
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.format.DateUtils
import android.text.format.Formatter
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import android.widget.Toast
import com.penguin.dashcam.R
import com.penguin.dashcam.RecorderService
import com.penguin.dashcam.engine.CameraSession
import com.penguin.dashcam.engine.LensMath
import com.penguin.dashcam.safety.Rest

/** Live view, status, and the start, stop and pin buttons. */
class RecordScreen(private val activity: Activity) : Screen, SurfaceHolder.Callback, DisplayManager.DisplayListener {
    override val view: View = activity.layoutInflater.inflate(R.layout.screen_record, null)
    private val surface = view.findViewById<SurfaceView>(R.id.preview).holder
    private val recordButton = view.findViewById<View>(R.id.button_record)
    private val pinButton = view.findViewById<View>(R.id.button_pin)
    private val timer = view.findViewById<TextView>(R.id.text_timer)
    private val status = view.findViewById<TextView>(R.id.text_status)
    private val notice = view.findViewById<TextView>(R.id.text_notice)
    private val main = Handler(Looper.getMainLooper())
    private val displays = activity.getSystemService(DisplayManager::class.java)
    private var service: RecorderService? = null
    private var hasSurface = false
    private val tick = object : Runnable {
        override fun run() {
            refresh()
            main.postDelayed(this, 1000)
        }
    }

    init {
        surface.addCallback(this)
        recordButton.setOnClickListener { toggleRecording() }
        pinButton.setOnClickListener { pin() }
    }

    // region Screen
    override fun show(service: RecorderService) {
        this.service = service
        service.onChange = { refresh() }
        displays.unregisterDisplayListener(this)
        displays.registerDisplayListener(this, main)
        main.removeCallbacks(tick)
        main.post(tick)
        attachPreview()
    }

    override fun hide() {
        main.removeCallbacks(tick)
        displays.unregisterDisplayListener(this)
        activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        service?.onChange = null
        service?.hidePreview()
        service = null
    }
    // endregion Screen

    // region actions
    private fun toggleRecording() {
        val current = service ?: return
        if (current.isOn) return current.stopRecording()
        if (isAllowed(Manifest.permission.CAMERA) && current.catalog.lenses.isNotEmpty()) {
            activity.startService(RecorderService.command(activity, RecorderService.ACTION_START))
        } else {
            Toast.makeText(activity, R.string.camera_missing, Toast.LENGTH_LONG).show()
        }
    }

    private fun pin() {
        val isPinned = service?.pinEvent() ?: false
        val message = if (isPinned) R.string.pin_done else R.string.pin_not_recording
        Toast.makeText(activity, message, Toast.LENGTH_SHORT).show()
    }

    private fun isAllowed(permission: String): Boolean {
        val state = activity.checkSelfPermission(permission)
        return state == PackageManager.PERMISSION_GRANTED
    }
    // endregion actions

    // region status
    private fun refresh() {
        val current = service ?: return
        val isRecording = current.isRecording
        recordButton.isActivated = current.isOn
        recordButton.contentDescription = activity.getString(if (current.isOn) R.string.action_stop else R.string.action_start)
        pinButton.isEnabled = isRecording
        pinButton.alpha = if (isRecording) 1f else 0.4f
        timer.visibility = if (isRecording) View.VISIBLE else View.GONE
        timer.text = DateUtils.formatElapsedTime((SystemClock.elapsedRealtime() - current.recordingSince) / 1000)
        status.text = listOf(videoLine(current), storageLine(current), positionLine(current), batteryLine(), modeLine(current)).joinToString("\n")
        showNotice(current)
        keepScreenOn(isRecording)
    }

    private fun showNotice(current: RecorderService) {
        val text = when {
            !isAllowed(Manifest.permission.CAMERA) -> R.string.notice_no_permission
            current.isOn && current.restReason == Rest.HOT -> R.string.waiting_hot
            current.isOn && current.restReason == Rest.LOW -> R.string.waiting_low
            current.isOn && !current.isRecording -> R.string.waiting_hours
            !current.isCameraWorking -> R.string.notice_camera_busy
            else -> 0
        }
        notice.visibility = if (text == 0) View.GONE else View.VISIBLE
        if (text != 0) notice.setText(text)
    }

    private fun modeLine(current: RecorderService): String {
        val mode = activity.getString(if (current.settings.isGuard) R.string.mode_guard else R.string.mode_drive)
        return if (current.link.isConnected) mode + ", " + activity.getString(R.string.status_pc) else mode
    }

    private fun keepScreenOn(isOn: Boolean) {
        val flag = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        if (isOn) activity.window.addFlags(flag) else activity.window.clearFlags(flag)
    }

    private fun videoLine(current: RecorderService): String {
        val lens = current.catalog.choose(current.settings.lensKey) ?: return activity.getString(R.string.no_lens)
        val size = current.catalog.chooseSize(lens, current.settings.size)
        return activity.getString(R.string.status_video, lens.viewAngle, size.height)
    }

    private fun storageLine(current: RecorderService): String {
        val volume = current.store.activeVolume(current.settings.volumePath) ?: return activity.getString(R.string.no_storage)
        val free = volume.directory.usableSpace
        val lens = current.catalog.choose(current.settings.lensKey) ?: return ""
        val size = current.catalog.chooseSize(lens, current.settings.size)
        val rate = LensMath.bitRate(size.width, size.height, CameraSession.FRAMES_PER_SECOND, current.settings.useHevc)
        val hours = (free * 8 / rate / 3600).toInt()
        return activity.getString(R.string.status_storage, Formatter.formatShortFileSize(activity, free), hours)
    }

    private fun positionLine(current: RecorderService): String {
        val text = when {
            !isAllowed(Manifest.permission.ACCESS_FINE_LOCATION) -> R.string.status_gps_off
            current.position() == null -> R.string.status_gps_searching
            else -> R.string.status_gps_fixed
        }
        return activity.getString(text)
    }

    private fun batteryLine(): String {
        val battery = activity.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) ?: 0
        val degrees = (battery?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10
        return activity.getString(R.string.status_battery, level, degrees)
    }
    // endregion status

    // region preview
    private fun attachPreview() {
        val current = service ?: return
        if (hasSurface && isAllowed(Manifest.permission.CAMERA)) current.showPreview(surface.surface, displayRotation())
    }

    @Suppress("DEPRECATION")
    private fun displayRotation(): Int {
        val quarterTurns = activity.windowManager.defaultDisplay.rotation
        return quarterTurns * 90
    }

    override fun surfaceCreated(holder: SurfaceHolder) = Unit

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        hasSurface = true
        attachPreview()
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        hasSurface = false
        service?.hidePreview()
    }

    override fun onDisplayChanged(displayId: Int) = attachPreview()

    override fun onDisplayAdded(displayId: Int) = Unit

    override fun onDisplayRemoved(displayId: Int) = Unit
    // endregion preview
}
