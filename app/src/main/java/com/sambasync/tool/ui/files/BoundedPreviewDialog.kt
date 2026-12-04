package com.sambasync.tool.ui.files

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.text.format.Formatter
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.MimeTypeMap
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ProgressBar
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import androidx.core.view.isVisible
import androidx.fragment.app.DialogFragment
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.sambasync.tool.R
import com.sambasync.tool.core.samba.PreviewKind
import com.sambasync.tool.data.repository.SambaFileRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale
import javax.inject.Inject

internal fun officeViewIntent(context: Context, file: File, displayName: String): Intent {
    val uri = FileProvider.getUriForFile(context, context.packageName + ".preview", file, displayName)
    val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(displayName.substringAfterLast('.').lowercase(Locale.ROOT))
        ?: "application/octet-stream"
    return Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime).apply {
        clipData = ClipData.newRawUri("文档", uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}

abstract class BoundedPreviewDialog(layout: Int, private val kind: PreviewKind) : DialogFragment(layout) {
    @Inject lateinit var repository: SambaFileRepository
    protected val filename: String get() = requireArguments().getString("file_name").orEmpty()
    private var owned: File? = null
    private var external = false
    private val viewer = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        external = false
        owned?.let(repository::releasePreview)
        owned = null
        if (isAdded) dismissAllowingStateLoss()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setStyle(STYLE_NORMAL, R.style.Theme_SambaSync_FullScreenDialog)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        view.findViewById<TextView>(R.id.tvTitle).text = filename
        view.findViewById<ImageButton>(R.id.btnClose).setOnClickListener { dismiss() }
        val uid = requireArguments().getString("user_id") ?: return
        val path = requireArguments().getString("file_path") ?: return
        val progress = view.findViewById<ProgressBar>(R.id.progressBar)
        val error = view.findViewById<TextView>(R.id.tvError)
        fun failure(e: Exception) {
            if (e is CancellationException) throw e
            progress.isVisible = false
            error.isVisible = true
            error.text = when (e) {
                is android.content.ActivityNotFoundException -> "未找到能打开此文档的应用。可从文件页下载。"
                is SecurityException -> "连接或文件授权已变化，请重新选择"
                is java.io.IOException -> if (e.javaClass == java.io.IOException::class.java) e.message
                    else "读取失败，请检查连接或从文件页下载"
                else -> "无法预览，请从文件页下载"
            }
        }
        fun load() {
            progress.isVisible = true
            viewLifecycleOwner.lifecycleScope.launch {
                try {
                    val file = repository.preview(uid, path, kind)
                    owned = file
                    progress.isVisible = false
                    if (kind == PreviewKind.OFFICE) openDocument(file) else showFile(view, file)
                } catch (e: Exception) { failure(e) }
            }
        }
        if (kind == PreviewKind.TEXT || kind == PreviewKind.IMAGE) {
            load()
        } else {
            viewLifecycleOwner.lifecycleScope.launch {
                try {
                    val size = repository.previewSize(uid, path)
                    if (size > kind.limit) throw java.io.IOException("文件超过预览上限，请从文件页下载")
                    progress.isVisible = false
                    val amount = if (size >= 0) Formatter.formatShortFileSize(requireContext(), size)
                        else "最多 " + Formatter.formatShortFileSize(requireContext(), kind.limit)
                    val action = if (kind == PreviewKind.OFFICE) "下载并用其他应用打开" else "下载并播放"
                    val button = MaterialButton(requireContext()).apply { text = "$action · $amount" }
                    (view as FrameLayout).addView(button, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
                    button.setOnClickListener { button.isVisible = false; load() }
                } catch (e: Exception) { failure(e) }
            }
        }
    }

    protected open suspend fun showFile(view: View, file: File) = Unit

    private fun openDocument(file: File) {
        viewer.launch(officeViewIntent(requireContext(), file, filename))
        external = true
        repository.handOffPreview(file)
    }

    override fun onStart() {
        super.onStart()
        dialog?.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    }

    override fun onDestroyView() {
        if (!external) { owned?.let(repository::releasePreview); owned = null }
        super.onDestroyView()
    }

    companion object {
        fun args(userId: String, filePath: String, fileName: String) = Bundle().apply {
            putString("user_id", userId)
            putString("file_path", filePath)
            putString("file_name", fileName)
        }
    }
}
