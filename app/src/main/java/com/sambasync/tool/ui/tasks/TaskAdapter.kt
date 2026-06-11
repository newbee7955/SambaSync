package com.sambasync.tool.ui.tasks

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.sambasync.tool.R
import com.sambasync.tool.data.model.SyncDirection
import com.sambasync.tool.data.model.SyncStatus
import com.sambasync.tool.data.model.SyncTask
import java.text.SimpleDateFormat
import java.util.*

/**
 * 同步任务列表适配器
 */
class TaskAdapter(
    private val onItemClick: (SyncTask) -> Unit,
    private val onMenuClick: (SyncTask, View) -> Unit
) : ListAdapter<SyncTask, TaskAdapter.TaskViewHolder>(TaskDiffCallback()) {
    
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): TaskViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_sync_task, parent, false)
        return TaskViewHolder(view)
    }
    
    override fun onBindViewHolder(holder: TaskViewHolder, position: Int) {
        holder.bind(getItem(position))
    }
    
    inner class TaskViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val tvTaskName: TextView = itemView.findViewById(R.id.tvTaskName)
        private val tvStatus: TextView = itemView.findViewById(R.id.tvStatus)
        private val tvUserAlias: TextView = itemView.findViewById(R.id.tvUserAlias)
        private val tvDirection: TextView = itemView.findViewById(R.id.tvDirection)
        private val tvLastSync: TextView = itemView.findViewById(R.id.tvLastSync)
        private val btnMenu: ImageButton = itemView.findViewById(R.id.btnMenu)
        
        private val dateFormat = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
        
        fun bind(task: SyncTask) {
            tvTaskName.text = task.taskName
            
            // 设置状态
            tvStatus.text = getStatusText(task.lastSyncStatus)
            tvStatus.setBackgroundResource(getStatusBackground(task.lastSyncStatus))
            
            // 设置用户别名（这里只显示用户ID，实际应该查询用户别名）
            tvUserAlias.text = "用户ID: ${task.associatedUserId.take(8)}"
            
            // 设置同步方向
            tvDirection.text = getDirectionText(task.syncDirection)
            
            // 设置最后同步时间
            tvLastSync.text = task.lastSyncTime?.let { time ->
                if (time > 0) {
                    "最后同步: ${dateFormat.format(Date(time))}"
                } else {
                    "未同步"
                }
            } ?: "未同步"
            
            // 设置点击事件
            itemView.setOnClickListener {
                onItemClick(task)
            }
            
            btnMenu.setOnClickListener {
                onMenuClick(task, it)
            }
        }
        
        private fun getStatusText(status: SyncStatus?): String {
            return when (status) {
                SyncStatus.SUCCESS -> "同步成功"
                SyncStatus.FAILED -> "同步失败"
                SyncStatus.PARTIAL_SUCCESS -> "部分成功"
                SyncStatus.PENDING -> "待同步"
                SyncStatus.RUNNING -> "同步中"
                SyncStatus.CANCELLED -> "已取消"
                SyncStatus.WAITING_FOR_CONFLICT_RESOLUTION -> "待处理冲突"
                null -> "未同步"
            }
        }
        
        private fun getStatusBackground(status: SyncStatus?): Int {
            return when (status) {
                SyncStatus.SUCCESS -> R.drawable.bg_status_success
                SyncStatus.FAILED -> R.drawable.bg_status_error
                SyncStatus.PARTIAL_SUCCESS -> R.drawable.bg_status_warning
                SyncStatus.PENDING -> R.drawable.bg_status_neutral
                SyncStatus.RUNNING -> R.drawable.bg_status_info
                SyncStatus.CANCELLED -> R.drawable.bg_status_warning
                SyncStatus.WAITING_FOR_CONFLICT_RESOLUTION -> R.drawable.bg_status_warning
                null -> R.drawable.bg_status_neutral
            }
        }
        
        private fun getDirectionText(direction: SyncDirection): String {
            return when (direction) {
                SyncDirection.LOCAL_TO_REMOTE -> "→ 本地到远程"
                SyncDirection.REMOTE_TO_LOCAL -> "← 远程到本地"
                SyncDirection.BIDIRECTIONAL -> "↔ 双向同步"
            }
        }
    }
    
    private class TaskDiffCallback : DiffUtil.ItemCallback<SyncTask>() {
        override fun areItemsTheSame(oldItem: SyncTask, newItem: SyncTask): Boolean {
            return oldItem.taskId == newItem.taskId
        }
        
        override fun areContentsTheSame(oldItem: SyncTask, newItem: SyncTask): Boolean {
            return oldItem == newItem
        }
    }
}
