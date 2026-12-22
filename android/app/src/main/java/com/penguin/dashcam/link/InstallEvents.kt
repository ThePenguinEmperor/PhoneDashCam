package com.penguin.dashcam.link

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.util.Log
import com.penguin.dashcam.Notices

/** Handles the installer's answers, and tidies up after an update or a restart of the phone. */
class InstallEvents : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != RESULT) {
            Updater(context).clear()
            Notices(context).clearUpdate()
            BackupJob.schedule(context)
            return
        }
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            @Suppress("DEPRECATION")
            val question = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
            Notices(context).showInstall(question)
            context.startActivity(question.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } else if (status != PackageInstaller.STATUS_SUCCESS) {
            Log.e("InstallEvents", "install: " + intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE))
            if (intent.getBooleanExtra(QUIET, false)) Updater(context).installLoudly()
        }
    }

    companion object {
        const val RESULT = "com.penguin.dashcam.INSTALL_RESULT"
        const val QUIET = "quiet"
    }
}
