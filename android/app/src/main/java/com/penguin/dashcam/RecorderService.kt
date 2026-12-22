package com.penguin.dashcam

import android.Manifest
import android.annotation.SuppressLint
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraManager
import android.os.BatteryManager
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.view.OrientationEventListener
import android.view.Surface
import com.penguin.dashcam.data.ClipEvent
import com.penguin.dashcam.data.ClipNames
import com.penguin.dashcam.data.ClipStore
import com.penguin.dashcam.data.EvidenceLog
import com.penguin.dashcam.data.Retention
import com.penguin.dashcam.data.Settings
import com.penguin.dashcam.engine.LensCatalog
import com.penguin.dashcam.engine.LensMath
import com.penguin.dashcam.engine.PixelTap
import com.penguin.dashcam.engine.RecorderConfig
import com.penguin.dashcam.engine.RecorderEngine
import com.penguin.dashcam.engine.RecorderHost
import com.penguin.dashcam.link.BackupJob
import com.penguin.dashcam.link.Pairing
import com.penguin.dashcam.link.PcDesk
import com.penguin.dashcam.link.PcLink
import com.penguin.dashcam.safety.Battery
import com.penguin.dashcam.safety.EventDesk
import com.penguin.dashcam.safety.Impact
import com.penguin.dashcam.safety.ImpactFeed
import com.penguin.dashcam.safety.MotionDetector
import com.penguin.dashcam.safety.PhoneCare
import com.penguin.dashcam.safety.Rest
import com.penguin.dashcam.safety.Sight
import java.io.File
import java.util.Calendar
import java.util.UUID
import java.util.concurrent.Executors

/**
 * Owns the recording engine, so recording goes on behind other apps and with the screen off.
 *
 * The user switches it on and off. While on, it rests by itself when the phone is too hot or empty, or outside armed hours.
 */
class RecorderService : Service(), RecorderHost {

    /** Gives the screens direct access to the service in the same process. */
    inner class Link : Binder() {
        val service get() = this@RecorderService
    }

    private val tag = "RecorderService"
    private val main = Handler(Looper.getMainLooper())
    private val binder = Link()
    private val sealer = Executors.newSingleThreadExecutor()
    private lateinit var engine: RecorderEngine
    private lateinit var wakeLock: PowerManager.WakeLock
    private lateinit var tilt: OrientationEventListener
    private val positions by lazy { PositionFeed(this) { impacts.addSpeed(it) } }
    private val impacts by lazy { ImpactFeed(this) { kind, timeMs -> main.post { onImpact(kind, timeMs) } } }
    private val notices by lazy { Notices(this) }
    private val desk by lazy { EventDesk(store) }
    private val pcDesk by lazy { PcDesk(this) }
    private val applyTilt = Runnable { engine.setVideoRotation(pendingRotation) }
    private val minuteCheck = Runnable { checkState() }
    private var pendingRotation = DEFAULT_ROTATION
    private var isPreviewing = false
    private var lastMotionMs = 0L
    private var shownNotice = ""
    val settings by lazy { Settings(this) }
    val store by lazy { ClipStore(this) }
    val catalog by lazy { LensCatalog(this) }
    val link by lazy { PcLink(this, pcDesk) }

    /** Called on the main thread when anything shown on the Record screen changes. */
    var onChange: (() -> Unit)? = null

    /** True from the user's start until the user's stop, also while recording rests. */
    @Volatile var isOn = false
        private set

    /** When recording started, on the elapsed-time clock; 0 while nothing is recorded. */
    @Volatile var recordingSince = 0L
        private set

    @Volatile var isCameraWorking = true
        private set

    /** True while the service has its own notification, which lets it use the camera in the background. */
    @Volatile var isForeground = false
        private set

    @Volatile var isTorchOn = false
        private set

    @Volatile var battery = Battery(100, true, 0)
        private set

    /** Why recording rests to protect the phone, or null. */
    @Volatile var restReason: Rest? = null
        private set

    val isRecording get() = recordingSince != 0L
    val recordingFile get() = desk.current
    val isBackupRunning get() = pcDesk.isBackupRunning

    /** A random name for this phone, so the PC can tell several phones apart. */
    val phoneId: String by lazy {
        val prefs = getSharedPreferences("link", Context.MODE_PRIVATE)
        prefs.getString("phone_id", null) ?: UUID.randomUUID().toString().also { prefs.edit().putString("phone_id", it).apply() }
    }

