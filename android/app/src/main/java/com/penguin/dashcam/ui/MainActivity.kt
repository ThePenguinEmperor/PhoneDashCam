package com.penguin.dashcam.ui

import android.Manifest
import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import com.penguin.dashcam.R
import com.penguin.dashcam.RecorderService
import com.penguin.dashcam.data.Clip
import com.penguin.dashcam.link.PairScanner
import com.penguin.dashcam.link.Pairing
import com.penguin.dashcam.link.Updater
import kotlin.concurrent.thread

/** The only activity: four tabs over one recording service. */
class MainActivity : Activity() {
    private val tabs = intArrayOf(R.id.tab_record, R.id.tab_history, R.id.tab_events, R.id.tab_settings)
    private val history by lazy { HistoryScreen(this) }
    private val screens by lazy {
        listOf(RecordScreen(this), history, EventsScreen(this) { clip, timeMs -> openClip(clip, timeMs) }, SettingsScreen(this) { scanPairing() })
    }
    private var selected = 0
    private var service: RecorderService? = null
    private var isUpdateWanted = false

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            service = (binder as RecorderService.Link).service
            showSelected()
            if (isUpdateWanted) startUpdate()
        }

        override fun onServiceDisconnected(name: ComponentName) {
            service = null
        }
    }

    // region Activity
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        val content = findViewById<ViewGroup>(R.id.content)
        screens.forEach { content.addView(it.view) }
        tabs.forEachIndexed { index, id -> findViewById<View>(id).setOnClickListener { select(index) } }
        markSelected()
        askPermissions()
        onOrder(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        onOrder(intent)
    }

    override fun onStart() {
        super.onStart()
        bindService(Intent(this, RecorderService::class.java), connection, Context.BIND_AUTO_CREATE)
    }

    override fun onStop() {
        screens[selected].hide()
        service?.setTap(SCAN, null)
        unbindService(connection)
        service = null
        super.onStop()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        showSelected()
    }
    // endregion Activity

    // region tabs
    private fun select(index: Int) {
        if (index == selected) return
        screens[selected].hide()
        selected = index
        markSelected()
        showSelected()
    }

    private fun markSelected() {
        tabs.forEachIndexed { index, id -> findViewById<View>(id).isSelected = index == selected }
        screens.forEachIndexed { index, screen -> screen.view.visibility = if (index == selected) View.VISIBLE else View.GONE }
    }

    private fun showSelected() {
        val ready = service ?: return
        screens[selected].show(ready)
    }

    private fun openClip(clip: Clip, timeMs: Long) {
        history.openAt(clip, timeMs)
        select(tabs.indexOf(R.id.tab_history))
    }

    /** Shows the live view and pairs with the PC whose code comes into view. */
    private fun scanPairing() {
        val current = service ?: return
        select(tabs.indexOf(R.id.tab_record))
        Toast.makeText(this, R.string.pair_scan_hint, Toast.LENGTH_LONG).show()
        current.setTap(SCAN, PairScanner { found -> runOnUiThread { onPaired(found) } }.tap())
    }

    private fun onPaired(pairing: Pairing) {
        val current = service ?: return
        current.setTap(SCAN, null)
        current.pair(pairing)
        Toast.makeText(this, R.string.pair_done, Toast.LENGTH_LONG).show()
    }
    // endregion tabs

    // region orders
    /** Does what a tapped notification asks for. */
    private fun onOrder(intent: Intent) {
        if (intent.action == OPEN_EVENTS) select(tabs.indexOf(R.id.tab_events))
        if (intent.action != INSTALL_UPDATE) return
        isUpdateWanted = true
        if (service != null) startUpdate()
    }

    private fun startUpdate() {
        isUpdateWanted = false
        intent.action = null
        val current = service ?: return
        if (current.isOn) return say(R.string.update_stop_first)
        if (!packageManager.canRequestPackageInstalls()) {
            say(R.string.update_allow)
            startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + packageName)))
            return
        }
        say(R.string.update_loading)
        thread {
            val isStarted = Updater(this).fetchAndInstall(current.link)
            if (!isStarted) runOnUiThread { say(R.string.update_failed) }
        }
    }

    private fun say(message: Int) {
        val toast = Toast.makeText(this, message, Toast.LENGTH_LONG)
        toast.show()
    }
    // endregion orders

    // region permissions
    private fun askPermissions() {
        val wanted = mutableListOf(
            Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO,
            Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) wanted += Manifest.permission.POST_NOTIFICATIONS
        val missing = wanted.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) requestPermissions(missing.toTypedArray(), 1)
    }
    // endregion permissions

    companion object {
        const val OPEN_EVENTS = "com.penguin.dashcam.OPEN_EVENTS"
        const val INSTALL_UPDATE = "com.penguin.dashcam.INSTALL_UPDATE"
        private const val SCAN = "scan"
    }
}
