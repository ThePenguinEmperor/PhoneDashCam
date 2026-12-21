package com.penguin.dashcam.ui

import android.media.MediaPlayer
import android.util.Log
import android.view.SurfaceHolder
import com.penguin.dashcam.data.Clip
import java.io.IOException

/** Plays a list of clips one after another, addressed by the time they were recorded. */
class ClipPlayer(private val holder: SurfaceHolder, private val onChange: () -> Unit) {
    private val tag = "ClipPlayer"
    private var clips: List<Clip> = emptyList()
    private var player: MediaPlayer? = null
    private var isPrepared = false
    private var pendingSeekMs = 0L
    private var wantsPlay = false

    var clip: Clip? = null
        private set

    var videoWidth = 0
        private set

    var videoHeight = 0
        private set

    val isPlaying get() = wantsPlay

    /** The recorded time of the picture on screen, or 0 when nothing is open. */
    val timeMs: Long
        get() {
            val offset = if (isPrepared) player?.currentPosition?.toLong() ?: 0L else pendingSeekMs
            return clip?.let { it.startMs + offset } ?: 0L
        }

    // region control
    /** Sets the clips to play, sorted by time. Closes whatever was open. */
    fun load(next: List<Clip>) {
        close()
        clips = next
    }

    /** Jumps to a recorded time. Inside a gap it goes to the next clip, and after the end to the last one. */
    fun seek(timeMs: Long) {
        val target = clips.firstOrNull { it.endMs > timeMs } ?: clips.lastOrNull() ?: return
        val offset = (timeMs - target.startMs).coerceIn(0L, maxOf(0L, target.endMs - target.startMs - END_MARGIN_MS))
        if (target == clip && isPrepared) {
            player?.seekTo(offset, MediaPlayer.SEEK_CLOSEST)
        } else {
            open(target, offset)
        }
    }

    /** Starts or pauses playback. */
    fun setPlaying(isOn: Boolean) {
        wantsPlay = isOn && clip != null
        if (isPrepared) {
            if (wantsPlay) player?.start() else player?.pause()
        }
        onChange()
    }

    /** Stops and frees the player. */
    fun close() {
        player?.release()
        player = null
        clip = null
        isPrepared = false
        wantsPlay = false
    }

    /** Opens the current clip again after the surface was recreated. */
    fun reattach() {
        val current = clip ?: return
        open(current, timeMs - current.startMs)
    }
    // endregion control

    // region playback
    private fun open(target: Clip, offsetMs: Long) {
        player?.release()
        player = null
        isPrepared = false
        clip = target
        pendingSeekMs = offsetMs
        if (!holder.surface.isValid) return
        val created = MediaPlayer()
        player = created
        try {
            created.setDataSource(target.file.path)
            created.setDisplay(holder)
            created.setOnPreparedListener { onPrepared(it) }
            created.setOnCompletionListener { playNext() }
            created.setOnErrorListener { _, what, extra -> onError(what, extra) }
            created.prepareAsync()
        } catch (e: IOException) {
            Log.e(tag, "open " + target.file.name + ": " + e.message)
        }
    }

    private fun onPrepared(ready: MediaPlayer) {
        isPrepared = true
        videoWidth = ready.videoWidth
        videoHeight = ready.videoHeight
        ready.seekTo(pendingSeekMs, MediaPlayer.SEEK_CLOSEST)
        if (wantsPlay) ready.start()
        onChange()
    }

    private fun playNext() {
        val next = clips.getOrNull(clips.indexOf(clip) + 1)
        if (next == null) setPlaying(false) else open(next, 0L)
    }

    private fun onError(what: Int, extra: Int): Boolean {
        Log.e(tag, "onError: " + what + "/" + extra)
        isPrepared = false
        if (wantsPlay) playNext()
        return true
    }
    // endregion playback

    private companion object {
        const val END_MARGIN_MS = 200L
    }
}
