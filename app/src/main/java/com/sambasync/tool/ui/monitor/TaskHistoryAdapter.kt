package com.sambasync.tool.ui.monitor

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.sambasync.tool.databinding.ItemTaskHistoryBinding
import com.sambasync.tool.data.model.SyncTask
import com.sambasync.tool.data.model.SyncStatus
import java.text.SimpleDateFormat
import java.util.*

/**
 * 任务历史记录适配器
 */
class TaskHistoryAdapter(
    private val onItemClick: (SyncTask) -> Unit = {}
) : ListAdapter<SyncTask, TaskHistoryAdapter.ViewHolder>(DiffCallback()) {

    private val dateFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemTaskHistoryBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return ViewHolder(binding, dateFormat, onItemClick)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    class ViewHolder(
        private val binding: ItemTaskHistoryBinding,
        private val dateFormat: SimpleDateFormat,
        private val onItemClick: (SyncTask) -> Unit
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(task: SyncTask) {
            binding.apply {
                tvTaskName.text = task.taskName
                tvLastSync.text = task.lastSyncTime?.let {
                    "最后同步: ${dateFormat.format(Date(it))}"
                } ?: "未同步"

                // 设置状态
                val statusText = when (task.lastSyncStatus) {
                    SyncStatus.SUCCESS -> "成功"
                    SyncStatus.FAILED -> "失败"
                    SyncStatus.RUNNING -> "运行中"
                    SyncStatus.PENDING -> "等待中"
                    SyncStatus.PARTIAL_SUCCESS -> "部分成功"
                    SyncStatus.CANCELLED -> "已取消"
                    SyncStatus.WAITING_FOR_CONFLICT_RESOLUTION -> "待处理冲突"
                    else -> "未知"
                }
                tvStatus.text = statusText

                // 设置状态颜色
                val statusColor = when (task.lastSyncStatus) {
                    SyncStatus.SUCCESS -> android.graphics.Color.parseColor("#4CAF50")
                    SyncStatus.FAILED -> android.graphics.Color.parseColor("#F44336")
                    SyncStatus.RUNNING -> android.graphics.Color.parseColor("#2196F3")
                    SyncStatus.CANCELLED -> android.graphics.Color.parseColor("#FF9800")
                    SyncStatus.WAITING_FOR_CONFLICT_RESOLUTION -> android.graphics.Color.parseColor("#FF9800")
                    else -> android.graphics.Color.parseColor("#9E9E9E")
                }
                tvStatus.setTextColor(statusColor)

                // 显示同步方向
                tvSyncDirection.text = "方向: ${task.syncDirection.name}"
                
                // 设置点击事件
                root.setOnClickListener {
                    onItemClick(task)
                }
            }
        }
    }

    private class DiffCallback : DiffUtil.ItemCallback<SyncTask>() {
        override fun areItemsTheSame(oldItem: SyncTask, newItem: SyncTask): Boolean {
            return oldItem.taskId == newItem.taskId
        }

        override fun areContentsTheSame(oldItem: SyncTask, newItem: SyncTask): Boolean {
            return oldItem == newItem
        }
    }
}
