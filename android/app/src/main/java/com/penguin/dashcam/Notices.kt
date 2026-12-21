package com.penguin.dashcam

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.penguin.dashcam.data.ClipEvent
import com.penguin.dashcam.ui.MainActivity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Builds and shows all notifications of the app. */
class Notices(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)

    init {
        addChannel(QUIET_CHANNEL, R.string.channel_name, NotificationManager.IMPORTANCE_LOW)
        addChannel(EVENT_CHANNEL, R.string.channel_events, NotificationManager.IMPORTANCE_HIGH)
        addChannel(UPDATE_CHANNEL, R.string.channel_updates, NotificationManager.IMPORTANCE_DEFAULT)
    }

    // region ongoing
    /** Returns the notification that stays while recording or watching. */
    fun recording(isGuard: Boolean): Notification {
        val title = if (isGuard) R.string.guard_title else R.string.recording_title
        return builder(QUIET_CHANNEL, title, null).setOngoing(true).setUsesChronometer(true)
            .addAction(action(R.string.action_pin, RecorderService.ACTION_PIN))
            .addAction(action(R.string.action_stop, RecorderService.ACTION_STOP)).build()
    }

    /** Returns the notification that stays while the app only waits for the PC, or for a reason to start again. */
    fun waiting(text: Int): Notification {
        return builder(QUIET_CHANNEL, R.string.waiting_title, null).setContentText(context.getString(text)).setOngoing(true)
            .addAction(action(R.string.action_stop, RecorderService.ACTION_STOP)).build()
    }
    // endregion ongoing

    // region single
    /** Shows an event; a tap opens the event list. */
    fun showEvent(event: ClipEvent) {
        val time = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(event.timeMs))
        val notice = builder(EVENT_CHANNEL, 0, MainActivity.OPEN_EVENTS).setContentTitle(event.reason).setContentText(time)
        manager.notify(EVENT_ID, notice.setAutoCancel(true).build())
    }

    /** Shows that recording ended by itself. */
    fun showStopped(text: Int) {
        val notice = builder(EVENT_CHANNEL, R.string.failed_title, null).setContentText(context.getString(text))
        manager.notify(STOPPED_ID, notice.setAutoCancel(true).build())
    }

    /** Offers an update; a tap downloads and installs it. */
    fun showUpdate(build: Int) {
        val notice = builder(UPDATE_CHANNEL, 0, MainActivity.INSTALL_UPDATE)
            .setContentTitle(context.getString(R.string.update_title, build)).setContentText(context.getString(R.string.update_text))
        manager.notify(UPDATE_ID, notice.setAutoCancel(true).build())
    }

    /** Offers to open Android's install question again. */
    fun showInstall(question: Intent) {
        val open = PendingIntent.getActivity(context, INSTALL_REQUEST, question, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notice = builder(UPDATE_CHANNEL, R.string.install_title, null).setContentText(context.getString(R.string.install_text))
        manager.notify(UPDATE_ID, notice.setContentIntent(open).setAutoCancel(true).build())
    }

    /** Takes the update notification away. */
    fun clearUpdate() = manager.cancel(UPDATE_ID)
    // endregion single

    // region building
    private fun addChannel(id: String, name: Int, importance: Int) {
        val channel = NotificationChannel(id, context.getString(name), importance)
        manager.createNotificationChannel(channel)
    }

    private fun builder(channel: String, title: Int, openAction: String?): Notification.Builder {
        val intent = Intent(context, MainActivity::class.java).setAction(openAction)
        val open = PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val created = Notification.Builder(context, channel).setSmallIcon(R.drawable.ic_record).setContentIntent(open)
        return if (title == 0) created else created.setContentTitle(context.getString(title))
    }

    private fun action(label: Int, name: String): Notification.Action {
        val intent = PendingIntent.getService(context, 0, RecorderService.command(context, name), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Action.Builder(null, context.getString(label), intent).build()
    }
    // endregion building

    companion object {
        const val ONGOING_ID = 1
        private const val STOPPED_ID = 2
        private const val EVENT_ID = 3
        private const val UPDATE_ID = 4
        private const val INSTALL_REQUEST = 1
        private const val QUIET_CHANNEL = "recording"
        private const val EVENT_CHANNEL = "events"
        private const val UPDATE_CHANNEL = "updates"
    }
}
