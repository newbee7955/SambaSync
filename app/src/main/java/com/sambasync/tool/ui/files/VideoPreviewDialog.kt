package com.sambasync.tool.ui.files

import android.view.View
import java.io.File
import androidx.core.view.isVisible
import android.net.Uri
import android.widget.MediaController
import android.widget.VideoView
import com.sambasync.tool.R
import com.sambasync.tool.core.samba.PreviewKind
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class VideoPreviewDialog : BoundedPreviewDialog(R.layout.dialog_video_preview, PreviewKind.VIDEO) {
    override suspend fun showFile(view: View, file: File) {
        val player = view.findViewById<VideoView>(R.id.videoView)
        player.isVisible = true
        player.setMediaController(MediaController(requireContext()).apply { setAnchorView(player) })
        player.setVideoURI(Uri.fromFile(file))
        player.start()
    }
    override fun onPause() { view?.findViewById<VideoView>(R.id.videoView)?.pause(); super.onPause() }
    override fun onDestroyView() { view?.findViewById<VideoView>(R.id.videoView)?.stopPlayback(); super.onDestroyView() }
    companion object {
        fun newInstance(userId: String, filePath: String, fileName: String) = VideoPreviewDialog().apply {
            arguments = args(userId, filePath, fileName)
        }
    }
}
