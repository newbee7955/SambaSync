package com.sambasync.tool.ui.upload

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.sambasync.tool.data.model.UploadStatus
import com.sambasync.tool.data.model.UploadTask
import com.sambasync.tool.databinding.ItemUploadTaskBinding
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 上传任务适配器
 */
class UploadTaskAdapter(
    private val onPauseClick: (String) -> Unit,
    private val onResumeClick: (String) -> Unit,
    private val onCancelClick: (String) -> Unit,
    private val onRetryClick: (String) -> Unit,
    private val onDeleteClick: (String) -> Unit
) : ListAdapter<UploadTask, UploadTaskAdapter.ViewHolder>(DiffCallback()) {

    private val dateFormat = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemUploadTaskBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return ViewHolder(binding, dateFormat, onPauseClick, onResumeClick, onCancelClick, onRetryClick, onDeleteClick)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    class ViewHolder(
        private val binding: ItemUploadTaskBinding,
        private val dateFormat: SimpleDateFormat,
        private val onPauseClick: (String) -> Unit,
        private val onResumeClick: (String) -> Unit,
        private val onCancelClick: (String) -> Unit,
        private val onRetryClick: (String) -> Unit,
        private val onDeleteClick: (String) -> Unit
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(task: UploadTask) {
            binding.apply {
                // 文件名
                val direction = if (task.transferDirection == "DOWNLOAD") "下载" else "上传"
                tvFileName.text = "$direction · ${task.fileName}"

                // 文件大小
                tvFileSize.text = if (task.fileSize < 0) "大小待确认" else formatSize(task.fileSize)

                // 进度
                val progress = when {
                    task.status == UploadStatus.SUCCESS -> 100
                    task.fileSize > 0 -> ((task.transferredBytes.toDouble() / task.fileSize) * 100).toInt().coerceIn(0, 100)
                    else -> 0
                }
                progressBar.isIndeterminate = task.fileSize <= 0 && task.status == UploadStatus.UPLOADING
                progressBar.progress = progress
                tvProgress.text = if (progressBar.isIndeterminate) "正在传输与核验" else "$progress%"

                // 状态
                val statusText = when (task.status) {
                    UploadStatus.PENDING -> "等待中"
                    UploadStatus.UPLOADING -> "${direction}中"
                    UploadStatus.PAUSED -> "已暂停"
                    UploadStatus.SUCCESS -> "已完成"
                    UploadStatus.FAILED -> "失败"
                    UploadStatus.CANCELLED -> "已取消"
                }
                tvStatus.text = statusText

                // 创建时间
                tvCreateTime.text = dateFormat.format(Date(task.createTime))

                // 错误信息
                if (task.status == UploadStatus.FAILED && task.errorMessage != null) {
                    tvError.text = task.errorMessage
                    tvError.visibility = android.view.View.VISIBLE
                } else {
                    tvError.visibility = android.view.View.GONE
                }

                // 按钮显示逻辑
                btnPause.visibility = if (task.status == UploadStatus.UPLOADING) android.view.View.VISIBLE else android.view.View.GONE
                btnResume.visibility = if (task.status == UploadStatus.PAUSED || task.status == UploadStatus.PENDING) android.view.View.VISIBLE else android.view.View.GONE
                btnCancel.visibility = if (task.status == UploadStatus.UPLOADING || task.status == UploadStatus.PENDING) android.view.View.VISIBLE else android.view.View.GONE
                btnRetry.visibility = if (task.status == UploadStatus.FAILED) android.view.View.VISIBLE else android.view.View.GONE
                btnDelete.visibility = if (task.status == UploadStatus.SUCCESS || task.status == UploadStatus.FAILED || task.status == UploadStatus.CANCELLED) android.view.View.VISIBLE else android.view.View.GONE

                // 按钮点击
                btnPause.setOnClickListener { onPauseClick(task.taskId) }
                btnResume.setOnClickListener { onResumeClick(task.taskId) }
                btnCancel.setOnClickListener { onCancelClick(task.taskId) }
                btnRetry.setOnClickListener { onRetryClick(task.taskId) }
                btnDelete.setOnClickListener { onDeleteClick(task.taskId) }
            }
        }

        private fun formatSize(bytes: Long): String {
            return when {
                bytes < 1024 -> "$bytes B"
                bytes < 1024 * 1024 -> String.format("%.1f KB", bytes / 1024.0)
                bytes < 1024 * 1024 * 1024 -> String.format("%.1f MB", bytes / 1024.0 / 1024.0)
                else -> String.format("%.1f GB", bytes / 1024.0 / 1024.0 / 1024.0)
            }
        }
    }

    private class DiffCallback : DiffUtil.ItemCallback<UploadTask>() {
        override fun areItemsTheSame(oldItem: UploadTask, newItem: UploadTask): Boolean {
            return oldItem.taskId == newItem.taskId
        }

        override fun areContentsTheSame(oldItem: UploadTask, newItem: UploadTask): Boolean {
            return oldItem == newItem
        }
    }
}
