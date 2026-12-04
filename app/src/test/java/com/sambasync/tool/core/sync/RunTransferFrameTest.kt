package com.sambasync.tool.core.sync

import com.sambasync.tool.core.storage.appendVerifiedContent
import com.sambasync.tool.core.storage.sha256
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream

class RunTransferFrameTest {
    @Test fun largeFileContributesItsBytesBeforeItIsCommitted() = runBlocking {
        val frames = mutableListOf<RunTransferFrame>()
        val tracker = RunTransferTracker(RunTransferFrame(totalBytes = 1_000, totalFiles = 3), frames::add)
        tracker.beginFile("private/album\\movie.mp4", "UPLOAD", 900)
        tracker.startingAt(0)
        tracker.copied(450)
        assertEquals("movie.mp4", frames.last().fileName)
        assertEquals(50, frames.last().filePercent)
        assertEquals(45, frames.last().overallPercent)
        assertEquals(450L, frames.last().overallBytes)
        assertEquals(0, frames.last().finishedFiles)
        tracker.copied(450)
        tracker.copied(400) // repeated or stale cumulative positions cannot create bytes
        tracker.copied(900)
        tracker.verifying()
        assertEquals(SyncTransferPhase.VERIFYING, frames.last().phase)
        assertEquals(0L, frames.last().committedBytes)
        assertEquals(900L, frames.last().copiedThisAttempt)
        tracker.endFile("DONE")
        assertEquals(900L, frames.last().overallBytes)
        assertEquals(900L, frames.last().committedBytes)
        assertEquals(1, frames.last().finishedFiles)
        assertNull(frames.last().fileName)
    }

    @Test fun verifiedSafPrefixOnlyCreditsTheBytesActuallyAppendedInThisAttempt() = runBlocking {
        val source = ByteArray(180_007) { (it % 97).toByte() }
        val offset = 110_000
        val output = ByteArrayOutputStream().apply { write(source, 0, offset) }
        val frames = mutableListOf<RunTransferFrame>()
        val tracker = RunTransferTracker(RunTransferFrame(committedBytes = 5, totalBytes = 180_012,
            finishedFiles = 1, totalFiles = 2), frames::add)
        tracker.beginFile("incoming/video.bin", "DOWNLOAD", source.size.toLong())
        appendVerifiedContent(source.inputStream(), source.inputStream(0, offset), offset.toLong(), output,
            source.size.toLong(), sha256(source.inputStream()), tracker)
        assertArrayEquals(source, output.toByteArray())
        val prefix = frames.first { it.fileBytes == offset.toLong() }
        assertEquals(0L, prefix.copiedThisAttempt)
        assertEquals(110_005L, prefix.overallBytes)
        val end = frames.last()
        assertEquals(70_007L, end.copiedThisAttempt)
        assertEquals(100, end.filePercent)
        assertEquals(99, end.overallPercent)
        assertEquals(SyncTransferPhase.VERIFYING, end.phase)
        assertEquals(5L, end.committedBytes)
    }

    @Test fun skippedDeletedFailedAndReconciledItemsDoNotManufactureTransferBytes() = runBlocking {
        val frames = mutableListOf<RunTransferFrame>()
        val tracker = RunTransferTracker(RunTransferFrame(committedBytes = 10, totalBytes = 100,
            finishedFiles = 1, totalFiles = 6), frames::add)
        for ((action, state) in listOf("SKIP" to "SKIPPED", "DELETE_REMOTE" to "DONE")) {
            tracker.beginFile("some/path", action, 5_000)
            assertEquals(SyncTransferPhase.PROCESSING, frames.last().phase)
            assertNull(frames.last().filePercent)
            tracker.copied(5_000)
            tracker.endFile(state)
        }
        tracker.beginFile("transfer", "KEEP_BOTH", 90)
        tracker.startingAt(0)
        tracker.copied(12)
        tracker.endFile(null) // deferred, no persisted outcome
        assertEquals(3, frames.last().finishedFiles)
        assertEquals(10L, frames.last().overallBytes)
        tracker.beginFile("failed-before-copy", "UPLOAD", 0)
        tracker.endFile("FAILED")
        tracker.beginFile("transfer", "KEEP_BOTH", 90)
        tracker.verifying() // recovered durable receipt, no fresh writes
        tracker.endFile("DONE")
        assertEquals(100L, frames.last().committedBytes)
        assertEquals(5, frames.last().finishedFiles)
        assertEquals(12L, frames.last().copiedThisAttempt)
        assertTrue(frames.zipWithNext().all { (a, b) -> b.copiedThisAttempt >= a.copiedThisAttempt })
        assertTrue(frames.all { it.overallPercent != 100 })
    }

    @Test fun unknownAndZeroTotalsStayIndeterminateAndLargeValuesCannotOverflow() {
        assertNull(RunTransferFrame().overallPercent)
        assertNull(RunTransferFrame(fileTotalBytes = 0, totalBytes = 0).overallPercent)
        assertNull(RunTransferFrame(fileTotalBytes = 0).filePercent)
        val huge = RunTransferFrame(phase = SyncTransferPhase.VERIFYING, fileBytes = 30, fileTotalBytes = 30,
            committedBytes = Long.MAX_VALUE - 10, totalBytes = Long.MAX_VALUE)
        assertEquals(Long.MAX_VALUE, huge.overallBytes)
        assertEquals(99, huge.overallPercent)
        assertEquals(100, huge.filePercent)
        assertEquals(7L, huge.copy(totalBytes = 7).overallBytes)
    }

    @Test fun progressFileNamesHideParentFoldersAndUnsafeDisplayCharacters() = runBlocking {
        val frames = mutableListOf<RunTransferFrame>()
        val tracker = RunTransferTracker(RunTransferFrame(), frames::add)
        tracker.beginFile("private/账户\\n\n\u202Et" + "x".repeat(500), "UPLOAD", 1)
        val name = frames.single().fileName!!
        assertTrue(name.length <= 160)
        assertFalse(name.contains("private") || name.contains("账户") || name.contains('\n') || name.contains('\u202E'))
    }
}
