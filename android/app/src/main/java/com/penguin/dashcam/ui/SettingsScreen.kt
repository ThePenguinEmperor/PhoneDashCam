package com.penguin.dashcam.ui

import android.app.Activity
import android.app.AlertDialog
import android.app.TimePickerDialog
import android.text.format.Formatter
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import com.penguin.dashcam.BuildConfig
import com.penguin.dashcam.R
import com.penguin.dashcam.RecorderService
import com.penguin.dashcam.link.Pairing
import com.penguin.dashcam.safety.Schedule

/** The few choices a dash cam needs. Each change takes effect at once. */
class SettingsScreen(private val activity: Activity, private val onScan: () -> Unit) : Screen {
    override val view: View = activity.layoutInflater.inflate(R.layout.screen_settings, null)
    private val list = view.findViewById<ViewGroup>(R.id.list)
    private var service: RecorderService? = null

    // region Screen
    override fun show(service: RecorderService) {
        this.service = service
        build(service)
    }

    override fun hide() {
        service = null
    }
    // endregion Screen

    // region rows
    private fun build(current: RecorderService) {
        list.removeAllViews()
        addLensRows(current)
        val settings = current.settings
        val formats = listOf(activity.getString(R.string.format_hevc), activity.getString(R.string.format_avc))
        addChoice(R.string.setting_format, formats, if (settings.useHevc) 0 else 1) { settings.useHevc = it == 0 }
        val minutes = CLIP_MINUTES.map { activity.resources.getQuantityString(R.plurals.minutes, it, it) }
        addChoice(R.string.setting_clip, minutes, CLIP_MINUTES.indexOf(settings.clipMinutes)) { settings.clipMinutes = CLIP_MINUTES[it] }
        addStorageRow(current)
        val days = KEEP_DAYS.map { activity.resources.getQuantityString(R.plurals.days, it, it) }
        addChoice(R.string.setting_keep, days, KEEP_DAYS.indexOf(settings.keepDays)) { settings.keepDays = KEEP_DAYS[it] }
        addSwitch(R.string.setting_overlay, R.string.setting_overlay_hint, settings.showOverlay) { settings.showOverlay = it }
        addSwitch(R.string.setting_sound, R.string.setting_sound_hint, settings.recordSound) { settings.recordSound = it }
        addSafetyRows(current)
        addPcRows(current)
        addRow(activity.getString(R.string.about), activity.getString(R.string.about_text, BuildConfig.VERSION_NAME))
    }

    private fun addLensRows(current: RecorderService) {
        val lenses = current.catalog.lenses
        val lens = current.catalog.choose(current.settings.lensKey) ?: return
        val names = lenses.mapIndexed { index, it ->
            activity.getString(if (index == 0) R.string.lens_widest else R.string.lens_other, it.viewAngle)
        }
        addChoice(R.string.setting_lens, names, lenses.indexOf(lens)) { current.settings.lensKey = lenses[it].key }
        val sizes = lens.sizes.map { it.width.toString() + " x " + it.height }
        val size = current.catalog.chooseSize(lens, current.settings.size)
        addChoice(R.string.setting_size, sizes, lens.sizes.indexOf(size)) { current.settings.size = lens.sizes[it] }
    }

    private fun addSafetyRows(current: RecorderService) {
        val settings = current.settings
        val crash = listOf(R.string.level_off, R.string.level_low, R.string.level_normal, R.string.level_high).map { activity.getString(it) }
        addChoice(R.string.setting_crash, crash, settings.crashLevel) { settings.crashLevel = it }
        val modes = listOf(activity.getString(R.string.mode_drive_long), activity.getString(R.string.mode_guard_long))
        addChoice(R.string.setting_mode, modes, if (settings.isGuard) 1 else 0) { settings.isGuard = it == 1 }
        if (!settings.isGuard) return
        val motion = listOf(R.string.motion_large, R.string.level_normal, R.string.motion_small).map { activity.getString(it) }
        addChoice(R.string.setting_motion, motion, settings.motionLevel - 1) { settings.motionLevel = it + 1 }
        val hours = settings.guardHours
        val text = if (hours.fromMinute == hours.toMinute) activity.getString(R.string.hours_always) else clock(hours.fromMinute) + " - " + clock(hours.toMinute)
        addRow(activity.getString(R.string.setting_hours), text).setOnClickListener { askHours(current) }
    }

    /** Asks for the first armed minute, then for the last. The same time twice means always. */
    private fun askHours(current: RecorderService) {
        val old = current.settings.guardHours
        askTime(R.string.hours_from, old.fromMinute) { from ->
            askTime(R.string.hours_to, old.toMinute) { to ->
                current.settings.guardHours = Schedule(from, to)
                applyChange()
            }
        }
    }

