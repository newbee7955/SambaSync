package com.sambasync.tool.ui.files

import android.app.Dialog
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.ImageButton
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.fragment.app.DialogFragment
import androidx.lifecycle.lifecycleScope
import com.sambasync.tool.R
import com.sambasync.tool.data.repository.SambaFileRepository
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.charset.Charset
import javax.inject.Inject

/**
 * 文本预览对话框
 */
@AndroidEntryPoint
class TextPreviewDialog : DialogFragment() {
    
    @Inject
    lateinit var fileRepository: SambaFileRepository
    
    private lateinit var tvContent: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var tvError: TextView
    private lateinit var tvTitle: TextView
    private lateinit var btnClose: ImageButton
    
    companion object {
        private const val ARG_USER_ID = "user_id"
        private const val ARG_FILE_PATH = "file_path"
        private const val ARG_FILE_NAME = "file_name"
        private const val MAX_FILE_SIZE = 5 * 1024 * 1024 // 5MB限制
        
        fun newInstance(userId: String, filePath: String, fileName: String): TextPreviewDialog {
            return TextPreviewDialog().apply {
                arguments = Bundle().apply {
                    putString(ARG_USER_ID, userId)
                    putString(ARG_FILE_PATH, filePath)
                    putString(ARG_FILE_NAME, fileName)
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setStyle(STYLE_NORMAL, R.style.Theme_SambaSync_FullScreenDialog)
    }
    
    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        val view = inflater.inflate(R.layout.dialog_text_preview, container, false)
        
        tvContent = view.findViewById(R.id.tvContent)
        progressBar = view.findViewById(R.id.progressBar)
        tvError = view.findViewById(R.id.tvError)
        tvTitle = view.findViewById(R.id.tvTitle)
        btnClose = view.findViewById(R.id.btnClose)
        
        val fileName = arguments?.getString(ARG_FILE_NAME) ?: "文本预览"
        tvTitle.text = fileName

        btnClose.setOnClickListener { dismiss() }
        
        // 延迟加载
        view.post {
            if (isAdded && !isRemoving) {
                loadText()
            }
        }
        
        return view
    }
    
    override fun onStart() {
        super.onStart()
        dialog?.window?.apply {
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            setBackgroundDrawableResource(android.R.color.transparent)
        }
    }
    
    private fun loadText() {
        val userId = arguments?.getString(ARG_USER_ID) ?: return
        val filePath = arguments?.getString(ARG_FILE_PATH) ?: return
        val fileName = arguments?.getString(ARG_FILE_NAME) ?: "file.txt"
        
        // 检查Fragment状态
        if (!isAdded || isRemoving) {
            return
        }
        
        progressBar.isVisible = true
        tvContent.isVisible = false
        tvError.isVisible = false
        
        lifecycleScope.launch {
            try {
                // 创建临时文件
                val tempFile = withContext(Dispatchers.IO) {
                    val cacheDir = requireContext().cacheDir
                    val extension = fileName.substringAfterLast('.', "txt")
                    File(cacheDir, "preview_text_${System.currentTimeMillis()}.$extension")
                }
                
                // 从 Samba 下载文件到临时文件
                withContext(Dispatchers.IO) {
                    fileRepository.downloadFile(userId, filePath, tempFile)
                        .collect { /* 下载进度 */ }
                }
                
                // 检查Fragment状态
                if (!isAdded || isRemoving) {
                    tempFile.delete()
                    return@launch
                }
                
                // 检查文件大小
                if (tempFile.length() > MAX_FILE_SIZE) {
                    withContext(Dispatchers.Main) {
                        progressBar.isVisible = false
                        tvError.isVisible = true
                        tvError.text = "文件过大(>${formatBytes(MAX_FILE_SIZE.toLong())})，无法预览"
                    }
                    tempFile.delete()
                    return@launch
                }
                
                // 读取文件内容
                val content = withContext(Dispatchers.IO) {
                    tempFile.readText(detectCharset(tempFile))
                }
                
                // 检查Fragment状态
                if (!isAdded || isRemoving) {
                    tempFile.delete()
                    return@launch
                }
                
                // 显示内容
                withContext(Dispatchers.Main) {
                    progressBar.isVisible = false
                    tvContent.isVisible = true
                    tvContent.text = content
                }
                
                // 清理临时文件
                tempFile.delete()
                
            } catch (e: Exception) {
                e.printStackTrace()
                if (!isAdded || isRemoving) {
                    return@launch
                }
                withContext(Dispatchers.Main) {
                    progressBar.isVisible = false
                    tvError.isVisible = true
                    tvError.text = "加载失败: ${e.message}"
                }
            }
        }
    }
    
    /**
     * 检测文件编码
     */
    private fun detectCharset(file: File): Charset {
        // 读取文件前几个字节检测BOM
        val bom = file.inputStream().use { input ->
            val bytes = ByteArray(4)
            val count = input.read(bytes)
            bytes.take(count).toByteArray()
        }
        
        return when {
            bom.size >= 3 && bom[0] == 0xEF.toByte() && 
                bom[1] == 0xBB.toByte() && bom[2] == 0xBF.toByte() -> 
                Charsets.UTF_8
            bom.size >= 2 && bom[0] == 0xFE.toByte() && bom[1] == 0xFF.toByte() -> 
                Charsets.UTF_16BE
            bom.size >= 2 && bom[0] == 0xFF.toByte() && bom[1] == 0xFE.toByte() -> 
                Charsets.UTF_16LE
            else -> {
                // 尝试UTF-8，如果失败则使用系统默认编码
                try {
                    file.readText(Charsets.UTF_8)
                    Charsets.UTF_8
                } catch (e: Exception) {
                    Charset.defaultCharset()
                }
            }
        }
    }
    
    private fun formatBytes(bytes: Long): String {
        return when {
            bytes < 1024 -> "$bytes B"
            bytes < 1024 * 1024 -> String.format("%.2f KB", bytes / 1024.0)
            bytes < 1024 * 1024 * 1024 -> String.format("%.2f MB", bytes / (1024.0 * 1024))
            else -> String.format("%.2f GB", bytes / (1024.0 * 1024 * 1024))
        }
    }
}
