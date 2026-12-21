package com.penguin.dashcam.data

/** One line of the event list. [event] is null for a saved part. */
data class EventRow(val clip: Clip, val event: ClipEvent?) {
    val timeMs = event?.timeMs ?: clip.startMs
}

/** Turns clips into the list of events. */
object EventList {

    /** Returns events and saved parts, newest first. An event marked on several clips is shown once, on the clip that holds it. */
    fun rows(clips: List<Clip>): List<EventRow> {
        val marked = clips.flatMap { clip -> clip.events.map { EventRow(clip, it) } }
        val events = marked.groupBy { it.event }.values.map { same ->
            same.firstOrNull { it.timeMs in it.clip.startMs..it.clip.endMs } ?: same.first()
        }
        val saved = clips.filter { it.isSaved }.map { EventRow(it, null) }
        return (events + saved).sortedByDescending { it.timeMs }
    }
}
