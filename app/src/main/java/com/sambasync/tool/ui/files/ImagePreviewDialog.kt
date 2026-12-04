package com.sambasync.tool.ui.files

import android.view.View
import java.io.File
import androidx.core.view.isVisible
import com.bumptech.glide.Glide
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.github.chrisbanes.photoview.PhotoView
import com.sambasync.tool.R
import com.sambasync.tool.core.samba.PreviewKind
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class ImagePreviewDialog : BoundedPreviewDialog(R.layout.dialog_image_preview, PreviewKind.IMAGE) {
    override suspend fun showFile(view: View, file: File) {
        val image = view.findViewById<PhotoView>(R.id.ivPreview)
        image.isVisible = true
        Glide.with(this).asBitmap().load(file).override(2048, 2048)
            .diskCacheStrategy(DiskCacheStrategy.NONE).skipMemoryCache(true).into(image)
    }
    companion object {
        fun newInstance(userId: String, filePath: String, fileName: String) = ImagePreviewDialog().apply {
            arguments = args(userId, filePath, fileName)
        }
    }
}
