package com.penguin.dashcam.ui

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import com.penguin.dashcam.R
import com.penguin.dashcam.RecorderService
import com.penguin.dashcam.data.Clip
import com.penguin.dashcam.data.ClipCutter
import com.penguin.dashcam.data.ClipEvent
import com.penguin.dashcam.data.ClipNames
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/** Plays all clips as one long recording, and saves a chosen part as one file. */
class HistoryScreen(private val activity: Activity) : Screen, SurfaceHolder.Callback {
    override val view: View = activity.layoutInflater.inflate(R.layout.screen_history, null)
    private val surfaceView = view.findViewById<SurfaceView>(R.id.player)
    private val frame = view.findViewById<View>(R.id.player_frame)
    private val timeline = view.findViewById<TimelineView>(R.id.timeline)
    private val timeText = view.findViewById<TextView>(R.id.text_time)
    private val emptyText = view.findViewById<View>(R.id.text_empty)
    private val playButton = view.findViewById<ImageButton>(R.id.button_play)
    private val cutButton = view.findViewById<TextView>(R.id.button_cut)
    private val player = ClipPlayer(surfaceView.holder) { refresh() }
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val clock = SimpleDateFormat("yyyy-MM-dd  HH:mm:ss", Locale.US)
    private val dayFormat = SimpleDateFormat("yyyyMMdd", Locale.US)
    private var service: RecorderService? = null
    private var clips: List<Clip> = emptyList()
    private var request: Pair<Clip, Long>? = null
    private val tick = object : Runnable {
        override fun run() {
            if (player.isPlaying) refresh()
            main.postDelayed(this, 250)
        }
    }

    init {
        surfaceView.holder.addCallback(this)
        timeline.onSeek = { seek(it) }
        playButton.setOnClickListener { player.setPlaying(!player.isPlaying) }
        cutButton.setOnClickListener { advanceCut() }
        view.findViewById<View>(R.id.button_back).setOnClickListener { seek(player.timeMs - STEP_MS) }
        view.findViewById<View>(R.id.button_forward).setOnClickListener { seek(player.timeMs + STEP_MS) }
        view.findViewById<View>(R.id.button_pin).setOnClickListener { pin() }
        view.findViewById<View>(R.id.button_day_before).setOnClickListener { changeDay(-1) }
        view.findViewById<View>(R.id.button_day_after).setOnClickListener { changeDay(1) }
        frame.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> view.post { fitVideo() } }
    }

    // region Screen
    override fun show(service: RecorderService) {
        this.service = service
        loadClips()
        main.removeCallbacks(tick)
        main.post(tick)
    }

    override fun hide() {
        main.removeCallbacks(tick)
        player.close()
        service = null
    }

    /** Opens a clip at a time, the next time this screen shows. A saved part is played on its own. */
    fun openAt(clip: Clip, timeMs: Long) {
        request = Pair(clip, timeMs)
    }
    // endregion Screen

    // region clips
    private fun loadClips() {
        val current = service ?: return
        worker.execute {
            val all = current.store.list(current.recordingFile)
            main.post { if (service != null) showClips(all) }
        }
    }

    private fun showClips(all: List<Clip>) {
        val wanted = request
        request = null
        clips = if (wanted?.first?.isSaved == true) listOf(wanted.first) else all.filter { !it.isSaved }
        player.load(clips)
        timeline.setClips(clips)
        emptyText.visibility = if (clips.isEmpty()) View.VISIBLE else View.GONE
        clearCut()
        val startMs = wanted?.second ?: clips.lastOrNull()?.startMs ?: return
        seek(startMs)
    }

    private fun seek(timeMs: Long) {
        player.seek(timeMs)
        refresh()
    }

    private fun changeDay(direction: Int) {
        val today = dayFormat.format(Date(player.timeMs))
        val starts = clips.groupBy { dayFormat.format(Date(it.startMs)) }.mapValues { it.value.first().startMs }
        val days = starts.keys.filter { if (direction < 0) it < today else it > today }
        val day = (if (direction < 0) days.maxOrNull() else days.minOrNull()) ?: return
        seek(starts.getValue(day))
    }

    private fun pin() {
        val current = service ?: return
        val clip = player.clip ?: return
        val timeMs = player.timeMs
        current.store.addEvent(clip.file, ClipEvent(timeMs, activity.getString(R.string.event_manual)))
        Toast.makeText(activity, R.string.pin_done, Toast.LENGTH_SHORT).show()
        request = Pair(clip, timeMs)
        loadClips()
    }
    // endregion clips

    // region cutting
    private fun advanceCut() {
        if (clips.isEmpty()) return
        if (timeline.cutFromMs == 0L) {
            timeline.cutFromMs = player.timeMs
            cutButton.setText(R.string.cut_end)
        } else {
            save(minOf(timeline.cutFromMs, player.timeMs), maxOf(timeline.cutFromMs, player.timeMs))
        }
    }

    private fun save(fromMs: Long, toMs: Long) {
        val current = service ?: return
        val volume = current.store.activeVolume(current.settings.volumePath) ?: return
        val parts = clips
        clearCut()
        if (toMs - fromMs < MINIMUM_CUT_MS) return say(R.string.cut_too_short)
        say(R.string.cut_saving)
        val target = current.store.newFile(volume, ClipNames.SAVED_PREFIX, fromMs)
        worker.execute {
            val isSaved = ClipCutter().cut(parts, fromMs, toMs, target)
            main.post { say(if (isSaved) R.string.cut_done else R.string.cut_failed) }
        }
    }

    private fun clearCut() {
        timeline.cutFromMs = 0
        cutButton.setText(R.string.cut_start)
    }

    private fun say(message: Int) {
        val toast = Toast.makeText(activity, message, Toast.LENGTH_LONG)
        toast.show()
    }
    // endregion cutting

    // region display
    private fun refresh() {
        playButton.setImageResource(if (player.isPlaying) R.drawable.ic_pause else R.drawable.ic_play)
        if (player.clip == null) return
        timeline.follow(player.timeMs)
        timeText.text = clock.format(Date(player.timeMs))
        fitVideo()
    }

    private fun fitVideo() {
        if (player.videoWidth == 0 || frame.width == 0) return
        val scale = minOf(frame.width.toFloat() / player.videoWidth, frame.height.toFloat() / player.videoHeight)
        val size = surfaceView.layoutParams
        val width = (player.videoWidth * scale).toInt()
        val height = (player.videoHeight * scale).toInt()
        if (size.width == width && size.height == height) return
        size.width = width
        size.height = height
        surfaceView.layoutParams = size
    }

    override fun surfaceCreated(holder: SurfaceHolder) = player.reattach()

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit

    override fun surfaceDestroyed(holder: SurfaceHolder) = player.setPlaying(false)
    // endregion display

    private companion object {
        const val STEP_MS = 10_000L
        const val MINIMUM_CUT_MS = 1000L
    }
}
