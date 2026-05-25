package com.sambasync.tool.ui.files

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.sambasync.tool.R
import com.sambasync.tool.data.model.FileOperationLog
import com.sambasync.tool.data.model.FileOperationType
import com.sambasync.tool.data.model.OperationResult
import com.sambasync.tool.databinding.ItemTransferLogBinding
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

sealed class TransferListItem {
    data class DateHeader(val date: String) : TransferListItem()
    data class LogItem(val log: FileOperationLog) : TransferListItem()

    val id: String
        get() = when (this) {
            is DateHeader -> date
            is LogItem -> log.logId.toString()
        }
}

class TransferLogAdapter : ListAdapter<TransferListItem, RecyclerView.ViewHolder>(DiffCallback()) {

    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
    private val dateFormat = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())

    companion object {
        private const val TYPE_HEADER = 0
        private const val TYPE_ITEM = 1
    }

    override fun getItemViewType(position: Int): Int {
        return when (getItem(position)) {
            is TransferListItem.DateHeader -> TYPE_HEADER
            is TransferListItem.LogItem -> TYPE_ITEM
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        return when (viewType) {
            TYPE_HEADER -> {
                val view = LayoutInflater.from(parent.context).inflate(R.layout.item_transfer_date_header, parent, false)
                HeaderViewHolder(view)
            }
            else -> {
                val binding = ItemTransferLogBinding.inflate(LayoutInflater.from(parent.context), parent, false)
                LogViewHolder(binding)
            }
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val item = getItem(position)) {
            is TransferListItem.DateHeader -> (holder as HeaderViewHolder).bind(item.date)
            is TransferListItem.LogItem -> (holder as LogViewHolder).bind(item.log)
        }
    }

    /**
     * 提交原始日志列表，内部进行日期分组处理
     */
    fun submitLogs(logs: List<FileOperationLog>) {
        if (logs.isEmpty()) {
            submitList(emptyList())
            return
        }

        val items = mutableListOf<TransferListItem>()
        val sortedLogs = logs.sortedByDescending { it.timestamp }
        
        var lastDate = ""
        for (log in sortedLogs) {
            val currentDate = dateFormat.format(Date(log.timestamp))
            if (currentDate != lastDate) {
                items.add(TransferListItem.DateHeader(currentDate))
                lastDate = currentDate
            }
            items.add(TransferListItem.LogItem(log))
        }
        submitList(items)
    }

    class HeaderViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        private val tvDateHeader: TextView = view.findViewById(R.id.tvDateHeader)
        fun bind(date: String) {
            tvDateHeader.text = date
        }
    }

    inner class LogViewHolder(private val binding: ItemTransferLogBinding) : RecyclerView.ViewHolder(binding.root) {
        fun bind(log: FileOperationLog) {
            binding.tvFileName.text = log.fileName
            
            val sizeStr = formatFileSize(log.fileSize)
            val timeStr = timeFormat.format(Date(log.timestamp))
            binding.tvTransferInfo.text = "$sizeStr • $timeStr"

            // 设置类型图标
            when (log.operationType) {
                FileOperationType.UPLOAD -> binding.ivTypeIcon.setImageResource(android.R.drawable.stat_sys_upload)
                FileOperationType.DOWNLOAD -> binding.ivTypeIcon.setImageResource(android.R.drawable.stat_sys_download)
                else -> binding.ivTypeIcon.setImageResource(R.drawable.ic_file)
            }

            // 设置状态样式
            when (log.result) {
                OperationResult.SUCCESS -> {
                    binding.tvStatus.text = "成功"
                    binding.tvStatus.setBackgroundResource(R.drawable.bg_status_success)
                }
                OperationResult.FAILED -> {
                    binding.tvStatus.text = "失败"
                    binding.tvStatus.setBackgroundResource(R.drawable.bg_status_error)
                }
                OperationResult.CANCELLED -> {
                    binding.tvStatus.text = "已取消"
                    binding.tvStatus.setBackgroundResource(R.drawable.bg_status_neutral)
                }
            }
        }

        private fun formatFileSize(size: Long): String {
            if (size <= 0) return "0 B"
            val units = arrayOf("B", "KB", "MB", "GB", "TB")
            val digitGroups = (Math.log10(size.toDouble()) / Math.log10(1024.0)).toInt()
            return String.format("%.1f %s", size / Math.pow(1024.0, digitGroups.toDouble()), units[digitGroups])
        }
    }

    class DiffCallback : DiffUtil.ItemCallback<TransferListItem>() {
        override fun areItemsTheSame(oldItem: TransferListItem, newItem: TransferListItem): Boolean {
            return oldItem.id == newItem.id
        }

        override fun areContentsTheSame(oldItem: TransferListItem, newItem: TransferListItem): Boolean {
            return oldItem == newItem
        }
    }
}
