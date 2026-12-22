package com.penguin.dashcam.safety

/**
 * The daily hours in which the security camera is armed.
 * @property fromMinute First armed minute of the day.
 * @property toMinute First minute that is no longer armed. A value below [fromMinute] means the next morning; an equal one means all day.
 */
data class Schedule(val fromMinute: Int, val toMinute: Int) {

    /** Returns whether a minute of the day is inside the armed hours. */
    fun isArmed(minuteOfDay: Int): Boolean {
        return when {
            fromMinute == toMinute -> true
            fromMinute < toMinute -> minuteOfDay in fromMinute until toMinute
            else -> minuteOfDay >= fromMinute || minuteOfDay < toMinute
        }
    }
}
