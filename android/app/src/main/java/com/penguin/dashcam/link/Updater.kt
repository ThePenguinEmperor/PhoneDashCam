package com.penguin.dashcam.link

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.util.Log
import com.penguin.dashcam.BuildConfig
import com.penguin.dashcam.data.EvidenceLog
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/** A newer app build that the PC holds. */
data class Offer(val build: Int, val size: Long, val sha256: String)

/**
 * Gets app updates from the paired PC and hands them to Android's installer.
 * A download goes on where it stopped, must match the PC's SHA-256, and Android accepts it only with the same signature.
 */
class Updater(private val context: Context) {
    private val tag = "Updater"
    private val prefs = context.getSharedPreferences("update", Context.MODE_PRIVATE)
    private val folder = File(context.cacheDir, "update")

    // region offers
    /** Remembers a build offered by the PC. Returns true when it is new to this phone. */
    fun onOffer(head: JSONObject): Boolean {
        val offer = usable(head.optInt("build"), head.optLong("size"), head.optString("sha256"), BuildConfig.VERSION_CODE)
        val isNews = offer != null && offer.build != prefs.getInt("build", 0)
        val edit = prefs.edit()
        if (offer == null) edit.clear() else edit.putInt("build", offer.build).putLong("size", offer.size).putString("sha", offer.sha256)
        edit.apply()
        return isNews
    }

    /** Returns the build that waits to be installed, or null. */
    fun offer(): Offer? {
        val sha256 = prefs.getString("sha", "") ?: ""
        return usable(prefs.getInt("build", 0), prefs.getLong("size", 0), sha256, BuildConfig.VERSION_CODE)
    }
    // endregion offers

    // region installing
    /** Downloads the offered build and starts installing it. Returns false when that failed. Not for the main thread. */
    fun fetchAndInstall(link: PcLink): Boolean {
        val offer = offer() ?: return false
        return try {
            install(download(link, offer), true)
            true
        } catch (e: IOException) {
            Log.e(tag, "fetchAndInstall: " + e.message)
            false
        }
    }

    /**
     * Installs the downloaded build once more, showing Android's own question.
     * Some phones, Xiaomi among them, refuse an update without it.
     */
    fun installLoudly() {
        val file = folder.listFiles()?.firstOrNull { it.name.endsWith(".apk") } ?: return
        try {
            install(file, false)
        } catch (e: IOException) {
            Log.e(tag, "installLoudly: " + e.message)
        }
    }

    /** Deletes what is left of an update. */
    fun clear() {
        if (offer() == null) folder.deleteRecursively()
    }

    private fun download(link: PcLink, offer: Offer): File {
        folder.mkdirs()
        val part = File(folder, offer.build.toString() + "-" + offer.sha256.take(12) + ".part")
        folder.listFiles()?.filter { it != part }?.forEach { it.delete() }
        FileOutputStream(part, true).use { output ->
            var offset = part.length()
            while (offset < offer.size) {
                val head = JSONObject().put("type", "apk").put("build", offer.build).put("offset", offset).put("length", PIECE_BYTES)
                val piece = link.ask(head)?.body
                if (piece == null || piece.isEmpty()) throw IOException("the PC stopped answering")
                output.write(piece)
                offset += piece.size
            }
        }
        if (part.length() != offer.size || EvidenceLog.hash(part) != offer.sha256) {
            part.delete()
            throw IOException("the file does not match")
        }
        val whole = File(folder, offer.build.toString() + ".apk")
        if (!part.renameTo(whole)) throw IOException("cannot keep the file")
        return whole
    }

    private fun install(apk: File, isQuiet: Boolean) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(context.packageName)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && isQuiet) {
            params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            session.openWrite("dashcam.apk", 0, apk.length()).use { output ->
                apk.inputStream().use { it.copyTo(output) }
                session.fsync(output)
            }
            val result = Intent(context, InstallEvents::class.java).setAction(InstallEvents.RESULT).putExtra(InstallEvents.QUIET, isQuiet)
            val mutable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
            val sender = PendingIntent.getBroadcast(context, id, result, PendingIntent.FLAG_UPDATE_CURRENT or mutable)
            session.commit(sender.intentSender)
        }
    }
    // endregion installing

    companion object {
        private const val PIECE_BYTES = 256 * 1024
        private const val MOST_BYTES = 100_000_000L

        /** Returns the offer when it is newer than [current] and has a usable size and checksum. */
        fun usable(build: Int, size: Long, sha256: String, current: Int): Offer? {
            val isUsable = build > current && size in 1..MOST_BYTES && sha256.matches(Regex("[0-9a-f]{64}"))
            return if (isUsable) Offer(build, size, sha256) else null
        }
    }
}
