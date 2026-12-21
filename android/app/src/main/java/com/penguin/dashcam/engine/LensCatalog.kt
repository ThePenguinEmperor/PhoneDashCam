package com.penguin.dashcam.engine

import android.content.Context
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Build
import android.util.Log
import android.util.Size

/**
 * One rear lens the app can record with.
 * @property physicalId Set when the lens is only reachable through the grouped camera [cameraId].
 */
data class Lens(
    val cameraId: String,
    val physicalId: String?,
    val viewAngle: Int,
    val sensorOrientation: Int,
    val sensorPixels: Long,
    val hasLamp: Boolean,
    val sizes: List<Size>
) {
    val key get() = cameraId + "/" + (physicalId ?: "")
}

/** Finds the rear lenses of this phone, widest first. Small helper lenses are left out unless there is nothing better. */
class LensCatalog(context: Context) {
    private val tag = "LensCatalog"
    private val manager = context.getSystemService(CameraManager::class.java)
    val lenses: List<Lens> by lazy { find() }

    // region choice
    /** Returns the lens with [key], or the widest lens when there is no such lens. */
    fun choose(key: String?): Lens? {
        return lenses.firstOrNull { it.key == key } ?: lenses.firstOrNull()
    }

    /** Returns the wanted size, or the closest size the lens supports. */
    fun chooseSize(lens: Lens, wanted: Size): Size {
        val wantedPixels = wanted.width * wanted.height
        return lens.sizes.minBy { Math.abs(it.width * it.height - wantedPixels) }
    }

    /** Returns the camera whose lamp can be used while no lens is open, or null. */
    fun lampCameraId(): String? {
        val lit = lenses.firstOrNull { it.hasLamp && it.physicalId == null }
        return lit?.cameraId
    }
    // endregion choice

    // region search
    private fun find(): List<Lens> {
        return try {
            val listed = manager.cameraIdList.toList()
            val grouped = listed.flatMap { readPhysical(it) }
            val found = (listed + hiddenIds(listed)).mapNotNull { read(it, null) } + grouped
            val large = found.filter { it.sensorPixels >= MIN_SENSOR_PIXELS }.ifEmpty { found }
            large.distinctBy { it.viewAngle }.sortedByDescending { it.viewAngle }
        } catch (e: CameraAccessException) {
            Log.e(tag, "find: " + e.message)
            emptyList()
        }
    }

    /** Some phones leave extra lenses out of the camera list, but still open them by number. */
    private fun hiddenIds(listed: List<String>): List<String> {
        val candidates = (0..MAX_HIDDEN_ID).map { it.toString() }
        return candidates - listed.toSet()
    }

    private fun readPhysical(cameraId: String): List<Lens> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return emptyList()
        val ids = manager.getCameraCharacteristics(cameraId).physicalCameraIds
        return ids.mapNotNull { read(cameraId, it) }
    }

    private fun read(cameraId: String, physicalId: String?): Lens? {
        val info = try {
            manager.getCameraCharacteristics(physicalId ?: cameraId)
        } catch (_: IllegalArgumentException) {
            return null
        }
        val sizes = videoSizes(info)
        if (!isUsable(info) || sizes.isEmpty()) return null
        val orientation = info.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
        val array = info.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE) ?: return null
        val hasLamp = info.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        return Lens(cameraId, physicalId, viewAngle(info), orientation, array.width.toLong() * array.height, hasLamp, sizes)
    }

    private fun isUsable(info: CameraCharacteristics): Boolean {
        val abilities = info.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: return false
        val isRear = info.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
        val isColor = CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_BACKWARD_COMPATIBLE in abilities
        return isRear && isColor
    }

    private fun videoSizes(info: CameraCharacteristics): List<Size> {
        val map = info.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: return emptyList()
        val all = map.getOutputSizes(SurfaceTexture::class.java) ?: return emptyList()
        return all.filter { it.width * 9 == it.height * 16 && it.height in 720..2160 }.sortedByDescending { it.width }
    }

    private fun viewAngle(info: CameraCharacteristics): Int {
        val sensor = info.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
        val array = info.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE)
        val active = info.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
        val focal = info.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.minOrNull()
        if (sensor == null || array == null || active == null || focal == null) return 0
        return LensMath.viewAngle(sensor.width, active.width(), array.width, focal)
    }
    // endregion search

    private companion object {
        const val MIN_SENSOR_PIXELS = 4_000_000L
        const val MAX_HIDDEN_ID = 63
    }
}
