package com.sambasync.tool.ui.monitor

import android.content.Context
import android.content.res.ColorStateList
import android.text.format.Formatter
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.sambasync.tool.R
import com.sambasync.tool.data.local.dao.HistoryRun
import com.sambasync.tool.data.model.SyncDirection
import com.sambasync.tool.data.model.SyncLog
import com.sambasync.tool.data.model.SyncLogStatus
import com.sambasync.tool.databinding.ItemTaskHistoryBinding
import com.sambasync.tool.ui.common.TransferUnits
import com.sambasync.tool.ui.common.formatWhen
import com.sambasync.tool.ui.common.label

fun SyncLogStatus.statusLabel() = when (this) {
    SyncLogStatus.STARTED -> "排队中"
    SyncLogStatus.WAITING -> "等待处理"
    SyncLogStatus.RUNNING -> "运行中"
    SyncLogStatus.SUCCESS -> "已完成"
    SyncLogStatus.FAILED -> "失败"
    SyncLogStatus.PARTIAL_SUCCESS -> "部分成功"
    SyncLogStatus.CANCELLED -> "已取消"
}

internal fun SyncLogStatus?.icon(): Int = when (this) {
    SyncLogStatus.SUCCESS -> R.drawable.ic_workflow_ok
    SyncLogStatus.FAILED, SyncLogStatus.PARTIAL_SUCCESS, SyncLogStatus.WAITING -> R.drawable.ic_workflow_attention
    SyncLogStatus.CANCELLED -> R.drawable.ic_workflow_stop
    else -> R.drawable.ic_workflow_clock
}

internal val SyncLogStatus.active: Boolean
    get() = this == SyncLogStatus.STARTED || this == SyncLogStatus.RUNNING

internal fun SyncLogStatus.color() = when (this) {
    SyncLogStatus.SUCCESS -> R.color.ui_success
    SyncLogStatus.FAILED -> R.color.ui_danger
    SyncLogStatus.PARTIAL_SUCCESS, SyncLogStatus.WAITING -> R.color.ui_warning
    SyncLogStatus.CANCELLED -> R.color.ui_text_muted
    SyncLogStatus.STARTED, SyncLogStatus.RUNNING -> R.color.ui_accent
}

internal fun TextView.showRunStatus(status: SyncLogStatus, label: String = status.statusLabel()) {
    val color = ContextCompat.getColor(context, status.color())
    if (text.toString() == label && currentTextColor == color && compoundDrawablesRelative[0] != null) return
    if (text.toString() != label) text = label
    setTextColor(color)
    setCompoundDrawablesRelativeWithIntrinsicBounds(status.icon(), 0, 0, 0)
    compoundDrawableTintList = ColorStateList.valueOf(color)
}

internal fun SyncLog.counts(context: Context): String = context.getString(
    R.string.history_counts, successFiles, failedFiles, skippedFiles, conflictCount
)

internal fun SyncLog.committed(context: Context): String {
    val units = TransferUnits(context.resources.configuration.locales[0])
    val submitted = context.getString(R.string.history_committed, units.size(transferredBytes), transferredBytes)
    if (status.active || status == SyncLogStatus.WAITING || totalBytes <= 0) return submitted
    val planned = context.getString(R.string.transfer_planned_size, units.size(totalBytes))
    return context.getString(R.string.transfer_parts, submitted, planned)
}

internal fun SyncLog.routeLabel() = routeLabel(userAlias, syncDirection)
private fun routeLabel(userAlias: String, syncDirection: String): String = listOfNotNull(
    userAlias.takeIf { it.isNotBlank() },
    SyncDirection.values().firstOrNull { it.name == syncDirection }?.label()
).joinToString(" · ")

class TaskHistoryAdapter(private val open: (String) -> Unit) :
    ListAdapter<HistoryRun, TaskHistoryAdapter.Holder>(object : DiffUtil.ItemCallback<HistoryRun>() {
        override fun areItemsTheSame(oldItem: HistoryRun, newItem: HistoryRun) = oldItem.logId == newItem.logId
        override fun areContentsTheSame(oldItem: HistoryRun, newItem: HistoryRun) = oldItem == newItem
    }) {
    class Holder(val binding: ItemTaskHistoryBinding) : RecyclerView.ViewHolder(binding.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        Holder(ItemTaskHistoryBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val log = getItem(position)
        with(holder.binding) {
            val context = root.context
            val phase = log.detailMessage?.takeIf { (log.status.active || log.status == SyncLogStatus.WAITING) && it.isNotBlank() }
            state.showRunStatus(log.status, listOfNotNull(log.status.statusLabel(), phase).distinct().joinToString(" · "))
            title.text = log.taskName
            time.text = listOfNotNull(formatWhen(log.startTime), routeLabel(log.userAlias, log.syncDirection).takeIf { it.isNotBlank() }).joinToString(" · ")
            counts.text = context.getString(R.string.history_counts, log.successFiles, log.failedFiles, log.skippedFiles, log.conflictCount)
            val size = Formatter.formatFileSize(context, log.transferredBytes)
            transferred.text = context.getString(R.string.history_size_short, size)
            val bytes = context.getString(R.string.history_committed, size, log.transferredBytes)
            root.contentDescription = "${title.text}，${state.text}，${time.text}，${counts.text}，$bytes，查看运行明细"
            root.setOnClickListener { open(log.logId) }
        }
    }
}
