package com.penguin.dashcam

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.SystemClock
import android.util.Log

/** Follows the phone's own GPS receiver. Nothing is sent or looked up online. */
class PositionFeed(private val context: Context, private val onSpeed: (Float) -> Unit) : LocationListener {
    private val tag = "PositionFeed"
    private val manager = context.getSystemService(LocationManager::class.java)
    private var isRunning = false
    @Volatile private var last: Location? = null

    // region control
    /** Starts following the position, if the user allowed it and the phone has GPS. */
    fun start() {
        val isAllowed = context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (isRunning || !isAllowed || LocationManager.GPS_PROVIDER !in manager.allProviders) return
        try {
            manager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, this)
            isRunning = true
        } catch (e: SecurityException) {
            Log.e(tag, "start: " + e.message)
        }
    }

    /** Stops the GPS receiver. */
    fun stop() {
        if (isRunning) manager.removeUpdates(this)
        isRunning = false
        last = null
    }

    /** Returns the position, or null when the last fix is too old. */
    fun current(): Pair<Double, Double>? {
        val fix = last ?: return null
        val ageMs = (SystemClock.elapsedRealtimeNanos() - fix.elapsedRealtimeNanos) / 1_000_000
        return if (ageMs < MAX_AGE_MS) Pair(fix.latitude, fix.longitude) else null
    }
    // endregion control

    // region LocationListener
    override fun onLocationChanged(location: Location) {
        last = location
        if (location.hasSpeed()) onSpeed(location.speed)
    }

    override fun onProviderEnabled(provider: String) = Unit

    override fun onProviderDisabled(provider: String) = Unit

    @Deprecated("Called only by old Android versions")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
    // endregion LocationListener

    private companion object {
        const val MAX_AGE_MS = 10_000L
    }
}
