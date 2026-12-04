package com.sambasync.tool.ui.tasks

import android.app.Dialog
import android.app.TimePickerDialog
import android.os.Bundle
import android.view.View
import android.widget.ArrayAdapter
import androidx.core.os.bundleOf
import androidx.fragment.app.DialogFragment
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.gson.Gson
import com.sambasync.tool.data.model.ScheduleConfig
import com.sambasync.tool.data.model.ScheduleFrequency
import com.sambasync.tool.databinding.DialogScheduleConfigBinding
import java.util.Locale

class ScheduleEditorDialog : DialogFragment() {
    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val b = DialogScheduleConfigBinding.inflate(layoutInflater)
        val gson = Gson()
        val config = arguments?.getString("config")?.let { runCatching { gson.fromJson(it, ScheduleConfig::class.java) }.getOrNull() }
            ?: ScheduleConfig(ScheduleFrequency.DAILY, "09:00")
        val choices = arrayOf("每天", "每周", "每月")
        val chips = listOf(b.chipMonday, b.chipTuesday, b.chipWednesday, b.chipThursday, b.chipFriday, b.chipSaturday, b.chipSunday)
        b.spinnerFrequency.setAdapter(ArrayAdapter(requireContext(), android.R.layout.simple_dropdown_item_1line, choices))
        b.spinnerFrequency.setText(choices[config.frequency.ordinal], false)
        b.etScheduleTime.setText(config.scheduleTime)
        b.etMonthDay.setText((config.monthDay ?: 1).toString())
        chips.forEachIndexed { i, chip -> chip.isChecked = i + 1 in config.weekDays.orEmpty() }
        b.switchRequireWifi.isChecked = config.requireWiFi
        b.switchRequireCharging.isChecked = config.requireCharging
        b.switchRequireIdle.isChecked = config.requireIdle
        fun display() {
            b.layoutWeekDays.visibility = if (b.spinnerFrequency.text.toString() == choices[1]) View.VISIBLE else View.GONE
            b.layoutMonthDay.visibility = if (b.spinnerFrequency.text.toString() == choices[2]) View.VISIBLE else View.GONE
        }
        display()
        b.spinnerFrequency.setOnItemClickListener { _, _, _, _ -> display() }
        b.etScheduleTime.setOnClickListener {
            val hhmm = b.etScheduleTime.text.toString().split(":")
            TimePickerDialog(requireContext(), { _, h, m -> b.etScheduleTime.setText(String.format(Locale.ROOT, "%02d:%02d", h, m)) },
                hhmm.getOrNull(0)?.toIntOrNull() ?: 9, hhmm.getOrNull(1)?.toIntOrNull() ?: 0, true).show()
        }
        val dialog = MaterialAlertDialogBuilder(requireContext()).setTitle("运行时间与条件").setView(b.root)
            .setNegativeButton("取消", null).setPositiveButton("应用", null).create()
        dialog.setOnShowListener {
            display()
            dialog.getButton(-1).setOnClickListener {
                val frequency = ScheduleFrequency.values()[choices.indexOf(b.spinnerFrequency.text.toString()).coerceAtLeast(0)]
                val days = chips.mapIndexedNotNull { i, chip -> if (chip.isChecked) i + 1 else null }
                val day = b.etMonthDay.text.toString().toIntOrNull()
                if (frequency == ScheduleFrequency.WEEKLY && days.isEmpty()) {
                    b.spinnerFrequency.error = "请选择至少一天"; return@setOnClickListener
                }
                if (frequency == ScheduleFrequency.MONTHLY && (day == null || day !in 1..31)) {
                    b.etMonthDay.error = "请输入 1–31"; return@setOnClickListener
                }
                val schedule = ScheduleConfig(frequency, b.etScheduleTime.text.toString(),
                    if (frequency == ScheduleFrequency.WEEKLY) days else null,
                    if (frequency == ScheduleFrequency.MONTHLY) day else null,
                    b.switchRequireWifi.isChecked, b.switchRequireCharging.isChecked, b.switchRequireIdle.isChecked)
                parentFragmentManager.setFragmentResult(RESULT, bundleOf("config" to gson.toJson(schedule)))
                dismiss()
            }
        }
        return dialog
    }

    companion object {
        const val RESULT = "task.schedule"
        fun create(config: String?) = ScheduleEditorDialog().apply { arguments = bundleOf("config" to config) }
    }
}
