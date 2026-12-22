package com.penguin.dashcam.link

import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.penguin.dashcam.BuildConfig
import com.penguin.dashcam.Notices
import com.penguin.dashcam.RecorderService
import com.penguin.dashcam.data.Clip
import com.penguin.dashcam.data.ClipEvent
import com.penguin.dashcam.engine.PixelTap
import com.penguin.dashcam.safety.Schedule
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.concurrent.atomic.AtomicBoolean

/** Carries out what the paired PC asks for: status, clips, live view, lamp, recording and security settings. */
class PcDesk(private val service: RecorderService) : PcListener {
    private val tag = "PcDesk"
    private val main = Handler(Looper.getMainLooper())
    private val updater = Updater(service)
    private val live by lazy { LiveView(service.link) }
    @Volatile private var backupUntilMs = 0L

    /** True while the PC is busy copying clips, or was a moment ago. */
    val isBackupRunning get() = System.currentTimeMillis() < backupUntilMs

    // region PcListener
    override fun introduce(): Message {
        val head = JSONObject().put("type", "hello").put("phone", service.phoneId).put("name", Build.MODEL).put("build", BuildConfig.VERSION_CODE)
        return Message(head)
    }

    override fun onLink(isConnected: Boolean) {
        main.post {
            if (!isConnected) letGo()
            service.onChange?.invoke()
        }
    }

    override fun onMessage(message: Message): Message? {
        val head = message.head
        when (head.optString("type")) {
            "welcome" -> onWelcome(head)
            "status" -> return Message(status())
            "clips" -> return Message(clips())
            "read" -> return read(head)
            "evidence" -> return evidence()
            "settings" -> main.post { applySettings(head) }
            "live" -> main.post { setLive(head.optBoolean("on")) }
            "torch" -> main.post { service.setTorch(head.optBoolean("on")) }
            "record" -> main.post { service.setOnFromPc(head.optBoolean("on")) }
            "pin" -> main.post { service.pinEvent() }
        }
        return null
    }
    // endregion PcListener

    // region reports
    /** Tells the PC about an event, with a picture when the camera is running. */
    fun report(event: ClipEvent) {
        if (!service.link.isConnected) return
        val head = JSONObject().put("type", "event").put("time", event.timeMs).put("reason", event.reason).put("pinned", event.isPinned)
        if (!service.isRecording) {
            service.link.send(Message(head))
            return
        }
        val isSent = AtomicBoolean(false)
        service.setTap("snap", PixelTap(SNAP_SIDE, 0, true) { pixels ->
            service.setTap("snap", null)
            if (isSent.compareAndSet(false, true)) live.sendSurely(head, pixels)
        })
    }

    private fun status(): JSONObject {
        val volume = service.store.activeVolume(service.settings.volumePath)
        val lens = service.catalog.choose(service.settings.lensKey)
        val battery = service.battery
        val position = service.position()
        return JSONObject().put("on", service.isOn).put("recording", service.isRecording).put("ready", service.isForeground)
            .put("rest", service.restReason?.name ?: "").put("guard", service.settings.isGuard)
            .put("from", service.settings.guardHours.fromMinute).put("to", service.settings.guardHours.toMinute)
            .put("motion", service.settings.motionLevel).put("crash", service.settings.crashLevel).put("zones", service.settings.zones)
            .put("torch", service.isTorchOn).put("lens", lens?.viewAngle ?: 0).put("camera", service.isCameraWorking)
            .put("free", volume?.directory?.usableSpace ?: 0L).put("metered", service.link.isMetered)
            .put("level", battery.level).put("charging", battery.isCharging).put("degrees", battery.degrees)
            .put("build", BuildConfig.VERSION_CODE).put("lat", position?.first).put("lon", position?.second)
    }
    // endregion reports

    // region clips
    private fun clips(): JSONObject {
        val all = service.store.list(service.recordingFile)
        return JSONObject().put("clips", JSONArray(all.map { describe(it) }))
    }

    private fun describe(clip: Clip): JSONObject {
        val events = clip.events.map { JSONObject().put("time", it.timeMs).put("reason", it.reason).put("pinned", it.isPinned) }
        return JSONObject().put("name", clip.file.name).put("start", clip.startMs).put("end", clip.endMs)
            .put("bytes", clip.bytes).put("saved", clip.isSaved).put("events", JSONArray(events))
    }

    /** Reads one piece of a clip. The name must be one from the clip list, so no other file can be asked for. */
    private fun read(head: JSONObject): Message {
        backupUntilMs = System.currentTimeMillis() + BACKUP_PAUSE_MS
        val file = service.store.find(head.optString("name")) ?: return Message(JSONObject().put("error", "missing"))
        val offset = head.optLong("offset").coerceIn(0, file.length())
        val length = minOf(head.optLong("length").coerceIn(0L, MOST_PIECE), file.length() - offset)
        val body = ByteArray(length.toInt())
        return try {
            RandomAccessFile(file, "r").use {
                it.seek(offset)
                it.readFully(body)
            }
            Message(JSONObject().put("bytes", file.length()), body)
        } catch (e: IOException) {
            Log.e(tag, "read: " + e.message)
            Message(JSONObject().put("error", "unreadable"))
        }
    }

    private fun evidence(): Message {
        val logs = service.store.volumes().map { service.evidence(File(it.directory, "Clips")).read() }
        return Message(JSONObject().put("logs", JSONArray(logs)))
    }
    // endregion clips

    // region orders
    private fun onWelcome(head: JSONObject) {
        val told = head.optJSONArray("hosts") ?: JSONArray()
        val hosts = Pairing.usable((0 until told.length()).map { told.optString(it) })
        val pairing = Pairing.load(service)
        if (pairing != null && hosts.isNotEmpty()) Pairing.save(service, Pairing(pairing.port, hosts, pairing.secret))
        val isNews = updater.onOffer(head.optJSONObject("update") ?: JSONObject())
        if (isNews) updater.offer()?.let { Notices(service).showUpdate(it.build) }
    }

    private fun applySettings(head: JSONObject) {
        val settings = service.settings
        if (head.has("guard")) settings.isGuard = head.optBoolean("guard")
        if (head.has("from") && head.has("to")) settings.guardHours = Schedule(minute(head, "from"), minute(head, "to"))
        if (head.has("motion")) settings.motionLevel = head.optInt("motion", 2).coerceIn(1, 3)
        if (head.has("crash")) settings.crashLevel = head.optInt("crash", 2).coerceIn(0, 3)
        if (head.optString("zones").matches(Regex("[01]{144}"))) settings.zones = head.optString("zones")
        service.applySettings()
    }

    private fun minute(head: JSONObject, name: String): Int {
        val value = head.optInt(name)
        return value.coerceIn(0, 1439)
    }

    /** The camera may only start while the service is in front, since Android forbids it otherwise. */
    private fun setLive(isOn: Boolean) {
        val canRun = isOn && (service.isForeground || service.isRecording)
        service.setTap("live", if (canRun) live.tap() else null)
    }

    /** Ends what only makes sense while the PC is there. */
    private fun letGo() {
        service.setTap("live", null)
        service.setTorch(false)
    }
    // endregion orders

    private companion object {
        const val SNAP_SIDE = 1280
        const val MOST_PIECE = 1024L * 1024
        const val BACKUP_PAUSE_MS = 20_000L
    }
}
