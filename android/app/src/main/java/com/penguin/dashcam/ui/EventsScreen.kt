package com.penguin.dashcam.ui

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.ImageView
import android.widget.ListView
import android.widget.TextView
import com.penguin.dashcam.R
import com.penguin.dashcam.RecorderService
import com.penguin.dashcam.data.Clip
import com.penguin.dashcam.data.EventList
import com.penguin.dashcam.data.EventRow
import com.penguin.dashcam.data.MediaInfo
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/** Lists pinned moments and saved parts, newest first. */
class EventsScreen(private val activity: Activity, private val onOpen: (Clip, Long) -> Unit) : Screen {
    override val view: View = activity.layoutInflater.inflate(R.layout.screen_events, null)
    private val emptyText = view.findViewById<View>(R.id.text_empty)
    private val clock = SimpleDateFormat("yyyy-MM-dd  HH:mm:ss", Locale.US)
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val pictures = LruCache<String, Bitmap>(60)
    private var service: RecorderService? = null
    private var rows: List<EventRow> = emptyList()
    private val adapter = object : BaseAdapter() {
        override fun getCount() = rows.size

        override fun getItem(position: Int) = rows[position]

        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, reused: View?, parent: ViewGroup): View {
            val item = reused ?: activity.layoutInflater.inflate(R.layout.item_event, parent, false)
            bind(item, rows[position])
            return item
        }
    }

    init {
        val list = view.findViewById<ListView>(R.id.list)
        list.adapter = adapter
        list.setOnItemClickListener { _, _, position, _ -> open(rows[position]) }
    }

    // region Screen
    override fun show(service: RecorderService) {
        this.service = service
        load()
    }

    override fun hide() {
        service = null
    }
    // endregion Screen

    // region list
    private fun load() {
        val current = service ?: return
        worker.execute {
            val found = EventList.rows(current.store.list(current.recordingFile))
            main.post { showRows(found) }
        }
    }

    private fun showRows(found: List<EventRow>) {
        rows = found
        emptyText.visibility = if (rows.isEmpty()) View.VISIBLE else View.GONE
        adapter.notifyDataSetChanged()
    }

    private fun bind(item: View, row: EventRow) {
        item.findViewById<TextView>(R.id.text_time).text = clock.format(Date(row.timeMs))
        item.findViewById<TextView>(R.id.text_reason).text = row.event?.reason ?: activity.getString(R.string.event_saved)
        item.findViewById<View>(R.id.button_delete).setOnClickListener { askRemove(row) }
        val image = item.findViewById<ImageView>(R.id.image)
        val key = row.clip.file.path + row.timeMs
        val known = pictures.get(key)
        image.tag = key
        image.setImageBitmap(known)
        if (known == null) loadPicture(image, key, row)
    }

    private fun loadPicture(image: ImageView, key: String, row: EventRow) {
        worker.execute {
            val picture = MediaInfo.thumbnail(row.clip.file, row.timeMs - row.clip.startMs)
            if (picture != null) {
                pictures.put(key, picture)
                main.post { if (image.tag == key) image.setImageBitmap(picture) }
            }
        }
    }
    // endregion list

    // region actions
    private fun open(row: EventRow) {
        val leadInMs = if (row.event == null) 0L else LEAD_IN_MS
        onOpen(row.clip, maxOf(row.clip.startMs, row.timeMs - leadInMs))
    }

    private fun askRemove(row: EventRow) {
        val dialog = AlertDialog.Builder(activity).setNegativeButton(R.string.cancel, null)
        if (row.event == null) {
            dialog.setMessage(R.string.delete_saved_question)
            dialog.setPositiveButton(R.string.delete) { _, _ -> change { it.store.delete(row.clip) } }
        } else {
            dialog.setMessage(R.string.unpin_question)
            dialog.setPositiveButton(R.string.unpin) { _, _ -> change { it.store.removeEvent(row.event) } }
        }
        dialog.show()
    }

    private fun change(action: (RecorderService) -> Unit) {
        val current = service ?: return
        action(current)
        load()
    }
    // endregion actions

    private companion object {
        const val LEAD_IN_MS = 10_000L
    }
}
