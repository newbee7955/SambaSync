package com.sambasync.tool.ui.files

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.sambasync.tool.R
import com.sambasync.tool.data.model.SmbFileInfo
import java.text.SimpleDateFormat
import java.util.*

/**
 * 文件浏览列表适配器
 */
class FileAdapter(
    private val onItemClick: (SmbFileInfo) -> Unit,
    private val onItemLongClick: (SmbFileInfo) -> Boolean,
    private val onSelectionChanged: (Int) -> Unit = {}
) : ListAdapter<SmbFileInfo, FileAdapter.FileViewHolder>(FileDiffCallback()) {
    
    private val selectedItems = mutableSetOf<String>()
    private var selectionMode = false
    
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): FileViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_file, parent, false)
        return FileViewHolder(view)
    }
    
    override fun onBindViewHolder(holder: FileViewHolder, position: Int) {
        holder.bind(getItem(position))
    }
    
    inner class FileViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val ivIcon: ImageView = itemView.findViewById(R.id.ivFileIcon)
        private val tvName: TextView = itemView.findViewById(R.id.tvFileName)
        private val tvInfo: TextView = itemView.findViewById(R.id.tvFileInfo)
        private val ivCheckbox: ImageView = itemView.findViewById(R.id.ivCheckbox)
        
        private val dateFormat = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
        
        fun bind(fileInfo: SmbFileInfo) {
            // 设置文件名
            tvName.text = fileInfo.fileName
            
            // 设置图标
            ivIcon.setImageResource(getFileIcon(fileInfo))
            
            // 设置文件信息
            tvInfo.text = if (fileInfo.isDirectory) {
                "文件夹"
            } else {
                "${formatFileSize(fileInfo.fileSize)} • ${dateFormat.format(Date(fileInfo.lastModified))}"
            }
            
            // 设置选中状态
            val isSelected = selectedItems.contains(fileInfo.filePath)
            ivCheckbox.visibility = if (selectionMode) View.VISIBLE else View.GONE
            ivCheckbox.setImageResource(
                if (isSelected) R.drawable.ic_checkbox_checked 
                else R.drawable.ic_checkbox_unchecked
            )
            
            itemView.setBackgroundResource(
                if (isSelected) R.drawable.bg_item_selected 
                else R.drawable.bg_item_normal
            )
            
            // 点击事件
            itemView.setOnClickListener {
                if (selectionMode) {
                    toggleSelection(fileInfo)
                } else {
                    onItemClick(fileInfo)
                }
            }
            
            // 长按事件
            itemView.setOnLongClickListener {
                if (!selectionMode) {
                    enterSelectionMode()
                    toggleSelection(fileInfo)
                }
                onItemLongClick(fileInfo)
            }
        }
        
        private fun getFileIcon(fileInfo: SmbFileInfo): Int {
            return if (fileInfo.isDirectory) {
                R.drawable.ic_folder
            } else {
                when (fileInfo.fileName.substringAfterLast('.', "").lowercase()) {
                    "jpg", "jpeg", "png", "gif", "bmp" -> R.drawable.ic_image
                    "mp4", "avi", "mkv", "mov" -> R.drawable.ic_video
                    "mp3", "wav", "flac", "m4a" -> R.drawable.ic_audio
                    "pdf" -> R.drawable.ic_pdf
                    "doc", "docx" -> R.drawable.ic_doc
                    "xls", "xlsx" -> R.drawable.ic_excel
                    "ppt", "pptx" -> R.drawable.ic_ppt
                    "zip", "rar", "7z" -> R.drawable.ic_archive
                    "txt" -> R.drawable.ic_text
                    else -> R.drawable.ic_file
                }
            }
        }
        
        private fun formatFileSize(size: Long): String {
            return when {
                size < 1024 -> "$size B"
                size < 1024 * 1024 -> String.format("%.1f KB", size / 1024.0)
                size < 1024 * 1024 * 1024 -> String.format("%.1f MB", size / (1024.0 * 1024.0))
                else -> String.format("%.1f GB", size / (1024.0 * 1024.0 * 1024.0))
            }
        }
    }
    
    private fun toggleSelection(fileInfo: SmbFileInfo) {
        if (selectedItems.contains(fileInfo.filePath)) {
            selectedItems.remove(fileInfo.filePath)
        } else {
            selectedItems.add(fileInfo.filePath)
        }
        notifyDataSetChanged()
        onSelectionChanged(selectedItems.size)
    }
    
    fun enterSelectionMode() {
        selectionMode = true
        notifyDataSetChanged()
    }
    
    fun exitSelectionMode() {
        selectionMode = false
        selectedItems.clear()
        notifyDataSetChanged()
        onSelectionChanged(0)
    }
    
    fun selectAll() {
        currentList.forEach { selectedItems.add(it.filePath) }
        notifyDataSetChanged()
        onSelectionChanged(selectedItems.size)
    }
    
    fun getSelectedItems(): List<SmbFileInfo> {
        return currentList.filter { selectedItems.contains(it.filePath) }
    }
    
    fun getSelectedCount(): Int = selectedItems.size
    
    private class FileDiffCallback : DiffUtil.ItemCallback<SmbFileInfo>() {
        override fun areItemsTheSame(oldItem: SmbFileInfo, newItem: SmbFileInfo): Boolean {
            return oldItem.filePath == newItem.filePath
        }
        
        override fun areContentsTheSame(oldItem: SmbFileInfo, newItem: SmbFileInfo): Boolean {
            return oldItem == newItem
        }
    }
}
