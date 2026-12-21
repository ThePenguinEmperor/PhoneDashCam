package com.penguin.dashcam.data

import java.text.ParsePosition
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Builds and reads clip file names, which carry the local start time of the clip. */
object ClipNames {
    const val CLIP_PREFIX = "DashCam_"
    const val SAVED_PREFIX = "Saved_"
    private const val PATTERN = "yyyyMMdd_HHmmss"
    private const val EXTENSION = ".mp4"

    // region names
    /** Returns a file name such as DashCam_20261217_073000.mp4. */
    fun build(prefix: String, startMs: Long): String {
        val stamp = SimpleDateFormat(PATTERN, Locale.US).format(Date(startMs))
        return prefix + stamp + EXTENSION
    }

    /** Returns the start time held in a clip file name, or null for any other file. */
    fun parseStart(name: String): Long? {
        val prefix = listOf(CLIP_PREFIX, SAVED_PREFIX).firstOrNull { name.startsWith(it) }
        if (prefix == null || !name.endsWith(EXTENSION)) return null
        val stamp = name.removePrefix(prefix).removeSuffix(EXTENSION)
        if (stamp.length != PATTERN.length) return null
        val format = SimpleDateFormat(PATTERN, Locale.US)
        format.isLenient = false
        return format.parse(stamp, ParsePosition(0))?.time
    }
    // endregion names
}
