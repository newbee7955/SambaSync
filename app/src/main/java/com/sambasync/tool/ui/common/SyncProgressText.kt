package com.sambasync.tool.ui.common

import android.content.Context
import com.sambasync.tool.R
import com.sambasync.tool.core.sync.LiveSyncProgress
import com.sambasync.tool.core.sync.SyncTransferPhase

internal fun LiveSyncProgress.phaseText(context: Context): String = context.getString(when (frame.phase) {
    SyncTransferPhase.PREPARING -> if (frame.fileName == null) R.string.transfer_preparing else R.string.transfer_preparing_file
    SyncTransferPhase.TRANSFERRING -> if (bytesPerSecond == 0L) R.string.transfer_stalled else R.string.transfer_copying
    SyncTransferPhase.VERIFYING -> R.string.transfer_verifying
    SyncTransferPhase.PROCESSING -> R.string.transfer_processing
})

internal fun LiveSyncProgress.speedText(context: Context, units: TransferUnits): String? {
    if (frame.phase != SyncTransferPhase.TRANSFERRING) return null
    return bytesPerSecond?.takeIf { it >= 0 }?.let(units::speed) ?: context.getString(R.string.transfer_measuring)
}

/** Foreground notifications can appear on a lock screen. Only the stage and numeric metrics belong here. */
fun LiveSyncProgress.notificationText(context: Context): String {
    val units = TransferUnits(context.resources.configuration.locales[0])
    val percentage = frame.overallPercent?.let(units::percent)
        ?: frame.filePercent?.takeIf { frame.phase == SyncTransferPhase.TRANSFERRING }?.let {
            context.getString(R.string.transfer_file_percentage, units.percent(it))
        }
    return listOfNotNull(phaseText(context), percentage, speedText(context, units)).reduce { left, right ->
        context.getString(R.string.transfer_parts, left, right)
    }
}
