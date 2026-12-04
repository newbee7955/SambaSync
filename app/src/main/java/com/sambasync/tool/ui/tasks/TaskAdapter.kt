package com.sambasync.tool.ui.tasks

import android.content.Context
import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.annotation.ColorRes
import androidx.annotation.DrawableRes
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.widget.TextViewCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.sambasync.tool.R
import com.sambasync.tool.data.model.SyncDirection
import com.sambasync.tool.data.model.SyncLogStatus
import com.sambasync.tool.data.model.TriggerMode
import com.sambasync.tool.databinding.ItemSyncTaskBinding
import com.sambasync.tool.ui.common.formatWhen
import com.sambasync.tool.ui.monitor.icon
import com.sambasync.tool.ui.monitor.statusLabel

class TaskAdapter(
    private val action: (TaskCard) -> Unit,
    private val menu: (TaskCard, View) -> Unit
) : ListAdapter<TaskCard, TaskAdapter.Holder>(object : DiffUtil.ItemCallback<TaskCard>() {
    override fun areItemsTheSame(a: TaskCard, b: TaskCard) = a.task.taskId == b.task.taskId
    override fun areContentsTheSame(a: TaskCard, b: TaskCard) = a == b
}) {
    class Holder(val binding: ItemSyncTaskBinding) : RecyclerView.ViewHolder(binding.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val binding = ItemSyncTaskBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        ViewCompat.setAccessibilityHeading(binding.tvTaskName, true)
        ViewCompat.setScreenReaderFocusable(binding.firstEndpoint, true)
        ViewCompat.setScreenReaderFocusable(binding.secondEndpoint, true)
        return Holder(binding)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val item = getItem(position)
        val task = item.task
        val context = holder.itemView.context
        with(holder.binding) {
            tvTaskName.text = task.taskName
            val direction = when (task.syncDirection) {
                SyncDirection.LOCAL_TO_REMOTE -> R.string.direction_backup
                SyncDirection.REMOTE_TO_LOCAL -> R.string.direction_download
                SyncDirection.BIDIRECTIONAL -> R.string.direction_both
            }
            val trigger = if (task.triggerMode == TriggerMode.MANUAL) R.string.manual_label else R.string.scheduled_label
            tvDirection.text = context.getString(
                R.string.task_home_direction_schedule, context.getString(direction), context.getString(trigger)
            )

            val phone = Endpoint(R.drawable.task_home_phone, context.getString(R.string.local_folder_label),
                task.localFolderPath.ifBlank { context.getString(R.string.no_phone) })
            val nasLabel = item.account?.userAlias?.takeIf { it.isNotBlank() }
                ?.let { context.getString(R.string.task_home_nas_alias, it) } ?: context.getString(R.string.task_home_nas)
            val nas = Endpoint(R.drawable.task_home_nas, nasLabel,
                task.remoteFolderPath.ifBlank { context.getString(R.string.no_nas) })
            val (first, second) = if (task.syncDirection == SyncDirection.REMOTE_TO_LOCAL) nas to phone else phone to nas
            firstIcon.setImageResource(first.icon)
            firstLabel.text = first.label
            firstPath.text = first.path
            secondIcon.setImageResource(second.icon)
            secondLabel.text = second.label
            secondPath.text = second.path

            val status = item.status(context)
            tvStatus.text = status.text
            val statusColor = ContextCompat.getColor(context, status.color)
            tvStatus.setTextColor(statusColor)
            tvStatus.setCompoundDrawablesRelativeWithIntrinsicBounds(status.icon, 0, 0, 0)
            TextViewCompat.setCompoundDrawableTintList(tvStatus, ColorStateList.valueOf(statusColor))
            tvLastSync.text = context.getString(R.string.task_home_last_success, formatWhen(task.lastSuccessfulSyncAt))

            primary.text = item.action
            primary.contentDescription = context.getString(R.string.task_home_primary_label, task.taskName, item.action)
            primary.setOnClickListener { action(item) }
            btnMenu.contentDescription = context.getString(R.string.task_home_menu_label, task.taskName)
            btnMenu.setOnClickListener { menu(item, it) }
        }
    }

    private data class Endpoint(@DrawableRes val icon: Int, val label: String, val path: String)
    private data class Status(val text: String, @DrawableRes val icon: Int, @ColorRes val color: Int)

    private fun TaskCard.status(context: Context): Status {
        fun warning(message: Int) =
            Status(context.getString(message), R.drawable.ic_workflow_attention, R.color.ui_warning)

        return when {
            !task.isEnabled -> Status(context.getString(R.string.task_home_stopped), R.drawable.ic_workflow_stop, R.color.ui_text_muted)
            account?.isEnabled != true -> warning(R.string.task_home_disconnected)
            !granted -> warning(R.string.task_home_lost_grant)
            scheduleNeedsRetry -> warning(R.string.task_home_schedule_pending)
            waiting != null -> Status(waiting, R.drawable.ic_workflow_clock, R.color.ui_warning)
            log != null -> {
                val color = when (log.status) {
                    SyncLogStatus.SUCCESS -> R.color.ui_success
                    SyncLogStatus.FAILED -> R.color.ui_danger
                    SyncLogStatus.PARTIAL_SUCCESS, SyncLogStatus.WAITING -> R.color.ui_warning
                    SyncLogStatus.CANCELLED -> R.color.ui_text_muted
                    SyncLogStatus.STARTED, SyncLogStatus.RUNNING -> R.color.ui_accent
                }
                val label = log.status.statusLabel()
                val detail = log.detailMessage?.takeIf { active && it.isNotBlank() && it != label }
                Status(listOfNotNull(label, detail).joinToString(" · "), log.status.icon(), color)
            }
            else -> Status(context.getString(R.string.task_home_first_preview), R.drawable.ic_workflow_clock, R.color.ui_text_muted)
        }
    }
}
