package com.sambasync.tool.ui.files

import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.MediaController
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.VideoView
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
import javax.inject.Inject

/**
 * 视频预览对话框
 */
@AndroidEntryPoint
class VideoPreviewDialog : DialogFragment() {
    
    @Inject
    lateinit var fileRepository: SambaFileRepository
    
    private lateinit var videoView: VideoView
    private lateinit var progressBar: ProgressBar
    private lateinit var tvError: TextView
    private lateinit var tvTitle: TextView
    private lateinit var btnClose: ImageButton
    
    companion object {
        private const val ARG_USER_ID = "user_id"
        private const val ARG_FILE_PATH = "file_path"
        private const val ARG_FILE_NAME = "file_name"
        
        fun newInstance(userId: String, filePath: String, fileName: String): VideoPreviewDialog {
            return VideoPreviewDialog().apply {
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
        val view = inflater.inflate(R.layout.dialog_video_preview, container, false)
        
        videoView = view.findViewById(R.id.videoView)
        progressBar = view.findViewById(R.id.progressBar)
        tvError = view.findViewById(R.id.tvError)
        tvTitle = view.findViewById(R.id.tvTitle)
        btnClose = view.findViewById(R.id.btnClose)
        
        val fileName = arguments?.getString(ARG_FILE_NAME) ?: "视频预览"
        tvTitle.text = fileName

        btnClose.setOnClickListener {
            videoView.stopPlayback()
            dismiss()
        }
        
        // 设置媒体控制器
        val mediaController = MediaController(requireContext())
        mediaController.setAnchorView(videoView)
        videoView.setMediaController(mediaController)
        
        // 延迟加载,确保dialog已经创建完成
        view.post {
            if (isAdded && !isRemoving) {
                loadVideo()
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
    
    private fun loadVideo() {
        val userId = arguments?.getString(ARG_USER_ID) ?: return
        val filePath = arguments?.getString(ARG_FILE_PATH) ?: return
        val fileName = arguments?.getString(ARG_FILE_NAME) ?: "video.mp4"
        
        // 检查Fragment状态
        if (!isAdded || isRemoving) {
            return
        }
            
        progressBar.isVisible = true
        videoView.isVisible = false
        tvError.isVisible = false
            
        lifecycleScope.launch {
            try {
                // 创建临时文件
                val tempFile = withContext(Dispatchers.IO) {
                    val cacheDir = requireContext().cacheDir
                    val extension = fileName.substringAfterLast('.', "mp4")
                    File(cacheDir, "preview_video_${System.currentTimeMillis()}.$extension")
                }
                    
                // 从 Samba 下载视频到临时文件
                withContext(Dispatchers.IO) {
                    fileRepository.downloadFile(userId, filePath, tempFile)
                        .collect { bytesDownloaded ->
                            // 可以在这里更新进度
                        }
                }
                
                // 检查Fragment状态
                if (!isAdded || isRemoving) {
                    tempFile.delete()
                    return@launch
                }
                    
                // 切换到主线程播放视频
                withContext(Dispatchers.Main) {
                    progressBar.isVisible = false
                    videoView.isVisible = true
                        
                    // 设置视频路径并开始播放
                    videoView.setVideoURI(Uri.fromFile(tempFile))
                        
                    videoView.setOnPreparedListener { mediaPlayer ->
                        progressBar.isVisible = false
                        mediaPlayer.start()
                    }
                        
                    videoView.setOnErrorListener { _, what, extra ->
                        progressBar.isVisible = false
                        tvError.isVisible = true
                        tvError.text = "播放失败: 错误码 $what/$extra"
                        true
                    }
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
    
    override fun onPause() {
        super.onPause()
        videoView.pause()
    }
    
    override fun onDestroyView() {
        super.onDestroyView()
        videoView.stopPlayback()
        
        // 清理临时文件
        requireContext().cacheDir.listFiles()?.forEach { file ->
            if (file.name.startsWith("preview_video_")) {
                file.delete()
            }
        }
    }
}
