package com.sambasync.tool.ui.common

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

class TransferUnitsTest {
    private val units = TransferUnits(Locale.US)

    @Test fun sizesAndSpeedsUseTheSameBinaryUnitsIncludingSmallTransfers() {
        assertEquals("0 B/s", units.speed(0))
        assertEquals("512 B/s", units.speed(512))
        assertEquals("1023 B", units.size(1023))
        assertEquals("1 KiB", units.size(1024))
        assertEquals("1.5 KiB/s", units.speed(1536))
        assertEquals("2.5 MiB/s", units.speed(2_621_440))
        assertEquals("4 GiB", units.size(4L shl 30))
        assertEquals("8 EiB", units.size(Long.MAX_VALUE))
    }

    @Test fun decimalSeparatorAndPercentFollowTheDisplayLocale() {
        val german = TransferUnits(Locale.GERMANY)
        assertEquals("1,5 MiB/s", german.speed(1_572_864))
        assertEquals("37%", units.percent(37))
        assertEquals(java.text.NumberFormat.getPercentInstance(Locale.GERMANY).format(0.37), german.percent(37))
    }
}
