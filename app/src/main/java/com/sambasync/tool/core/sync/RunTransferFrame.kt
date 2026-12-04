package com.sambasync.tool.core.sync

import com.sambasync.tool.core.storage.CopyProgress
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.math.BigInteger

enum class SyncTransferPhase { PREPARING, TRANSFERRING, VERIFYING, PROCESSING }

/** A live observation. Only committedBytes and finishedFiles represent settled Room outcomes. */
data class RunTransferFrame(
    val phase: SyncTransferPhase = SyncTransferPhase.PREPARING,
    val fileName: String? = null,
    val fileBytes: Long = 0,
    val fileTotalBytes: Long? = null,
    val committedBytes: Long = 0,
    val totalBytes: Long? = null,
    val finishedFiles: Int = 0,
    val totalFiles: Int = 0,
    val copiedThisAttempt: Long = 0,
) {
    val overallBytes: Long get() {
        val bytes = addBytes(committedBytes, fileBytes)
        return totalBytes?.takeIf { it >= 0 }?.let { bytes.coerceAtMost(it) } ?: bytes
    }
    // Terminal status belongs to Room. Full payloads may still be undergoing verification or publication.
    val overallPercent: Int? get() = percent(overallBytes, totalBytes)?.coerceAtMost(99)
    val filePercent: Int? get() = percent(fileBytes, fileTotalBytes)
}

private fun percent(done: Long, total: Long?): Int? {
    if (total == null || total <= 0) return null
    if (done >= total) return 100
    if (done <= 0) return 0
    return if (done <= Long.MAX_VALUE / 100) (done * 100 / total).toInt()
    else BigInteger.valueOf(done).multiply(BigInteger.valueOf(100)).divide(BigInteger.valueOf(total)).toInt()
}

private fun addBytes(left: Long, right: Long): Long {
    val base = left.coerceAtLeast(0)
    return base + right.coerceIn(0, Long.MAX_VALUE - base)
}

internal fun progressFileName(path: String): String? = path.substringAfterLast('/').substringAfterLast('\\')
    .filterNot { it.isISOControl() || it.category == CharCategory.FORMAT ||
        it.category == CharCategory.LINE_SEPARATOR || it.category == CharCategory.PARAGRAPH_SEPARATOR }
    .trim().take(160).trimEnd { it.isHighSurrogate() }.ifBlank { null }

/** One instance per execution attempt. Store callbacks for each file run sequentially. */
internal class RunTransferTracker(
    private var frame: RunTransferFrame,
    private val emit: suspend (RunTransferFrame) -> Unit,
) : CopyProgress {
    private var transfer = false

    suspend fun beginFile(path: String, action: String, size: Long) {
        transfer = action == "UPLOAD" || action == "DOWNLOAD" || action == "KEEP_BOTH"
        publish(frame.copy(phase = if (transfer) SyncTransferPhase.PREPARING else SyncTransferPhase.PROCESSING,
            fileName = progressFileName(path), fileBytes = 0, fileTotalBytes = size.takeIf { transfer && it >= 0 }))
    }

    override suspend fun startingAt(verifiedOffset: Long) {
        if (!transfer) return
        val position = boundedPosition(verifiedOffset)
        val phase = if (position == frame.fileTotalBytes) SyncTransferPhase.VERIFYING else SyncTransferPhase.TRANSFERRING
        publish(frame.copy(phase = phase, fileBytes = position))
    }

    override suspend fun copied(position: Long) {
        if (!transfer) return
        val next = boundedPosition(position)
        val delta = next - frame.fileBytes
        if (delta == 0L) return
        publish(frame.copy(phase = SyncTransferPhase.TRANSFERRING, fileBytes = next,
            copiedThisAttempt = addBytes(frame.copiedThisAttempt, delta)))
    }

    override suspend fun verifying() {
        if (transfer) publish(frame.copy(phase = SyncTransferPhase.VERIFYING))
    }

    /** Called after the file outcome transaction returns. A retry has no settled outcome. */
    suspend fun endFile(recordedState: String?) {
        val credit = if (recordedState == "DONE" && transfer) frame.fileTotalBytes ?: 0L else 0L
        val finished = recordedState == "DONE" || recordedState == "SKIPPED" || recordedState == "FAILED"
        transfer = false
        publish(frame.copy(phase = SyncTransferPhase.PROCESSING, fileName = null, fileBytes = 0,
            fileTotalBytes = null, committedBytes = addBytes(frame.committedBytes, credit),
            finishedFiles = frame.finishedFiles + if (finished) 1 else 0))
    }

    private fun boundedPosition(position: Long) =
        position.coerceIn(frame.fileBytes, frame.fileTotalBytes ?: Long.MAX_VALUE)

    private suspend fun publish(next: RunTransferFrame) {
        if (next == frame) return
        currentCoroutineContext().ensureActive()
        frame = next
        emit(next)
    }
}
