package com.penguin.dashcam.safety

import com.penguin.dashcam.data.ClipEvent
import com.penguin.dashcam.data.ClipStore
import java.io.File

/** Writes events next to the clips they belong to. A pinned event also protects what was filmed 30 seconds around it. */
class EventDesk(private val store: ClipStore) {
    private val recent = ArrayDeque<ClipEvent>()
    private var previous: File? = null
    private var currentStartMs = 0L
    private var closedMs = 0L

    @Volatile var current: File? = null
        private set

    // region clips
    /** Tells that a new clip was started; events from just before it are carried over. */
    @Synchronized
    fun onClipStarted(file: File, startMs: Long) {
        current = file
        currentStartMs = startMs
        recent.filter { it.timeMs >= startMs || it.isPinned && startMs - it.timeMs < AROUND_MS }.forEach { store.addEvent(file, it) }
    }

    /** Tells that a clip is complete. */
    @Synchronized
    fun onClipClosed(file: File) {
        previous = file
        closedMs = System.currentTimeMillis()
        if (current == file) current = null
    }

    /** Forgets the clips once recording has stopped. */
    @Synchronized
    fun reset() {
        current = null
        previous = null
        recent.clear()
    }
    // endregion clips

    // region events
    /** Marks the clips around an event. The next clip is marked when it starts. */
    @Synchronized
    fun mark(event: ClipEvent) {
        recent.addLast(event)
        while (recent.size > MOST_RECENT) recent.removeFirst()
        current?.let { store.addEvent(it, event) }
        val gapMs = event.timeMs - if (current == null) closedMs else currentStartMs
        if (event.isPinned && gapMs < AROUND_MS) previous?.let { store.addEvent(it, event) }
    }
    // endregion events

    private companion object {
        const val AROUND_MS = 30_000L
        const val MOST_RECENT = 20
    }
}
