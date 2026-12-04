package com.sambasync.tool.worker

import android.os.SystemClock
import androidx.work.Data
import androidx.work.WorkInfo
import com.sambasync.tool.core.sync.LiveSyncProgress
import com.sambasync.tool.core.sync.RunTransferFrame
import com.sambasync.tool.core.sync.SyncTransferPhase
import com.sambasync.tool.core.sync.progressFileName

// A small replaceable snapshot. The authoritative result and committed receipts stay in Room.
internal fun LiveSyncProgress.toWorkData(runId: String, generation: Int, workerAttempt: Int, elapsed: Long, message: String): Data =
    Data.Builder().apply {
        putString(SyncWorker.KEY_RUN_ID, runId)
        putInt(SyncWorker.KEY_GENERATION, generation)
        putInt(SyncWorker.KEY_PROGRESS, frame.overallPercent ?: -1)
        putString(SyncWorker.KEY_MESSAGE, message)
        // WorkManager increments the running WorkSpec's count after creating WorkerParameters.
        putInt("running_attempt", workerAttempt + 1)
        putLong("elapsed_ms", elapsed)
        putString("phase", frame.phase.name)
        frame.fileName?.let { putString("file_name", progressFileName(it)) }
        putLong("file_bytes", frame.fileBytes)
        putLong("file_total", frame.fileTotalBytes ?: -1L)
        putLong("committed_bytes", frame.committedBytes)
        putLong("planned_bytes", frame.totalBytes ?: -1L)
        putInt("finished_files", frame.finishedFiles)
        putInt("total_files", frame.totalFiles)
        putLong("attempt_bytes", frame.copiedThisAttempt)
        putLong("bytes_per_sec", bytesPerSecond?.takeIf { frame.phase == SyncTransferPhase.TRANSFERRING } ?: -1L)
    }.build()

internal fun WorkInfo.liveSyncProgress(runId: String, generation: Int? = null, nowElapsed: Long = SystemClock.elapsedRealtime()): LiveSyncProgress? {
    if (state != WorkInfo.State.RUNNING || progress.getString(SyncWorker.KEY_RUN_ID) != runId ||
        progress.getInt("running_attempt", -1) != runAttemptCount ||
        generation != null && progress.getInt(SyncWorker.KEY_GENERATION, -1) != generation) return null
    val elapsed = progress.getLong("elapsed_ms", -1L)
    if (elapsed < 0 || nowElapsed < elapsed) return null
    val phaseName = progress.getString("phase")
    val phase = SyncTransferPhase.entries.firstOrNull { it.name == phaseName } ?: return null
    fun size(key: String) = progress.getLong(key, -1L).takeIf { it >= 0 }
    val frame = RunTransferFrame(phase, progress.getString("file_name"), size("file_bytes") ?: 0,
        size("file_total"), size("committed_bytes") ?: 0, size("planned_bytes"),
        progress.getInt("finished_files", 0), progress.getInt("total_files", 0), size("attempt_bytes") ?: 0)
    return LiveSyncProgress(frame, size("bytes_per_sec")?.takeIf {
        phase == SyncTransferPhase.TRANSFERRING && nowElapsed - elapsed <= 5_000L
    })
}
