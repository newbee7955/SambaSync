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
import com.bumptech.glide.Glide
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.github.chrisbanes.photoview.PhotoView
import com.sambasync.tool.R
import com.sambasync.tool.data.repository.SambaFileRepository
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject

/**
 * 图片预览对话框
 */
@AndroidEntryPoint
class ImagePreviewDialog : DialogFragment() {
    
    @Inject
    lateinit var fileRepository: SambaFileRepository
    
    private lateinit var photoView: PhotoView
    private lateinit var progressBar: ProgressBar
    private lateinit var tvError: TextView
    private lateinit var tvTitle: TextView
    private lateinit var btnClose: ImageButton
    
    companion object {
        private const val ARG_USER_ID = "user_id"
        private const val ARG_FILE_PATH = "file_path"
        private const val ARG_FILE_NAME = "file_name"
        
        fun newInstance(userId: String, filePath: String, fileName: String): ImagePreviewDialog {
            return ImagePreviewDialog().apply {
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
        // 使用全屏布局
        val view = inflater.inflate(R.layout.dialog_image_preview, container, false)
        
        photoView = view.findViewById(R.id.ivPreview)
        progressBar = view.findViewById(R.id.progressBar)
        tvError = view.findViewById(R.id.tvError)
        tvTitle = view.findViewById(R.id.tvTitle)
        btnClose = view.findViewById(R.id.btnClose)
        
        val fileName = arguments?.getString(ARG_FILE_NAME) ?: "图片预览"
        tvTitle.text = fileName

        btnClose.setOnClickListener { dismiss() }
        
        // 设置PhotoView的点击事件：双击或单击切换工具栏显示状态（可选，目前保持简单）
        photoView.setOnClickListener {
            // 单击关闭改为点击按钮关闭，增强交互确定性
        }
        
        // 延迟加载，确保view已经创建完成
        view.post {
            if (isAdded && !isRemoving) {
                loadImage()
            }
        }
        
        return view
    }
    
    override fun onStart() {
        super.onStart()
        dialog?.window?.apply {
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            setBackgroundDrawableResource(android.R.color.black)
        }
    }
    
    private fun loadImage() {
        val userId = arguments?.getString(ARG_USER_ID) ?: return
        val filePath = arguments?.getString(ARG_FILE_PATH) ?: return
        val fileName = arguments?.getString(ARG_FILE_NAME) ?: "image.jpg"
        
        // 检查Fragment状态
        if (!isAdded || isRemoving) {
            return
        }
            
        progressBar.isVisible = true
        photoView.isVisible = false
        tvError.isVisible = false
            
        lifecycleScope.launch {
            try {
                // 创建临时文件
                val tempFile = withContext(Dispatchers.IO) {
                    val cacheDir = requireContext().cacheDir
                    val extension = fileName.substringAfterLast('.', "jpg")
                    File(cacheDir, "preview_${System.currentTimeMillis()}.$extension")
                }
                    
                // 从 Samba 下载图片到临时文件
                withContext(Dispatchers.IO) {
                    fileRepository.downloadFile(userId, filePath, tempFile)
                        .collect { bytesDownloaded ->
                            // 可以在这里更新进度，但需要知道总大小
                            // 目前只显示不确定进度
                        }
                }
                    
                // 检查Fragment状态
                if (!isAdded || isRemoving) {
                    tempFile.delete()
                    return@launch
                }
                    
                // 切换到主线程加载图片
                withContext(Dispatchers.Main) {
                    progressBar.isVisible = false
                    photoView.isVisible = true
                        
                    // 使用 Glide 加载图片到 PhotoView
                    Glide.with(requireContext())
                        .load(tempFile)
                        .diskCacheStrategy(DiskCacheStrategy.NONE)
                        .error(R.drawable.ic_image)
                        .into(photoView)
                }
                    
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
    
    override fun onDestroyView() {
        super.onDestroyView()
        // 清理临时文件
        requireContext().cacheDir.listFiles()?.forEach { file ->
            if (file.name.startsWith("preview_")) {
                file.delete()
            }
        }
    }
}