    private fun askTime(title: Int, minute: Int, onChoose: (Int) -> Unit) {
        val dialog = TimePickerDialog(activity, { _, hour, chosen -> onChoose(hour * 60 + chosen) }, minute / 60, minute % 60, true)
        dialog.setTitle(title)
        dialog.show()
    }

    private fun clock(minute: Int): String {
        val parts = listOf(minute / 60, minute % 60)
        return parts.joinToString(":") { it.toString().padStart(2, '0') }
    }

    private fun addPcRows(current: RecorderService) {
        val isPaired = Pairing.load(activity) != null
        val state = if (!isPaired) R.string.pc_none else if (current.link.isConnected) R.string.pc_connected else R.string.pc_away
        addRow(activity.getString(R.string.setting_pc), activity.getString(state)).setOnClickListener { askPc(current, isPaired) }
        if (!isPaired) return
        addSwitch(R.string.setting_standby, R.string.setting_standby_hint, current.settings.isStandby) {
            current.settings.isStandby = it
            activity.startService(RecorderService.command(activity, RecorderService.ACTION_STANDBY))
        }
    }

    private fun askPc(current: RecorderService, isPaired: Boolean) {
        val dialog = AlertDialog.Builder(activity).setTitle(R.string.setting_pc)
        if (isPaired) {
            dialog.setMessage(R.string.pc_forget_question).setPositiveButton(R.string.pc_forget) { _, _ -> pair(current, null) }
        } else {
            dialog.setMessage(R.string.pair_text).setPositiveButton(R.string.pair_scan) { _, _ -> onScan() }
            dialog.setNeutralButton(R.string.pair_type) { _, _ -> askCode(current) }
        }
        dialog.setNegativeButton(R.string.cancel, null).show()
    }

    private fun askCode(current: RecorderService) {
        val input = EditText(activity)
        AlertDialog.Builder(activity).setTitle(R.string.pair_type).setView(input).setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.pair_ok) { _, _ ->
                val pairing = Pairing.parse(input.text.toString())
                if (pairing == null) Toast.makeText(activity, R.string.pair_wrong, Toast.LENGTH_LONG).show() else pair(current, pairing)
            }.show()
    }

    private fun pair(current: RecorderService, pairing: Pairing?) {
        current.pair(pairing)
        build(current)
    }

    private fun addStorageRow(current: RecorderService) {
        val volumes = current.store.volumes()
        val names = volumes.map {
            activity.getString(R.string.volume_free, it.label, Formatter.formatShortFileSize(activity, it.directory.usableSpace))
        }
        val chosen = volumes.indexOf(current.store.activeVolume(current.settings.volumePath))
        addChoice(R.string.setting_storage, names, chosen) { current.settings.volumePath = volumes[it].directory.path }
    }

    private fun addChoice(title: Int, names: List<String>, chosen: Int, onChoose: (Int) -> Unit) {
        val row = addRow(activity.getString(title), names.getOrNull(chosen) ?: "")
        row.setOnClickListener {
            AlertDialog.Builder(activity).setTitle(title)
                .setSingleChoiceItems(names.toTypedArray(), chosen) { dialog, index ->
                    onChoose(index)
                    dialog.dismiss()
                    applyChange()
                }
                .setNegativeButton(R.string.cancel, null).show()
        }
    }

    private fun addSwitch(title: Int, hint: Int, isOn: Boolean, onChange: (Boolean) -> Unit) {
        val row = addRow(activity.getString(title), activity.getString(hint))
        val toggle = row.findViewById<Switch>(R.id.toggle)
        toggle.visibility = View.VISIBLE
        toggle.isChecked = isOn
        row.setOnClickListener {
            toggle.isChecked = !toggle.isChecked
            onChange(toggle.isChecked)
            service?.applySettings()
        }
    }

    private fun addRow(title: String, detail: String): View {
        val row = activity.layoutInflater.inflate(R.layout.item_setting, list, false)
        row.findViewById<TextView>(R.id.text_title).text = title
        row.findViewById<TextView>(R.id.text_detail).text = detail
        list.addView(row)
        return row
    }

    private fun applyChange() {
        val current = service ?: return
        current.applySettings()
        build(current)
    }
    // endregion rows

    private companion object {
        val CLIP_MINUTES = listOf(1, 2, 3, 5)
        val KEEP_DAYS = listOf(1, 3, 7, 14, 30)
    }
}
