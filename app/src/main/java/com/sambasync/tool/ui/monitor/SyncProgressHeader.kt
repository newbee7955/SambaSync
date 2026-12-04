package com.sambasync.tool.ui.monitor

import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.isVisible
import com.sambasync.tool.R
import com.sambasync.tool.core.sync.LiveSyncProgress
import com.sambasync.tool.core.sync.RunTransferFrame
import com.sambasync.tool.core.sync.SyncTransferPhase
import com.sambasync.tool.data.model.SyncLog
import com.sambasync.tool.data.model.SyncLogStatus
import com.sambasync.tool.databinding.HistoryDetailHeaderBinding
import com.sambasync.tool.ui.common.TransferUnits
import com.sambasync.tool.ui.common.phaseText
import com.sambasync.tool.ui.common.speedText

/** Updates the existing header views. Nothing on this path touches the file list or its adapter. */
internal class SyncProgressHeader(private val b: HistoryDetailHeaderBinding) {
    private val context = b.root.context
    private val units = TransferUnits(context.resources.configuration.locales[0])

    init {
        ViewCompat.setScreenReaderFocusable(b.overallHeading, true)
        ViewCompat.setAccessibilityHeading(b.overallHeading, true)
    }

    fun show(run: SyncLog?, live: LiveSyncProgress?) {
        b.transferPanel.isVisible = run?.status == SyncLogStatus.RUNNING
        if (run == null || run.status != SyncLogStatus.RUNNING) {
            b.currentFileName.value(null)
            b.currentFileBytes.value(null)
            b.fileProgress.isVisible = false
            b.transferSpeed.value(null)
            b.transferPhase.value(null)
            return
        }
        val frame = live?.frame ?: RunTransferFrame(
            committedBytes = run.transferredBytes, totalBytes = run.totalBytes.takeIf { it > 0L }
        )
        val percent = frame.overallPercent?.let(units::percent)
        b.overallPercent.value(percent)
        val heading = percent?.let { context.getString(R.string.transfer_overall_percentage, it) }
            ?: context.getString(R.string.transfer_overall)
        if (b.overallHeading.contentDescription != heading) b.overallHeading.contentDescription = heading
        b.progress.meter(frame.overallPercent, frame.totalBytes != 0L)
        val bytes = when (val total = frame.totalBytes) {
            null -> if (frame.overallBytes == 0L && (live == null || frame.phase == SyncTransferPhase.PREPARING)) {
                context.getString(if (live == null) R.string.transfer_total_pending else R.string.transfer_counting)
            } else {
                context.getString(if (live == null) R.string.transfer_committed_unknown else R.string.transfer_bytes_unknown,
                    units.size(frame.overallBytes))
            }
            0L -> context.getString(R.string.transfer_no_bytes)
            else -> context.getString(if (live == null) R.string.transfer_bytes_committed else R.string.transfer_bytes,
                units.size(frame.overallBytes), units.size(total))
        }
        val files = frame.takeIf { it.totalFiles > 0 }?.let {
            context.getString(R.string.transfer_files_processed, it.finishedFiles, it.totalFiles)
        }
        b.overallBytes.value(if (files != null) context.getString(R.string.transfer_parts, bytes, files) else bytes)

        val fileHasMeter = live != null && (frame.phase == SyncTransferPhase.TRANSFERRING || frame.phase == SyncTransferPhase.VERIFYING)
        val name = frame.fileName?.let { context.getString(R.string.transfer_current_file, it) }
            ?: context.getString(R.string.transfer_current_unnamed).takeIf { fileHasMeter }
        b.currentFileName.value(name)
        b.fileProgress.meter(frame.filePercent, fileHasMeter && frame.fileTotalBytes != 0L)
        b.currentFileBytes.value(when {
            fileHasMeter -> fileBytes(frame)
            name != null && frame.phase == SyncTransferPhase.PREPARING -> frame.fileTotalBytes?.let {
                context.getString(R.string.transfer_file_expected, units.size(it))
            }
            else -> null
        })
        b.transferSpeed.value(live?.speedText(context, units)?.let { context.getString(R.string.transfer_rate, it) })
        b.transferPhase.value(live?.phaseText(context) ?: context.getString(R.string.transfer_awaiting_update))
    }

    private fun fileBytes(frame: RunTransferFrame): String {
        val done = units.size(frame.fileBytes)
        val total = frame.fileTotalBytes?.let(units::size) ?: return context.getString(R.string.transfer_file_size_unknown, done)
        val percent = frame.filePercent?.let(units::percent) ?: return context.getString(R.string.transfer_file_sizes, done, total)
        return context.getString(R.string.transfer_file_fraction, done, total, percent)
    }

    private fun ProgressBar.meter(percent: Int?, visible: Boolean) {
        isVisible = visible
        if (!visible) return
        if (isIndeterminate != (percent == null)) isIndeterminate = percent == null
        if (percent != null && progress != percent) progress = percent
    }

    private fun TextView.value(value: String?) {
        if (text.toString() != value.orEmpty()) text = value.orEmpty()
        isVisible = value != null
    }
}
