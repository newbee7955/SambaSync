package com.sambasync.tool.core.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TransferSpeedMeterTest {
    @Test fun cumulativeWritesAcrossSamplesUseElapsedTimeAndARecentWindow() {
        val meter = TransferSpeedMeter()
        assertNull(meter.sample(0, 0, false))
        assertEquals(1_000L, meter.sample(1_000, 1_000, true))
        assertEquals(1_500L, meter.sample(2_000, 3_000, true))
        assertEquals(1_000L, meter.sample(3_000, 3_000, true))
        assertEquals(666L, meter.sample(4_000, 3_000, true))
        assertEquals(0L, meter.sample(5_000, 3_000, true))
    }

    @Test fun verificationAndRestartNeverReuseThePreviousSpeed() {
        val meter = TransferSpeedMeter()
        meter.sample(0, 0, false)
        assertEquals(8_000L, meter.sample(1_000, 8_000, true))
        assertNull(meter.sample(2_000, 8_000, false))
        assertNull(meter.sample(22_000, 8_000, false))
        assertEquals(1_024L, meter.sample(23_000, 9_024, true))
        // The retry starts with a new counter. A verified prefix isn't a write.
        assertNull(meter.sample(24_000, 0, true))
        assertEquals(16L, meter.sample(25_000, 16, true))
    }

    @Test fun anUnusableTimeIntervalNeverProducesAFabricatedRate() {
        val meter = TransferSpeedMeter()
        assertNull(meter.sample(40_000, 8, true))
        assertNull(meter.sample(40_000, 9, true))
        assertNull(meter.sample(40_200, 9, true))
        assertEquals(10L, meter.sample(41_000, 19, true))
        assertNull(meter.sample(40_000, 20, true))
        assertNull(meter.sample(80_000, 30, true))
    }

    @Test fun smallDeltasInAVeryLargeTotalKeepTheirPrecision() {
        val meter = TransferSpeedMeter()
        meter.sample(5_000, Long.MAX_VALUE - 19, false)
        assertEquals(19L, meter.sample(6_000, Long.MAX_VALUE, true))
    }
}
