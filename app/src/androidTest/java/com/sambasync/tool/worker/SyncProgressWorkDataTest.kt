package com.sambasync.tool.worker

import androidx.work.Data
import androidx.work.WorkInfo
import com.sambasync.tool.core.sync.*
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test

class SyncProgressWorkDataTest {
    private val frame = RunTransferFrame(SyncTransferPhase.TRANSFERRING, "picture.jpg", 20, 80, 40, 120, 1, 2, 13)
    private val live = LiveSyncProgress(frame, 345)
    private fun info(data: Data, attempt: Int = 1, state: WorkInfo.State = WorkInfo.State.RUNNING) =
        WorkInfo(id = UUID.randomUUID(), state = state, tags = emptySet(), progress = data, runAttemptCount = attempt)

    @Test fun readsOnlyTheClaimedGenerationAndRunningAttempt() {
        val data = live.toWorkData("run-test", 3, 0, 1_000L, "同步")
        assertEquals(live, info(data).liveSyncProgress("run-test", 3, 1_200))
        assertNull(info(data).liveSyncProgress("other", 3, 1_200))
        assertNull(info(data).liveSyncProgress("run-test", 4, 1_200))
        assertNull(info(data, attempt = 2).liveSyncProgress("run-test", 3, 1_200))
        assertNull(info(data, state = WorkInfo.State.SUCCEEDED).liveSyncProgress("run-test", 3, 1_200))
        assertNull(info(Data.EMPTY).liveSyncProgress("run-test", 3, 1_200))
    }

    @Test fun anOldSampleOrARebootDoesNotShowAnOldTransferRate() {
        val data = live.toWorkData("run-test", 3, 0, 1_000L, "同步")
        assertNull(info(data).liveSyncProgress("run-test", 3, 900))
        assertNull(info(data).liveSyncProgress("run-test", 3, 12_000)?.bytesPerSecond)
        assertEquals(0L, info(live.copy(bytesPerSecond = 0).toWorkData("run-test", 3, 0, 1_000L, "同步"))
            .liveSyncProgress("run-test", 3, 1_200)?.bytesPerSecond)
    }

    @Test fun verificationAndUnknownSizeSurviveRoundTripWithoutAFalseRateOrPercent() {
        val noSize = frame.copy(phase = SyncTransferPhase.VERIFYING, fileTotalBytes = null, totalBytes = null)
        val data = LiveSyncProgress(noSize, 9).toWorkData("run-test", 3, 0, 1_000L, "校验")
        val parsed = requireNotNull(info(data).liveSyncProgress("run-test", 3, 1_200))
        assertEquals(noSize, parsed.frame)
        assertNull(parsed.bytesPerSecond)
        assertNull(parsed.frame.overallPercent)
        assertEquals(-1, data.getInt(SyncWorker.KEY_PROGRESS, -2))
    }

    @Test fun fileNameIsBoundedAndCannotLeakParentDirectoriesOrControlCharacters() {
        val path = "share/private/" + "a".repeat(3000) + "\n.jpg"
        val data = live.copy(frame = frame.copy(fileName = path)).toWorkData("run-test", 3, 0, 1_000L, "同步")
        val name = requireNotNull(info(data).liveSyncProgress("run-test", 3, 1_200)?.frame?.fileName)
        assertTrue(name.length <= 160)
        assertFalse(name.contains("private") || name.contains('\n'))
    }
}
