package com.penguin.dashcam.data

import android.content.Context
import android.os.Environment
import android.util.Log
import com.penguin.dashcam.R
import java.io.File

/** A place that can hold clips, such as the phone or an SD card. */
data class Volume(val directory: File, val label: String)

/** Finds, marks and deletes clips in the app's own folder on every volume. */
class ClipStore(private val context: Context) {
    private val tag = "ClipStore"
    private val marksLock = Any()

    // region volumes
    /** Lists the volumes that are mounted now; the phone's own storage comes first. */
    fun volumes(): List<Volume> {
        return context.getExternalFilesDirs(null).filterNotNull().filter {
            Environment.getExternalStorageState(it) == Environment.MEDIA_MOUNTED
        }.map {
            val isCard = Environment.isExternalStorageRemovable(it)
            Volume(it, context.getString(if (isCard) R.string.volume_card else R.string.volume_phone))
        }
    }

    /** Returns the chosen volume, or the first one when the chosen card is missing. */
    fun activeVolume(path: String?): Volume? {
        val volumes = volumes()
        return volumes.firstOrNull { it.directory.path == path } ?: volumes.firstOrNull()
    }

    /** Creates the path for a new clip on [volume]; the file itself is not created. */
    fun newFile(volume: Volume, prefix: String, startMs: Long): File {
        val folder = File(volume.directory, FOLDER)
        if (!folder.isDirectory && !folder.mkdirs()) Log.e(tag, "newFile: cannot create " + folder.path)
        return File(folder, ClipNames.build(prefix, startMs))
    }
    // endregion volumes

    // region clips
    /** Lists finished clips from oldest to newest. [recording] is left out. */
    fun list(recording: File?): List<Clip> {
        val files = volumes().flatMap { File(it.directory, FOLDER).listFiles()?.toList() ?: emptyList() }
        return files.filter { it != recording && it.length() > 0 }.mapNotNull { read(it) }.sortedBy { it.startMs }
    }

    /** Returns the clip file with this name, or null. */
    fun find(name: String): File? {
        if (ClipNames.parseStart(name) == null) return null
        return volumes().map { File(File(it.directory, FOLDER), name) }.firstOrNull { it.isFile }
    }

    private fun read(file: File): Clip? {
        val startMs = ClipNames.parseStart(file.name) ?: return null
        val marks = marksFile(file)
        val events = if (marks.isFile) EventMarks.parse(marks.readText()) else emptyList()
        val isSaved = file.name.startsWith(ClipNames.SAVED_PREFIX)
        val endMs = if (isSaved) startMs + MediaInfo.durationMs(file) else maxOf(file.lastModified(), startMs)
        return Clip(file, startMs, endMs, file.length(), events, isSaved)
    }

    /** Deletes a clip and its marker file. Returns false when the clip is still there. */
    fun delete(clip: Clip): Boolean {
        val deleted = clip.file.delete()
        if (deleted) marksFile(clip.file).delete() else Log.e(tag, "delete: failed for " + clip.file.name)
        return deleted
    }
    // endregion clips

    // region events
    /** Adds an event to a clip, which also protects it from the loop. Works on a clip still being recorded. */
    fun addEvent(file: File, event: ClipEvent) {
        synchronized(marksLock) {
            try {
                marksFile(file).appendText(EventMarks.toLine(event))
            } catch (e: java.io.IOException) {
                Log.e(tag, "addEvent: " + e.message)
            }
        }
    }

    /** Removes one event from every clip that carries it, so the loop may delete them again. */
    fun removeEvent(event: ClipEvent) {
        synchronized(marksLock) {
            for (clip in list(null).filter { event in it.events }) {
                val left = clip.events - event
                try {
                    marksFile(clip.file).writeText(left.joinToString("") { EventMarks.toLine(it) })
                } catch (e: java.io.IOException) {
                    Log.e(tag, "removeEvent: " + e.message)
                }
            }
        }
    }

    private fun marksFile(file: File): File {
        val name = file.nameWithoutExtension + MARKS_EXTENSION
        return File(file.parentFile, name)
    }
    // endregion events

    private companion object {
        const val FOLDER = "Clips"
        const val MARKS_EXTENSION = ".events"
    }
}
