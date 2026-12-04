package com.sambasync.tool.core.sync

import com.sambasync.tool.data.model.*
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Test

class ScheduleTimeTest {
    @Test fun scheduleClamps31stToFebruaryEnd() {
        val now = ZonedDateTime.parse("2026-01-31T12:00+08:00[Asia/Shanghai]")
        val next = ScheduleManager.nextOccurrence(ScheduleConfig(ScheduleFrequency.MONTHLY,"10:00",monthDay=31),now)
        assertEquals("2026-02-28T10:00",next.toLocalDateTime().toString())
    }
    @Test fun missingHourMovesForwardAndRepeatedHourTriggersOnce() {
        val spring = ZonedDateTime.parse("2026-03-08T00:00-05:00[America/New_York]")
        assertEquals(3, ScheduleManager.nextOccurrence(ScheduleConfig(ScheduleFrequency.DAILY,"02:30"),spring).hour)
        val fall = ZonedDateTime.parse("2026-11-01T01:40-04:00[America/New_York]")
        assertEquals(2, ScheduleManager.nextOccurrence(ScheduleConfig(ScheduleFrequency.DAILY,"01:30"),fall).dayOfMonth)
    }
}
