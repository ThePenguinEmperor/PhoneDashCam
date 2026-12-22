package com.penguin.dashcam.data

import android.content.Context
import android.util.Size
import com.penguin.dashcam.safety.Schedule

/** The user's choices, kept in the app's private preferences. */
class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var lensKey: String?
        get() = prefs.getString("lens", null)
        set(value) = prefs.edit().putString("lens", value).apply()

    var size: Size
        get() = Size.parseSize(prefs.getString("size", "1920x1080"))
        set(value) = prefs.edit().putString("size", value.toString()).apply()

    var useHevc: Boolean
        get() = prefs.getBoolean("hevc", true)
        set(value) = prefs.edit().putBoolean("hevc", value).apply()

    var clipMinutes: Int
        get() = prefs.getInt("clip_minutes", 2)
        set(value) = prefs.edit().putInt("clip_minutes", value).apply()

    var volumePath: String?
        get() = prefs.getString("volume", null)
        set(value) = prefs.edit().putString("volume", value).apply()

    var keepDays: Int
        get() = prefs.getInt("keep_days", 7)
        set(value) = prefs.edit().putInt("keep_days", value).apply()

    var showOverlay: Boolean
        get() = prefs.getBoolean("overlay", true)
        set(value) = prefs.edit().putBoolean("overlay", value).apply()

    var recordSound: Boolean
        get() = prefs.getBoolean("sound", true)
        set(value) = prefs.edit().putBoolean("sound", value).apply()

    /** 0 is off, then low, normal and high. */
    var crashLevel: Int
        get() = prefs.getInt("crash", 2)
        set(value) = prefs.edit().putInt("crash", value).apply()

    /** True saves only around movement and bumps; false records everything. */
    var isGuard: Boolean
        get() = prefs.getBoolean("guard", false)
        set(value) = prefs.edit().putBoolean("guard", value).apply()

    var guardHours: Schedule
        get() = Schedule(prefs.getInt("guard_from", 0), prefs.getInt("guard_to", 0))
        set(value) = prefs.edit().putInt("guard_from", value.fromMinute).putInt("guard_to", value.toMinute).apply()

    /** 1 notices only large things, 2 is normal, 3 notices small things. */
    var motionLevel: Int
        get() = prefs.getInt("motion", 2)
        set(value) = prefs.edit().putInt("motion", value).apply()

    /** The 16 by 9 watched zones as 0 and 1, row by row. Empty watches everything. */
    var zones: String
        get() = prefs.getString("zones", "") ?: ""
        set(value) = prefs.edit().putString("zones", value).apply()

    /** True keeps the service ready while not recording, so the paired PC can reach the camera. */
    var isStandby: Boolean
        get() = prefs.getBoolean("standby", false)
        set(value) = prefs.edit().putBoolean("standby", value).apply()
}
