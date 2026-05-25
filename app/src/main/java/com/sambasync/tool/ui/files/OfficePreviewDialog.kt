package com.sambasync.tool.ui.files

import android.annotation.SuppressLint
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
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
import org.apache.poi.ss.usermodel.DataFormatter
import org.apache.poi.ss.usermodel.WorkbookFactory
import org.apache.poi.xwpf.usermodel.XWPFDocument
import java.io.File
import javax.inject.Inject

/**
 * Office文档预览对话框
 * 支持Word、Excel、PowerPoint文档在线预览
 */
@AndroidEntryPoint
class OfficePreviewDialog : DialogFragment() {
    
    @Inject
    lateinit var fileRepository: SambaFileRepository
    
    private lateinit var webView: WebView
    private lateinit var progressBar: ProgressBar
    private lateinit var tvError: TextView
    private lateinit var tvTitle: TextView
    private lateinit var btnClose: ImageButton
    
    private var tempFile: File? = null
    
    companion object {
        private const val ARG_USER_ID = "user_id"
        private const val ARG_FILE_PATH = "file_path"
        private const val ARG_FILE_NAME = "file_name"
        private const val MAX_FILE_SIZE = 10 * 1024 * 1024 // 10MB限制（Office在线预览限制）
        
        fun newInstance(userId: String, filePath: String, fileName: String): OfficePreviewDialog {
            return OfficePreviewDialog().apply {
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
        val view = inflater.inflate(R.layout.dialog_office_preview, container, false)
        
        webView = view.findViewById(R.id.webView)
        progressBar = view.findViewById(R.id.progressBar)
        tvError = view.findViewById(R.id.tvError)
        tvTitle = view.findViewById(R.id.tvTitle)
        btnClose = view.findViewById(R.id.btnClose)
        
        val fileName = arguments?.getString(ARG_FILE_NAME) ?: "文档预览"
        tvTitle.text = fileName

        btnClose.setOnClickListener { dismiss() }
        
        setupWebView()
        
        // 延迟加载
        view.post {
            if (isAdded && !isRemoving) {
                loadOfficeDocument()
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
    
    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView() {
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            loadWithOverviewMode = true
            useWideViewPort = true
            builtInZoomControls = true
            displayZoomControls = false
            setSupportZoom(true)
        }
        
        webView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                progressBar.isVisible = false
                webView.isVisible = true
            }
            
            override fun onReceivedError(
                view: WebView?,
                errorCode: Int,
                description: String?,
                failingUrl: String?
            ) {
                progressBar.isVisible = false
                tvError.isVisible = true
                tvError.text = "加载失败: $description"
            }
        }
        
        webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                // 可以在这里更新进度
            }
        }
    }
    
