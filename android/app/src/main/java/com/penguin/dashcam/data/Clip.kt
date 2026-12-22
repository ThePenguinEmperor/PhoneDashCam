package com.penguin.dashcam.data

import java.io.File

/** A marked moment inside a clip. A pinned one protects the clip from being deleted by the loop. */
data class ClipEvent(val timeMs: Long, val reason: String, val isPinned: Boolean = true)

/** One recorded file and the wall-clock span it covers. */
data class Clip(
    val file: File,
    val startMs: Long,
    val endMs: Long,
    val bytes: Long,
    val events: List<ClipEvent>,
    val isSaved: Boolean
) {
    val isProtected get() = isSaved || events.any { it.isPinned }
}
