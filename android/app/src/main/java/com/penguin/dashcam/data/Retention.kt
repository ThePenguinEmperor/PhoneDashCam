package com.penguin.dashcam.data

/** Decides which old clips the loop may delete. Protected clips are never chosen. */
object Retention {
    private const val DAY_MS = 24L * 60 * 60 * 1000

    // region choice
    /** Returns the unprotected clips that started before the kept period. */
    fun expired(clips: List<Clip>, nowMs: Long, keepDays: Int): List<Clip> {
        val oldestKeptMs = nowMs - keepDays * DAY_MS
        return clips.filter { !it.isProtected && it.endMs < oldestKeptMs }
    }

    /** Returns the oldest unprotected clips whose removal brings free space up to [reserveBytes]. */
    fun toFreeSpace(clips: List<Clip>, freeBytes: Long, reserveBytes: Long): List<Clip> {
        val chosen = mutableListOf<Clip>()
        var free = freeBytes
        for (clip in clips.filter { !it.isProtected }.sortedBy { it.startMs }) {
            if (free >= reserveBytes) break
            chosen += clip
            free += clip.bytes
        }
        return chosen
    }
    // endregion choice
}
