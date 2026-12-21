package com.penguin.dashcam.safety

/** The state of the battery. */
data class Battery(val level: Int, val isCharging: Boolean, val degrees: Int)

/** Why recording has to rest. */
enum class Rest { HOT, LOW }

/** Decides when recording must rest to protect the phone. */
object PhoneCare {
    private const val HOT_DEGREES = 50
    private const val COOL_DEGREES = 45
    private const val LOW_LEVEL = 10
    private const val FINE_LEVEL = 15

    /**
     * Returns why recording must rest now, or null when it may run.
     * @param current The reason it rests at the moment; it ends only after a clear recovery.
     */
    fun rest(battery: Battery, current: Rest?): Rest? {
        val hotLimit = if (current == Rest.HOT) COOL_DEGREES else HOT_DEGREES
        val lowLimit = if (current == Rest.LOW) FINE_LEVEL else LOW_LEVEL
        return when {
            battery.degrees >= hotLimit -> Rest.HOT
            !battery.isCharging && battery.level <= lowLimit -> Rest.LOW
            else -> null
        }
    }
}
