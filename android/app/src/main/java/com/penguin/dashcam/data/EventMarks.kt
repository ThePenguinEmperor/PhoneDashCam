package com.penguin.dashcam.data

/** Converts clip events to and from the text kept in a clip's marker file. */
object EventMarks {
    private const val SEPARATOR = "|"
    private const val LOOSE = "0"

    // region text
    /** Writes one event as a single line. */
    fun toLine(event: ClipEvent): String {
        val reason = event.reason.replace("\n", " ").replace(SEPARATOR, " ")
        val pin = if (event.isPinned) "1" else LOOSE
        return listOf(event.timeMs.toString(), reason, pin).joinToString(SEPARATOR) + "\n"
    }

    /** Reads all events in a marker file, skipping damaged lines. A line without a pin field counts as pinned. */
    fun parse(text: String): List<ClipEvent> {
        return text.lines().mapNotNull { line ->
            val fields = line.split(SEPARATOR)
            val timeMs = fields[0].toLongOrNull()
            if (timeMs == null) null else ClipEvent(timeMs, fields.getOrElse(1) { "" }, fields.getOrNull(2) != LOOSE)
        }
    }
    // endregion text
}
