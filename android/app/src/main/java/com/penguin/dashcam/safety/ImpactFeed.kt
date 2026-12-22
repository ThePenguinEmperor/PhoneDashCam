package com.penguin.dashcam.safety

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.HandlerThread

/** Feeds the accelerometer to an [ImpactDetector]. [onImpact] runs on the feed's own thread. */
class ImpactFeed(context: Context, private val onImpact: (Impact, Long) -> Unit) : SensorEventListener {
    private val manager = context.getSystemService(SensorManager::class.java)
    private var thread: HandlerThread? = null
    @Volatile private var detector: ImpactDetector? = null

    // region control
    /** Starts listening. [scale] multiplies the limits; above 1 is less sensitive. */
    fun start(scale: Float) {
        stop()
        val sensor = manager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return
        val created = HandlerThread("impact").apply { start() }
        thread = created
        detector = ImpactDetector(scale)
        manager.registerListener(this, sensor, SAMPLE_US, Handler(created.looper))
    }

    /** Stops listening. */
    fun stop() {
        manager.unregisterListener(this)
        thread?.quitSafely()
        thread = null
        detector = null
    }

    /** Passes on a GPS speed in meters per second. */
    fun addSpeed(speed: Float) {
        val current = detector ?: return
        current.addSpeed(System.currentTimeMillis(), speed)
    }
    // endregion control

    // region SensorEventListener
    override fun onSensorChanged(event: SensorEvent) {
        val found = detector?.addMotion(System.currentTimeMillis(), event.values[0], event.values[1], event.values[2]) ?: return
        onImpact(found.first, found.second)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    // endregion SensorEventListener

    private companion object {
        const val SAMPLE_US = 10_000
    }
}
