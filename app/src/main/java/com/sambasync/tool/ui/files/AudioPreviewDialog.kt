package com.sambasync.tool.ui.files

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.fragment.app.DialogFragment
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.sambasync.tool.R
import com.sambasync.tool.data.repository.SambaFileRepository
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject

/**
 * 音频预览对话框
 */
@AndroidEntryPoint
class AudioPreviewDialog : DialogFragment() {
    
    @Inject
    lateinit var fileRepository: SambaFileRepository
    
    private lateinit var playerView: PlayerView
    private lateinit var tvAudioInfo: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var tvError: TextView
    private lateinit var tvTitle: TextView
    private lateinit var btnClose: ImageButton
    
    private var exoPlayer: ExoPlayer? = null
    private var tempFile: File? = null
    
    companion object {
        private const val ARG_USER_ID = "user_id"
        private const val ARG_FILE_PATH = "file_path"
        private const val ARG_FILE_NAME = "file_name"
        
        fun newInstance(userId: String, filePath: String, fileName: String): AudioPreviewDialog {
            return AudioPreviewDialog().apply {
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
        val view = inflater.inflate(R.layout.dialog_audio_preview, container, false)
        
        playerView = view.findViewById(R.id.playerView)
        tvAudioInfo = view.findViewById(R.id.tvAudioInfo)
        progressBar = view.findViewById(R.id.progressBar)
        tvError = view.findViewById(R.id.tvError)
        tvTitle = view.findViewById(R.id.tvTitle)
        btnClose = view.findViewById(R.id.btnClose)
        
        val fileName = arguments?.getString(ARG_FILE_NAME) ?: "音频预览"
        tvTitle.text = fileName

        btnClose.setOnClickListener {
            releasePlayer()
            dismiss()
        }
        
        // 延迟加载
        view.post {
            if (isAdded && !isRemoving) {
                loadAudio()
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
    
    private fun loadAudio() {
        val userId = arguments?.getString(ARG_USER_ID) ?: return
        val filePath = arguments?.getString(ARG_FILE_PATH) ?: return
        val fileName = arguments?.getString(ARG_FILE_NAME) ?: "audio.mp3"
        
        // 检查Fragment状态
        if (!isAdded || isRemoving) {
            return
        }
        
        progressBar.isVisible = true
        playerView.isVisible = false
        tvError.isVisible = false
        tvAudioInfo.text = "正在下载音频文件..."
        
        lifecycleScope.launch {
            try {
                // 创建临时文件
                tempFile = withContext(Dispatchers.IO) {
                    val cacheDir = requireContext().cacheDir
                    val extension = fileName.substringAfterLast('.', "mp3")
                    File(cacheDir, "preview_audio_${System.currentTimeMillis()}.$extension")
                }
                
                // 从 Samba 下载音频到临时文件
                withContext(Dispatchers.IO) {
                    fileRepository.downloadFile(userId, filePath, tempFile!!)
                        .collect { bytesDownloaded ->
                            withContext(Dispatchers.Main) {
                                tvAudioInfo.text = "已下载: ${formatBytes(bytesDownloaded)}"
                            }
                        }
                }
                
                // 检查Fragment状态
                if (!isAdded || isRemoving) {
                    tempFile?.delete()
                    return@launch
                }
                
                // 切换到主线程播放音频
                withContext(Dispatchers.Main) {
                    progressBar.isVisible = false
                    playerView.isVisible = true
                    tvAudioInfo.text = "文件大小: ${formatBytes(tempFile!!.length())}"
                    
                    // 初始化ExoPlayer
                    exoPlayer = ExoPlayer.Builder(requireContext()).build().also { player ->
                        playerView.player = player
                        
                        // 设置媒体项
                        val mediaItem = MediaItem.fromUri(tempFile!!.toURI().toString())
                        player.setMediaItem(mediaItem)
                        player.prepare()
                        
                        // 添加播放器监听
                        player.addListener(object : Player.Listener {
                            override fun onPlaybackStateChanged(playbackState: Int) {
                                when (playbackState) {
                                    Player.STATE_READY -> {
                                        val duration = player.duration
                                        if (duration > 0) {
                                            tvAudioInfo.text = "时长: ${formatDuration(duration)} · 大小: ${formatBytes(tempFile!!.length())}"
                                        }
                                    }
                                    Player.STATE_ENDED -> {
                                        // 播放结束
                                    }
                                }
                            }
                        })
                        
                        // 自动播放
                        player.play()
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
    
    private fun formatBytes(bytes: Long): String {
        return when {
            bytes < 1024 -> "$bytes B"
            bytes < 1024 * 1024 -> String.format("%.2f KB", bytes / 1024.0)
            bytes < 1024 * 1024 * 1024 -> String.format("%.2f MB", bytes / (1024.0 * 1024))
            else -> String.format("%.2f GB", bytes / (1024.0 * 1024 * 1024))
        }
    }
    
    private fun formatDuration(millis: Long): String {
        val seconds = (millis / 1000) % 60
        val minutes = (millis / (1000 * 60)) % 60
        val hours = millis / (1000 * 60 * 60)
        
        return if (hours > 0) {
            String.format("%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format("%d:%02d", minutes, seconds)
        }
    }
    
    private fun releasePlayer() {
        exoPlayer?.release()
        exoPlayer = null
    }
    
    override fun onPause() {
        super.onPause()
        exoPlayer?.pause()
    }
    
    override fun onDestroyView() {
        super.onDestroyView()
        releasePlayer()
        
        // 清理临时文件
        tempFile?.delete()
        requireContext().cacheDir.listFiles()?.forEach { file ->
            if (file.name.startsWith("preview_audio_")) {
                file.delete()
            }
        }
    }
}
