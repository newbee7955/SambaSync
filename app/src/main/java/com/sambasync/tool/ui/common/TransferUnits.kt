package com.sambasync.tool.ui.common

import java.text.NumberFormat
import java.util.Locale

internal class TransferUnits(locale: Locale) {
    private val number = NumberFormat.getNumberInstance(locale).apply {
        isGroupingUsed = false
        maximumFractionDigits = 1
    }
    private val percentage = NumberFormat.getPercentInstance(locale)

    fun size(bytes: Long): String {
        var amount = bytes.coerceAtLeast(0L).toDouble()
        var unit = 0
        while (amount >= 1024.0 && unit < UNITS.lastIndex) {
            amount /= 1024.0
            unit++
        }
        return "${number.format(amount)} ${UNITS[unit]}"
    }

    fun speed(bytesPerSecond: Long): String = "${size(bytesPerSecond)}/s"

    fun percent(value: Int): String = percentage.format(value / 100.0)

    private companion object {
        val UNITS = arrayOf("B", "KiB", "MiB", "GiB", "TiB", "PiB", "EiB")
    }
}
