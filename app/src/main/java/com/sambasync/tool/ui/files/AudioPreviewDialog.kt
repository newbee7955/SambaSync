package com.sambasync.tool.ui.files

import android.view.View
import java.io.File
import androidx.core.view.isVisible
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.sambasync.tool.R
import com.sambasync.tool.core.samba.PreviewKind
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class AudioPreviewDialog : BoundedPreviewDialog(R.layout.dialog_audio_preview, PreviewKind.AUDIO) {
    private var player: ExoPlayer? = null
    override suspend fun showFile(view: View, file: File) {
        val control = view.findViewById<PlayerView>(R.id.playerView)
        control.isVisible = true
        player = ExoPlayer.Builder(requireContext()).build().also {
            control.player = it
            it.setMediaItem(MediaItem.fromUri(Uri.fromFile(file)))
            it.prepare()
            it.play()
        }
    }
    override fun onPause() { player?.pause(); super.onPause() }
    override fun onDestroyView() { player?.release(); player = null; super.onDestroyView() }
    companion object {
        fun newInstance(userId: String, filePath: String, fileName: String) = AudioPreviewDialog().apply {
            arguments = args(userId, filePath, fileName)
        }
    }
}
