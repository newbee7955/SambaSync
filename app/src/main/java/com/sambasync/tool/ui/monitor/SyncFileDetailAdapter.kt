package com.sambasync.tool.ui.monitor

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.sambasync.tool.R
import com.sambasync.tool.data.model.SyncFileDetail
import com.sambasync.tool.data.model.SyncFileResult
import com.sambasync.tool.data.model.SyncOperationType
import com.sambasync.tool.databinding.ItemSyncFileDetailBinding
import java.text.SimpleDateFormat
import java.util.*

/**
 * 同步文件明细列表适配器
 */
class SyncFileDetailAdapter : ListAdapter<SyncFileDetail, SyncFileDetailAdapter.ViewHolder>(DiffCallback()) {
    
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemSyncFileDetailBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return ViewHolder(binding)
    }
    
    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(getItem(position))
    }
    
    class ViewHolder(
        private val binding: ItemSyncFileDetailBinding
    ) : RecyclerView.ViewHolder(binding.root) {
        
        private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
        
        fun bind(detail: SyncFileDetail) {
            binding.apply {
                // 文件名
                tvFileName.text = detail.fileName
                
                // 文件路径
                tvFilePath.text = detail.relativePath
                
                // 操作类型图标
                val iconRes = when (detail.operationType) {
                    SyncOperationType.UPLOAD -> R.drawable.ic_file
                    SyncOperationType.DOWNLOAD -> R.drawable.ic_file
                    SyncOperationType.DELETE_LOCAL,
                    SyncOperationType.DELETE_REMOTE -> R.drawable.ic_file
                    SyncOperationType.UPDATE_LOCAL,
                    SyncOperationType.UPDATE_REMOTE -> R.drawable.ic_file
                    SyncOperationType.SKIP -> R.drawable.ic_file
                    SyncOperationType.CONFLICT -> R.drawable.ic_file
                }
                ivOperationType.setImageResource(iconRes)
                
                // 结果状态
                when (detail.result) {
                    SyncFileResult.SUCCESS -> {
                        tvResult.text = "成功"
                        tvResult.setBackgroundResource(R.drawable.bg_status_success)
                        tvResult.setTextColor(ContextCompat.getColor(root.context, android.R.color.white))
                    }
                    SyncFileResult.FAILED -> {
                        tvResult.text = "失败"
                        tvResult.setBackgroundResource(R.drawable.bg_status_error)
                        tvResult.setTextColor(ContextCompat.getColor(root.context, android.R.color.white))
                    }
                    SyncFileResult.SKIPPED -> {
                        tvResult.text = "跳过"
                        tvResult.setBackgroundResource(R.drawable.bg_status_neutral)
                        tvResult.setTextColor(ContextCompat.getColor(root.context, android.R.color.white))
                    }
                    SyncFileResult.CONFLICT -> {
                        tvResult.text = "冲突"
                        tvResult.setBackgroundResource(R.drawable.bg_status_warning)
                        tvResult.setTextColor(ContextCompat.getColor(root.context, android.R.color.white))
                    }
                    SyncFileResult.IN_PROGRESS -> {
                        tvResult.text = "进行中"
                        tvResult.setBackgroundResource(R.drawable.bg_status_info)
                        tvResult.setTextColor(ContextCompat.getColor(root.context, android.R.color.white))
                    }
                }
                
                // 文件大小
                tvFileSize.text = formatFileSize(detail.fileSize)
                
                // 同步时间
                tvSyncTime.text = timeFormat.format(Date(detail.startTime))
                
                // 传输速率（仅成功时显示）
                if (detail.result == SyncFileResult.SUCCESS && detail.transferSpeed != null && detail.transferSpeed > 0) {
                    tvTransferSpeed.visibility = View.VISIBLE
                    tvTransferSpeed.text = "速率: ${formatSpeed(detail.transferSpeed)}"
                } else {
                    tvTransferSpeed.visibility = View.GONE
                }
                
                // 错误信息（仅失败时显示）
                if (detail.result == SyncFileResult.FAILED && !detail.errorMessage.isNullOrEmpty()) {
                    tvError.visibility = View.VISIBLE
                    tvError.text = "错误: ${detail.errorMessage}"
                } else {
                    tvError.visibility = View.GONE
                }
            }
        }
        
        /**
         * 格式化文件大小
         */
        private fun formatFileSize(bytes: Long): String {
            return when {
                bytes < 1024 -> "$bytes B"
                bytes < 1024 * 1024 -> String.format("%.2f KB", bytes / 1024.0)
                bytes < 1024 * 1024 * 1024 -> String.format("%.2f MB", bytes / (1024.0 * 1024))
                else -> String.format("%.2f GB", bytes / (1024.0 * 1024 * 1024))
            }
        }
        
        /**
         * 格式化传输速率
         */
        private fun formatSpeed(bytesPerSecond: Long): String {
            return when {
                bytesPerSecond < 1024 -> "$bytesPerSecond B/s"
                bytesPerSecond < 1024 * 1024 -> String.format("%.2f KB/s", bytesPerSecond / 1024.0)
                else -> String.format("%.2f MB/s", bytesPerSecond / (1024.0 * 1024))
            }
        }
    }
    
    class DiffCallback : DiffUtil.ItemCallback<SyncFileDetail>() {
        override fun areItemsTheSame(oldItem: SyncFileDetail, newItem: SyncFileDetail): Boolean {
            return oldItem.detailId == newItem.detailId
        }
        
        override fun areContentsTheSame(oldItem: SyncFileDetail, newItem: SyncFileDetail): Boolean {
            return oldItem == newItem
        }
    }
}
