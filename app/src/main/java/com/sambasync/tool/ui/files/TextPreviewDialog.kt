package com.sambasync.tool.ui.files

import android.view.View
import java.io.File
import androidx.core.view.isVisible
import android.widget.TextView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.sambasync.tool.R
import com.sambasync.tool.core.samba.PreviewKind
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class TextPreviewDialog : BoundedPreviewDialog(R.layout.dialog_text_preview, PreviewKind.TEXT) {
    override suspend fun showFile(view: View, file: File) {
        val text = withContext(Dispatchers.IO) {
            file.inputStream().buffered().use { input ->
                input.mark(3)
                val marker = ByteArray(3)
                val count = input.read(marker)
                input.reset()
                val bom = marker.map { it.toInt() and 255 }
                val charset = when {
                    count >= 2 && bom.take(2) == listOf(255, 254) -> Charsets.UTF_16LE
                    count >= 2 && bom.take(2) == listOf(254, 255) -> Charsets.UTF_16BE
                    else -> Charsets.UTF_8
                }
                input.reader(charset).readText().removePrefix("\uFEFF")
            }
        }
        view.findViewById<TextView>(R.id.tvContent).apply { isVisible = true; this.text = text }
    }
    companion object {
        fun newInstance(userId: String, filePath: String, fileName: String) = TextPreviewDialog().apply {
            arguments = args(userId, filePath, fileName)
        }
    }
}
