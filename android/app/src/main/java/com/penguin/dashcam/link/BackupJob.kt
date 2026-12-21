package com.penguin.dashcam.link

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import com.penguin.dashcam.RecorderService

/** Wakes the app now and then on Wi-Fi, so the PC can copy new clips while DashCam is closed. */
class BackupJob : JobService(), ServiceConnection {
    private val main = Handler(Looper.getMainLooper())
    private var parameters: JobParameters? = null
    private var service: RecorderService? = null

    // region JobService
    override fun onStartJob(params: JobParameters): Boolean {
        parameters = params
        val isBound = bindService(Intent(this, RecorderService::class.java), this, Context.BIND_AUTO_CREATE)
        main.postDelayed({ checkDone(false) }, FIRST_LOOK_MS)
        main.postDelayed({ checkDone(true) }, LONGEST_MS)
        return isBound
    }

    override fun onStopJob(params: JobParameters): Boolean {
        release()
        return true
    }
    // endregion JobService

    // region ServiceConnection
    override fun onServiceConnected(name: ComponentName, binder: IBinder) {
        service = (binder as RecorderService.Link).service
    }

    override fun onServiceDisconnected(name: ComponentName) {
        service = null
    }
    // endregion ServiceConnection

    // region ending
    private fun checkDone(isLast: Boolean) {
        val params = parameters ?: return
        if (!isLast && service?.isBackupRunning == true) {
            main.postDelayed({ checkDone(false) }, NEXT_LOOK_MS)
            return
        }
        release()
        jobFinished(params, false)
    }

    private fun release() {
        main.removeCallbacksAndMessages(null)
        if (parameters != null) unbindService(this)
        parameters = null
        service = null
    }
    // endregion ending

    companion object {
        private const val ID = 1
        private const val EVERY_MS = 60 * 60_000L
        private const val FIRST_LOOK_MS = 30_000L
        private const val NEXT_LOOK_MS = 5000L
        private const val LONGEST_MS = 9 * 60_000L

        /** Plans the job while a PC is paired, and cancels it otherwise. */
        fun schedule(context: Context) {
            val scheduler = context.getSystemService(JobScheduler::class.java)
            if (Pairing.load(context) == null) return scheduler.cancel(ID)
            if (scheduler.getPendingJob(ID) != null) return
            val job = JobInfo.Builder(ID, ComponentName(context, BackupJob::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
                .setPeriodic(EVERY_MS).setPersisted(true).build()
            scheduler.schedule(job)
        }
    }
}