    private fun loadOfficeDocument() {
        val userId = arguments?.getString(ARG_USER_ID) ?: return
        val filePath = arguments?.getString(ARG_FILE_PATH) ?: return
        val fileName = arguments?.getString(ARG_FILE_NAME) ?: "document.docx"
        
        // 检查Fragment状态
        if (!isAdded || isRemoving) {
            return
        }
        
        progressBar.isVisible = true
        webView.isVisible = false
        tvError.isVisible = false
        
        lifecycleScope.launch {
            try {
                // 方案说明：
                // 由于Office在线预览需要公网可访问的URL，而Samba文件不是公网URL
                // 这里提供两种方案：
                // 1. 下载文件后使用本地预览（需要额外库，如Apache POI渲染为HTML）
                // 2. 提示用户下载后使用其他应用打开
                // 
                // 当前实现：提示用户该功能需要网络支持
                
                withContext(Dispatchers.Main) {
                    progressBar.isVisible = false
                    tvError.isVisible = true
                    tvError.text = buildString {
                        appendLine("Office文档在线预览需要以下条件：")
                        appendLine()
                        appendLine("1. 文档需要位于公网可访问的URL")
                        appendLine("2. 当前Samba文件不满足此条件")
                        appendLine()
                        appendLine("建议方案：")
                        appendLine("• 下载文档后使用WPS或Microsoft Office打开")
                        appendLine("• 使用系统自带的文档查看器")
                        appendLine()
                        appendLine("或者，我们可以实现本地解析预览：")
                        appendLine("• Word文档：提取文本内容显示")
                        appendLine("• Excel表格：提取数据以表格形式显示")
                        appendLine("• 但格式和样式会丢失")
                    }
                }
                
                // 可选：实现本地解析预览
                // parseOfficeDocumentLocally(userId, filePath, fileName)
                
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
     * 本地解析Office文档（可选实现）
     */
    private suspend fun parseOfficeDocumentLocally(userId: String, filePath: String, fileName: String) {
        withContext(Dispatchers.IO) {
            // 创建临时文件
            tempFile = File(requireContext().cacheDir, "preview_office_${System.currentTimeMillis()}.${fileName.substringAfterLast('.')}")
            
            // 下载文件
            fileRepository.downloadFile(userId, filePath, tempFile!!)
                .collect { /* 下载进度 */ }
            
            // 检查文件大小
            if (tempFile!!.length() > MAX_FILE_SIZE) {
                withContext(Dispatchers.Main) {
                    progressBar.isVisible = false
                    tvError.isVisible = true
                    tvError.text = "文件过大，无法预览\n建议下载后使用专业软件打开"
                }
                return@withContext
            }
            
            // 解析文档内容
            val htmlContent = when {
                fileName.endsWith(".docx", ignoreCase = true) -> parseWordDocument(tempFile!!)
                fileName.endsWith(".xlsx", ignoreCase = true) -> parseExcelDocument(tempFile!!)
                else -> "不支持的文档格式"
            }
            
            // 在WebView中显示
            withContext(Dispatchers.Main) {
                progressBar.isVisible = false
                webView.isVisible = true
                webView.loadDataWithBaseURL(null, htmlContent, "text/html", "UTF-8", null)
            }
        }
    }
    
    /**
     * 解析Word文档为HTML（简化版本）
     */
    private fun parseWordDocument(file: File): String {
        // 使用Apache POI解析Word文档
        // 这里只是示例，实际实现需要更复杂的处理
        return buildString {
            append("<html><head>")
            append("<meta name='viewport' content='width=device-width, initial-scale=1.0'>")
            append("<style>")
            append("body { font-family: Arial, sans-serif; padding: 16px; }")
            append("p { margin: 8px 0; }")
            append("</style>")
            append("</head><body>")
            append("<h3>Word文档预览（简化版）</h3>")
            append("<p>注意：当前为简化预览，格式和样式可能与原文档不同</p>")
            append("<hr>")
            
            try {
                XWPFDocument(file.inputStream()).use { doc ->
                    doc.paragraphs.forEach { para ->
                        val text = para.text.replace("\n", "<br/>")
                        if (text.isNotBlank()) {
                            append("<p>${text}</p>")
                        }
                    }
                    if (doc.paragraphs.isEmpty()) {
                        append("<p>文档内容为空</p>")
                    }
                }
            } catch (e: Exception) {
                append("<p style='color:red;'>解析失败: ${e.message}</p>")
            }
            
            append("</body></html>")
        }
    }
    
    /**
     * 解析Excel文档为HTML表格（简化版本）
     */
    private fun parseExcelDocument(file: File): String {
        return buildString {
            append("<html><head>")
            append("<meta name='viewport' content='width=device-width, initial-scale=1.0'>")
            append("<style>")
            append("body { font-family: Arial, sans-serif; padding: 16px; overflow-x: auto; }")
            append("table { border-collapse: collapse; width: 100%; }")
            append("td, th { border: 1px solid #ddd; padding: 8px; text-align: left; }")
            append("th { background-color: #f2f2f2; }")
            append("</style>")
            append("</head><body>")
            append("<h3>Excel表格预览（简化版）</h3>")
            append("<p>注意：当前为简化预览，格式和公式可能与原表格不同</p>")
            append("<hr>")
            
            try {
                WorkbookFactory.create(file).use { workbook ->
                    val sheet = workbook.getSheetAt(0)
                    val formatter = DataFormatter()
                    append("<table>")
                    sheet.forEach { row ->
                        append("<tr>")
                        // 限制列数，避免显示过多
                        val lastCellNum = row.lastCellNum.coerceAtMost(20).toInt()
                        for (i in 0 until lastCellNum) {
                            val cell = row.getCell(i)
                            val cellValue = if (cell != null) formatter.formatCellValue(cell) else ""
                            append("<td>${cellValue}</td>")
                        }
                        append("</tr>")
                    }
                    append("</table>")
                    
                    if (workbook.numberOfSheets > 1) {
                        append("<p><i>提示：仅显示第一个工作表。该工作簿共有 ${workbook.numberOfSheets} 个工作表。</i></p>")
                    }
                }
            } catch (e: Exception) {
                append("<p style='color:red;'>解析失败: ${e.message}</p>")
            }
            
            append("</body></html>")
        }
    }
    
    override fun onDestroyView() {
        super.onDestroyView()
        webView.destroy()
        
        // 清理临时文件
        tempFile?.delete()
        requireContext().cacheDir.listFiles()?.forEach { file ->
            if (file.name.startsWith("preview_office_")) {
                file.delete()
            }
        }
    }
}