    private val powerEvents = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = onPower(intent)
    }

    // region Service
    override fun onCreate() {
        super.onCreate()
        engine = RecorderEngine(this, this)
        wakeLock = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "dashcam:recording")
        wakeLock.setReferenceCounted(false)
        tilt = object : OrientationEventListener(this) {
            override fun onOrientationChanged(orientation: Int) = onTilt(orientation)
        }
        val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED).apply { addAction(Intent.ACTION_POWER_DISCONNECTED) }
        registerReceiver(powerEvents, filter)
        applySettings()
        sealer.execute { sealMissed() }
        link.start()
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> start()
            ACTION_STOP -> stopFromNotice()
            ACTION_PIN -> pinEvent()
            ACTION_STANDBY -> updateForeground()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        link.stop()
        main.removeCallbacksAndMessages(null)
        unregisterReceiver(powerEvents)
        engine.release()
        impacts.stop()
        tilt.disable()
        positions.stop()
        wakeLock.release()
        sealer.shutdown()
        super.onDestroy()
    }
    // endregion Service

    // region switching
    /** Passes the user's settings on to everything that depends on them. */
    fun applySettings() {
        val lens = catalog.choose(settings.lensKey) ?: return
        val size = catalog.chooseSize(lens, settings.size)
        val recordSound = settings.recordSound && isAllowed(Manifest.permission.RECORD_AUDIO)
        engine.configure(
            RecorderConfig(lens, size, settings.useHevc, settings.clipMinutes, recordSound, settings.showOverlay, settings.isGuard)
        )
        if (isRecording) startWatching()
        checkState()
    }

    private fun start() {
        if (!isAllowed(Manifest.permission.CAMERA) || catalog.lenses.isEmpty()) return stopSelf()
        isOn = true
        updateForeground()
        wakeLock.acquire()
        applySettings()
        onChange?.invoke()
    }

    /** Stops recording and keeps the finished clips. */
    fun stopRecording() {
        isOn = false
        checkState()
    }

    /** Starts or stops for the paired PC. Starting works only while the service is in front, as Android demands. */
    fun setOnFromPc(isWanted: Boolean) {
        if (!isWanted) stopRecording() else if (isForeground) start()
    }

    /** The stop button also ends standby when nothing is being recorded. */
    private fun stopFromNotice() {
        if (!isOn) settings.isStandby = false
        stopRecording()
        updateForeground()
    }

    /** Starts or stops the engine, so that it matches the switch, the armed hours and the state of the phone. */
    private fun checkState() {
        main.removeCallbacks(minuteCheck)
        if (isOn) main.postDelayed(minuteCheck, CHECK_MS)
        val rest = PhoneCare.rest(battery, restReason)
        if (isOn && rest != null && restReason == null) onRest(rest)
        restReason = rest
        val isWanted = isOn && rest == null && (!settings.isGuard || isArmedNow())
        if (isWanted == isRecording) return updateForeground()
        if (isWanted) {
            recordingSince = SystemClock.elapsedRealtime()
            engine.startRecording()
            startWatching()
        } else {
            stopWatching()
            engine.stopRecording { main.post { onStopped() } }
        }
        updateSensors()
        updateForeground()
        onChange?.invoke()
    }

    private fun onStopped() {
        recordingSince = 0
        desk.reset()
        if (!isOn) wakeLock.release()
        updateSensors()
        if (isOn) checkState() else updateForeground()
        onChange?.invoke()
    }

    private fun isArmedNow(): Boolean {
        val now = Calendar.getInstance()
        return settings.guardHours.isArmed(now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE))
    }

    private fun updateForeground() {
        val isStandby = settings.isStandby && Pairing.load(this) != null
        val isNeeded = isOn || isStandby
        if (isNeeded) goForeground() else if (isForeground && !isRecording) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            isForeground = false
            shownNotice = ""
            stopSelf()
        }
    }

    private fun goForeground() {
        val wanted = listOf(isRecording, settings.isGuard, restReason, isOn).joinToString()
        if (wanted == shownNotice || !isAllowed(Manifest.permission.CAMERA)) return
        shownNotice = wanted
        val notification = when {
            isRecording -> notices.recording(settings.isGuard)
            restReason == Rest.HOT -> notices.waiting(R.string.waiting_hot)
            restReason == Rest.LOW -> notices.waiting(R.string.waiting_low)
            isOn -> notices.waiting(R.string.waiting_hours)
            else -> notices.waiting(R.string.waiting_pc)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            startForeground(Notices.ONGOING_ID, notification, foregroundTypes())
        } else {
            startForeground(Notices.ONGOING_ID, notification)
        }
        isForeground = true
    }

    @SuppressLint("InlinedApi")
    private fun foregroundTypes(): Int {
        var types = ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
        if (isAllowed(Manifest.permission.RECORD_AUDIO)) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        if (isAllowed(Manifest.permission.ACCESS_FINE_LOCATION)) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
        return types
    }

    private fun isAllowed(permission: String): Boolean {
        val state = checkSelfPermission(permission)
        return state == PackageManager.PERMISSION_GRANTED
    }
    // endregion switching

    // region events
    /** Marks this moment, which protects the clips around it. Returns false when nothing is being recorded. */
    fun pinEvent(): Boolean {
        if (!isRecording) return false
        report(getString(R.string.event_manual), true, false)
        return true
    }

    private fun report(reason: String, isPinned: Boolean, isLoud: Boolean, timeMs: Long = System.currentTimeMillis()) {
        val event = ClipEvent(timeMs, reason, isPinned)
        desk.mark(event)
        engine.trigger()
        if (isLoud) notices.showEvent(event)
        pcDesk.report(event)
        onChange?.invoke()
    }

    private fun startWatching() {
        val level = if (settings.isGuard) maxOf(2, settings.crashLevel) else settings.crashLevel
        if (level == 0) impacts.stop() else impacts.start(CRASH_SCALES[level - 1])
        val zones = settings.zones.map { it == '1' }
        val detector = MotionDetector(zones, MOTION_CELLS[settings.motionLevel - 1])
        val tap = PixelTap(MOTION_SIDE, MOTION_EVERY_MS, false) { pixels -> onSight(detector.look(pixels)) }
        engine.setTap("motion", if (settings.isGuard) tap else null)
    }

    private fun stopWatching() {
        impacts.stop()
        engine.setTap("motion", null)
    }

    /** Standing bumps count only while the app is not on screen, since touching the phone shakes it too. */
    private fun onImpact(kind: Impact, timeMs: Long) {
        if (!isRecording) return
        val reason = when (kind) {
            Impact.CRASH -> R.string.event_crash
            Impact.HARD_HIT -> R.string.event_hit
            Impact.BUMP -> if (isPreviewing) return else R.string.event_bump
            Impact.MOVED -> if (isPreviewing || !settings.isGuard) return else R.string.event_moved
        }
        report(getString(reason), true, true, timeMs)
    }

    private fun onSight(sight: Sight) {
        if (sight == Sight.NOTHING) return
        main.post {
            val nowMs = System.currentTimeMillis()
            if (!isRecording) return@post
            if (sight == Sight.COVERED) report(getString(R.string.event_covered), true, true)
            if (sight == Sight.MOTION && nowMs - lastMotionMs > MOTION_PAUSE_MS) report(getString(R.string.event_motion), false, false)
            if (sight == Sight.MOTION) lastMotionMs = nowMs
            engine.trigger()
        }
    }

    private fun onPower(intent: Intent) {
        if (intent.action == Intent.ACTION_POWER_DISCONNECTED) {
            if (isRecording && settings.isGuard) report(getString(R.string.event_power), true, true)
            return
        }
        val isPlugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        val degrees = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10
        battery = Battery(intent.getIntExtra(BatteryManager.EXTRA_LEVEL, 100), isPlugged, degrees)
        if (isOn) checkState()
    }

    private fun onRest(rest: Rest) {
        val text = if (rest == Rest.HOT) R.string.waiting_hot else R.string.waiting_low
        notices.showStopped(text)
        pcDesk.report(ClipEvent(System.currentTimeMillis(), getString(text), false))
    }
    // endregion events

    // region preview
    /** Shows the live view; [rotation] is the display rotation in degrees. */
    fun showPreview(surface: Surface, rotation: Int) {
        isPreviewing = true
        updateSensors()
        applySettings()
        engine.showPreview(surface, rotation)
    }

    /** Stops the live view and waits until the surface is free. */
    fun hidePreview() {
        isPreviewing = false
        engine.hidePreview()
        updateSensors()
    }

    /** Starts or, with null, stops handing out small copies of the picture. */
    fun setTap(name: String, tap: PixelTap?) = engine.setTap(name, tap)

    /** Switches the phone's lamp, through the open lens when that lens has one. */
    fun setTorch(isWanted: Boolean) {
        if (isWanted == isTorchOn) return
        isTorchOn = isWanted
        val lens = catalog.choose(settings.lensKey)
        engine.setTorch(isWanted && lens?.hasLamp == true)
        val lampId = catalog.lampCameraId() ?: return
        try {
            getSystemService(CameraManager::class.java).setTorchMode(lampId, isWanted)
        } catch (e: CameraAccessException) {
            Log.i(tag, "setTorch: " + e.message)
        } catch (e: IllegalArgumentException) {
            Log.i(tag, "setTorch: " + e.message)
        }
    }

    /** Returns the GPS position, or null when there is no fix. */
    override fun position() = positions.current()

    private fun updateSensors() {
        if (isRecording || isPreviewing) {
            positions.start()
            tilt.enable()
        } else {
            positions.stop()
            tilt.disable()
        }
    }

    private fun onTilt(orientation: Int) {
        val rotation = Math.floorMod(360 - LensMath.snapRotation(orientation, 360 - pendingRotation), 360)
        if (rotation == pendingRotation) return
        pendingRotation = rotation
        main.removeCallbacks(applyTilt)
        main.postDelayed(applyTilt, TILT_SETTLE_MS)
    }
    // endregion preview

    // region pairing
    /** Pairs with a PC, or forgets it when null. */
    fun pair(pairing: Pairing?) {
        link.stop()
        Pairing.save(this, pairing)
        BackupJob.schedule(this)
        link.start()
        updateForeground()
        onChange?.invoke()
    }
    // endregion pairing

    // region evidence
    /** Returns the evidence log of one clip folder. */
    fun evidence(folder: File): EvidenceLog {
        val file = File(folder, "evidence.log")
        return EvidenceLog(file)
    }

    private fun seal(clip: File) {
        val folder = clip.parentFile ?: return
        evidence(folder).add(clip)
    }

    /** Seals clips that were cut off when the app or the phone went down. */
    private fun sealMissed() {
        val finished = store.list(recordingFile).filter { !it.isSaved }
        finished.forEach { seal(it.file) }
    }
    // endregion evidence

    // region RecorderHost
    override fun nextClipFile(startMs: Long): File? {
        val volume = store.activeVolume(settings.volumePath) ?: return null
        deleteOldClips(volume.directory)
        if (volume.directory.usableSpace < MINIMUM_BYTES) return null
        val file = store.newFile(volume, ClipNames.CLIP_PREFIX, startMs)
        desk.onClipStarted(file, startMs)
        return file
    }

    override fun onClipClosed(file: File) {
        desk.onClipClosed(file)
        sealer.execute { seal(file) }
    }

    override fun onCameraState(isWorking: Boolean) {
        if (isWorking == isCameraWorking) return
        isCameraWorking = isWorking
        main.post { onChange?.invoke() }
    }

    override fun onRecordingFailed(reason: String) {
        main.post {
            Log.e(tag, "onRecordingFailed: " + reason)
            isOn = false
            stopWatching()
            onStopped()
            notices.showStopped(R.string.failed_text)
        }
    }

    private fun deleteOldClips(directory: File) {
        val clips = store.list(recordingFile)
        val expired = Retention.expired(clips, System.currentTimeMillis(), settings.keepDays)
        expired.forEach { store.delete(it) }
        val here = (clips - expired.toSet()).filter { it.file.path.startsWith(directory.path) }
        Retention.toFreeSpace(here, directory.usableSpace, RESERVE_BYTES).forEach { store.delete(it) }
    }
    // endregion RecorderHost

    companion object {
        const val ACTION_START = "com.penguin.dashcam.START"
        const val ACTION_STANDBY = "com.penguin.dashcam.STANDBY"
        const val ACTION_STOP = "com.penguin.dashcam.STOP"
        const val ACTION_PIN = "com.penguin.dashcam.PIN"
        private const val DEFAULT_ROTATION = 90
        private const val TILT_SETTLE_MS = 2000L
        private const val CHECK_MS = 30_000L
        private const val MOTION_SIDE = 160
        private const val MOTION_EVERY_MS = 250L
        private const val MOTION_PAUSE_MS = 30_000L
        private const val MINIMUM_BYTES = 300_000_000L
        private const val RESERVE_BYTES = 1_500_000_000L
        private val CRASH_SCALES = listOf(1.5f, 1f, 0.7f)
        private val MOTION_CELLS = listOf(24, 8, 3)

        /** Builds an intent that sends one of the actions to the service. */
        fun command(context: Context, name: String): Intent {
            return Intent(context, RecorderService::class.java).setAction(name)
        }
    }
}
