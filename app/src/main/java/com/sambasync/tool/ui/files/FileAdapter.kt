package com.sambasync.tool.ui.files

import android.graphics.Bitmap
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.core.widget.ImageViewCompat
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
    private val onSelectionChanged: (Int) -> Unit = {},
    private val onItemActions: ((SmbFileInfo) -> Unit)? = null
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

    override fun onViewDetachedFromWindow(holder: FileViewHolder) {
        holder.clearThumbnail()
        super.onViewDetachedFromWindow(holder)
    }

    override fun onViewRecycled(holder: FileViewHolder) {
        holder.recycle()
        super.onViewRecycled(holder)
    }
    
    inner class FileViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val ivIcon: ImageView = itemView.findViewById(R.id.ivFileIcon)
        private val tvName: TextView = itemView.findViewById(R.id.tvFileName)
        private val tvInfo: TextView = itemView.findViewById(R.id.tvFileInfo)
        private val ivCheckbox: ImageView = itemView.findViewById(R.id.ivCheckbox)
        private val rowMore: View = itemView.findViewById(R.id.rowMore)
        private val iconPadding = ivIcon.paddingTop
        private val iconTint = ImageViewCompat.getImageTintList(ivIcon)
        private val iconScale = ivIcon.scaleType
        internal var boundFile: SmbFileInfo? = null
            private set
        internal var hasThumbnail = false
            private set
        internal var supportsThumbnail = false
            private set
        internal val thumbnailSize: Int get() = minOf(ivIcon.width, ivIcon.height)
        
        private val dateFormat = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
        
        fun bind(fileInfo: SmbFileInfo) {
            // 设置文件名
            tvName.text = fileInfo.fileName
            
            // 设置图标
            if (boundFile != fileInfo) {
                boundFile = fileInfo
                supportsThumbnail = !fileInfo.isDirectory && fileInfo.canRead && (fileInfo.isImage() || fileInfo.isVideo())
                if (hasThumbnail) clearThumbnail() else ivIcon.setImageResource(getFileIcon(fileInfo))
            }
            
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
            
            rowMore.visibility = if (selectionMode || onItemActions == null) View.GONE else View.VISIBLE
            rowMore.contentDescription = itemView.context.getString(R.string.ui_file_more, fileInfo.fileName)
            rowMore.setOnClickListener { onItemActions?.invoke(fileInfo) }
            
            itemView.isSelected = isSelected
            itemView.isFocusable = true
            itemView.contentDescription = listOfNotNull(fileInfo.fileName, tvInfo.text,
                if (selectionMode) (if (isSelected) "已选择" else "未选择") else null).joinToString("，")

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
                if (!onItemLongClick(fileInfo)) return@setOnLongClickListener false
                if (!selectionMode) enterSelectionMode()
                toggleSelection(fileInfo)
                true
            }
        }

        internal fun showThumbnail(file: SmbFileInfo, bitmap: Bitmap) {
            if (boundFile != file || hasThumbnail) return
            hasThumbnail = true
            ImageViewCompat.setImageTintList(ivIcon, null)
            ivIcon.scaleType = ImageView.ScaleType.CENTER_CROP
            ivIcon.setPadding(0, 0, 0, 0)
            ivIcon.setImageBitmap(bitmap)
        }

        internal fun clearThumbnail() {
            if (!hasThumbnail) return
            hasThumbnail = false
            ImageViewCompat.setImageTintList(ivIcon, iconTint)
            ivIcon.scaleType = iconScale
            ivIcon.setPadding(iconPadding, iconPadding, iconPadding, iconPadding)
            boundFile?.let { ivIcon.setImageResource(getFileIcon(it)) }
        }

        internal fun recycle() {
            clearThumbnail()
            boundFile = null
            supportsThumbnail = false
        }
        
        private fun getFileIcon(fileInfo: SmbFileInfo): Int {
            return if (fileInfo.isDirectory) {
                R.drawable.ui_nav_folder
            } else if (fileInfo.isImage()) {
                R.drawable.ic_image
            } else if (fileInfo.isVideo()) {
                R.drawable.ic_video
            } else {
                when (fileInfo.fileName.substringAfterLast('.', "").lowercase()) {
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
        onSelectionChanged(selectedItems.size)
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
    
    fun selectedPaths(): Set<String> = selectedItems.toSet()

    fun restoreSelection(paths: Set<String>) {
        selectedItems.clear()
        selectedItems.addAll(paths)
        selectionMode = paths.isNotEmpty()
        notifyDataSetChanged()
        onSelectionChanged(selectedItems.size)
    }

    fun getSelectedCount(): Int = selectedItems.size
    fun isSelecting(): Boolean = selectionMode
    
    private class FileDiffCallback : DiffUtil.ItemCallback<SmbFileInfo>() {
        override fun areItemsTheSame(oldItem: SmbFileInfo, newItem: SmbFileInfo): Boolean {
            return oldItem.filePath == newItem.filePath
        }
        
        override fun areContentsTheSame(oldItem: SmbFileInfo, newItem: SmbFileInfo): Boolean {
            return oldItem == newItem
        }
    }
}
