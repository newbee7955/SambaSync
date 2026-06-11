package com.sambasync.tool.ui.files

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.AnimationUtils
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.sambasync.tool.R
import com.sambasync.tool.data.model.SambaUser
import com.sambasync.tool.data.model.SmbFileInfo
import com.sambasync.tool.databinding.FragmentFileBrowserBinding
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * 文件浏览Fragment
 * 浏览Samba服务器文件，支持上传/下载/删除等操作
 */
@AndroidEntryPoint
class FileBrowserFragment : Fragment() {
    private var _binding: FragmentFileBrowserBinding? = null
    private val binding get() = _binding!!
    private val viewModel: FileBrowserViewModel by viewModels()
    
    private lateinit var fileAdapter: FileAdapter
    private lateinit var transferLogAdapter: TransferLogAdapter
    private var currentUser: SambaUser? = null
    private var currentPath: String = "/"
    private var users: List<SambaUser> = emptyList()
    private var isFabMenuOpen = false
    
    // 文件选择器
    private val filePickerLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            result.data?.data?.let { uri ->
                currentUser?.let { user ->
                    uploadFileWithUser(uri, user)
                } ?: run {
                    Toast.makeText(requireContext(), "请先选择用户", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
    
    // 多文件选择器
    private val multiFilePickerLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val uris = mutableListOf<Uri>()
            val names = mutableListOf<String>()
            
            result.data?.clipData?.let { clipData ->
                for (i in 0 until clipData.itemCount) {
                    clipData.getItemAt(i).uri?.let { uri ->
                        uris.add(uri)
                        names.add(getFileNameFromUri(uri) ?: "unnamed_$i")
                    }
                }
            } ?: result.data?.data?.let { uri ->
                uris.add(uri)
                names.add(getFileNameFromUri(uri) ?: "unnamed_0")
            }
            
            if (uris.isNotEmpty()) {
                currentUser?.let { user ->
                    if (uris.size == 1) {
                        uploadFileWithUser(uris[0], user)
                    } else {
                        Toast.makeText(requireContext(), "开始上传 ${uris.size} 个文件", Toast.LENGTH_SHORT).show()
                        viewModel.uploadFiles(user.userId, currentPath, uris, names)
                    }
                } ?: run {
                    Toast.makeText(requireContext(), "请先选择用户", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    // 下载目录选择器
    private val downloadDirPickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri: Uri? ->
        uri?.let {
            // 记录选择的目录并执行下载
            val selectedFile: SmbFileInfo? = pendingDownloadFile
            if (selectedFile != null) {
                executeDownload(selectedFile, it)
                pendingDownloadFile = null
            } else if (pendingDownloadFiles != null) {
                executeBatchDownload(pendingDownloadFiles!!, it)
                pendingDownloadFiles = null
            }
        }
    }

    private var pendingDownloadFile: SmbFileInfo? = null
    private var pendingDownloadFiles: List<SmbFileInfo>? = null

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentFileBrowserBinding.inflate(inflater, container, false)
        return binding.root
    }
    
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        setupUI()
        observeData()
    }
    
    private fun setupUI() {
        // 设置RecyclerView
        fileAdapter = FileAdapter(
            onItemClick = { file ->
                if (file.isDirectory) {
                    // 进入目录
                    navigateToDirectory(file.filePath)
                } else {
                    // 显示文件详情或下载
                    showFileOptions(file)
                }
            },
            onItemLongClick = { file ->
                // 长按进入选择模式
                fileAdapter.enterSelectionMode()
                showBottomActionBar(true)
                updateSelectionCount()
                true
            },
            onSelectionChanged = { count ->
                updateSelectionCount(count)
            }
        )
        
        binding.recyclerView.apply {
            layoutManager = LinearLayoutManager(requireContext())
            adapter = fileAdapter
            layoutAnimation = AnimationUtils.loadLayoutAnimation(context, R.anim.item_animation_fall_down)
        }

        // 设置传输历史列表
        transferLogAdapter = TransferLogAdapter()
        binding.rvTransferHistory.apply {
            layoutManager = LinearLayoutManager(requireContext())
            adapter = transferLogAdapter
        }
        
        // 按钮点击事件
        binding.btnBack.setOnClickListener { navigateBack() }
        binding.btnRoot.setOnClickListener { navigateToRoot() }
        binding.btnRefresh.setOnClickListener { refreshCurrentDirectory() }

        binding.btnTransferHistory.setOnClickListener {
            showTransferHistory(true)
        }

        binding.btnCloseHistory.setOnClickListener {
            showTransferHistory(false)
        }
        
        // FAB菜单点击事件
        binding.fabMenu.setOnClickListener {
            toggleFabMenu()
        }
        
        binding.fabCreateFolder.setOnClickListener {
            toggleFabMenu()
            showCreateFolderDialog()
        }
        
        binding.fabUploadFile.setOnClickListener {
            toggleFabMenu()
            showUploadOptions()
        }
        
        // 底部操作栏按钮
        binding.btnSelectAll.setOnClickListener {
            fileAdapter.selectAll()
            updateSelectionCount()
        }
        
        binding.btnDownload.setOnClickListener {
            downloadSelectedFiles()
        }
        
        binding.btnDelete.setOnClickListener {
            deleteSelectedFiles()
        }
        
        binding.btnCancel.setOnClickListener {
            fileAdapter.exitSelectionMode()
            showBottomActionBar(false)
        }
    }
    
    private fun observeData() {
        // 观察用户列表
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.users.collectLatest { userList ->
                users = userList
                setupUserSpinner(userList)
            }
        }
        
        // 观察文件列表
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.files.collectLatest { files ->
                fileAdapter.submitList(files)
                // 只有在有用户且不在加载时，才显示空状态
                if (users.isNotEmpty()) {
                    binding.tvEmpty.text = getString(R.string.file_list_empty)
                    binding.tvEmpty.isVisible = files.isEmpty() && !binding.progressBar.isVisible
                    binding.recyclerView.isVisible = files.isNotEmpty()
                }
            }
        }
        
        // 观察加载状态
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.isLoading.collectLatest { isLoading ->
                binding.progressBar.isVisible = isLoading
            }
        }

        // 观察传输历史记录
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.operationLogs.collectLatest { logs ->
                transferLogAdapter.submitLogs(logs)
            }
        }
        
        // 观导 UI状态
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.uiState.collectLatest { state ->
                when (state) {
                    is FileBrowserViewModel.UiState.Error -> {
                        // 显示详细错误信息
                        Toast.makeText(requireContext(), state.message, Toast.LENGTH_LONG).show()
                        Log.e(TAG, "加载文件错误: ${state.message}")
                                        
                        // 在空状态也显示错误信息
                        if (users.isNotEmpty()) {
                            binding.tvEmpty.text = "加载失败: ${state.message}"
                            binding.tvEmpty.isVisible = true
                            binding.recyclerView.isVisible = false
                        }
                                        
                        viewModel.resetUiState()
                    }
                    is FileBrowserViewModel.UiState.Success -> {
                        // 显示成功消息(支持多行)
                        binding.progressBar.isVisible = false
                        binding.layoutTransferProgress.isVisible = false
                        
                        MaterialAlertDialogBuilder(requireContext())
                            .setTitle("操作完成")
                            .setMessage(state.message)
                            .setIcon(R.drawable.ic_checkbox_checked)
                            .setPositiveButton("确定", null)
                            .show()
                        viewModel.resetUiState()
                        // 刷新列表
                        refreshCurrentDirectory()
                    }
                    is FileBrowserViewModel.UiState.Progress -> {
                        // 隐藏加载圆圈，显示顶部传输进度条
                        binding.progressBar.isVisible = false
                        binding.layoutTransferProgress.isVisible = true
                        binding.transferProgressBar.progress = state.percentage
                        binding.tvTransferStatus.text = state.message
                        
                        if (state.percentage % 20 == 0) { 
                             Log.d(TAG, "传输进度: ${state.message}")
                        }
                    }
                    is FileBrowserViewModel.UiState.Idle -> {
                        binding.progressBar.isVisible = false
                        binding.layoutTransferProgress.isVisible = false
                    }
                    else -> {
                        binding.progressBar.isVisible = false
                        binding.layoutTransferProgress.isVisible = false
                    }
                }
            }
        }
    }
    
    private fun setupUserSpinner(userList: List<SambaUser>) {
        if (userList.isEmpty()) {
            binding.tvEmpty.text = getString(R.string.file_browser_no_user)
            binding.tvEmpty.isVisible = true
            binding.recyclerView.isVisible = false
            // 隐藏操作区域
            binding.spinnerUser.isEnabled = false
            binding.btnBack.isEnabled = false
            binding.btnRoot.isEnabled = false
            binding.btnRefresh.isEnabled = false
            return
        }
        
        // 有用户时，启用操作区域
        binding.spinnerUser.isEnabled = true
        binding.btnBack.isEnabled = true
        binding.btnRoot.isEnabled = true
        binding.btnRefresh.isEnabled = true
        
        val userNames = userList.map { it.userAlias }
        val adapter = ArrayAdapter(
            requireContext(),
            android.R.layout.simple_spinner_item,
            userNames
        ).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        
        binding.spinnerUser.adapter = adapter
        binding.spinnerUser.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                currentUser = userList[position]
                navigateToRoot()
            }
            
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
    }
    
    private fun navigateToDirectory(path: String) {
        currentPath = path
        // 显示路径时移除SMB URL前缀，只保留路径部分
        val user = currentUser
        val displayPath = if (user != null && path.startsWith("smb://")) {
            // 移除 smb://server:port/ 部分
            path.substringAfter("smb://${user.serverAddress}:${user.serverPort}/", path)
        } else {
            path
        }
        binding.tvCurrentPath.text = displayPath.ifEmpty { "/" }
        loadFiles()
    }
    
    private fun navigateBack() {
        val user = currentUser ?: return
        val rootPath = if (user.defaultSharePath?.isNotEmpty() == true) {
            "smb://${user.serverAddress}:${user.serverPort}/${user.defaultSharePath?.trim('/')}/"
        } else {
            "smb://${user.serverAddress}:${user.serverPort}/"
        }
        
        if (currentPath == rootPath) {
            Toast.makeText(requireContext(), "已在根目录", Toast.LENGTH_SHORT).show()
            return
        }
        
        // 移除末尾的 /
        val trimmedPath = currentPath.trimEnd('/')
        // 获取父目录
        val parentPath = trimmedPath.substringBeforeLast('/', "")
        
        if (parentPath.isEmpty() || parentPath == "smb:") {
            navigateToRoot()
        } else {
            navigateToDirectory("$parentPath/")
        }
    }
    
    private fun navigateToRoot() {
        val user = currentUser ?: return
        // 构建完整的SMB URL
        val sharePath = user.defaultSharePath?.trim('/') ?: ""
        currentPath = if (sharePath.isNotEmpty()) {
            "smb://${user.serverAddress}:${user.serverPort}/$sharePath/"
        } else {
            "smb://${user.serverAddress}:${user.serverPort}/"
        }
        
        // 调试日志
        Log.d(TAG, "navigateToRoot: user=${user.userAlias}, server=${user.serverAddress}, sharePath=$sharePath")
        Log.d(TAG, "navigateToRoot: 构建的完整URL=$currentPath")
        
        binding.tvCurrentPath.text = sharePath.ifEmpty { "/" }
        loadFiles()
    }
    
    private fun refreshCurrentDirectory() {
        loadFiles()
    }
    
    private fun loadFiles() {
        val user = currentUser
        if (user == null) {
            Toast.makeText(requireContext(), "请先选择用户", Toast.LENGTH_SHORT).show()
            return
        }
        
        Log.d(TAG, "loadFiles: userId=${user.userId}, currentPath=$currentPath")
        viewModel.loadFiles(user.userId, currentPath)
    }
    
    private fun showFileOptions(file: SmbFileInfo) {
        // 根据文件类型显示不同的选项
        val isImage = isImageFile(file)
        val isVideo = isVideoFile(file)
        val isAudio = isAudioFile(file)
        val isText = isTextFile(file)
        val isOffice = isOfficeFile(file)

        val options = mutableListOf<String>()
        if (isImage || isVideo || isAudio || isText || isOffice) {
            options.add("预览")
        }
        options.addAll(listOf("下载", "重命名", "删除", "详情", "取消"))

        MaterialAlertDialogBuilder(requireContext())
            .setTitle(file.fileName)
            .setItems(options.toTypedArray()) { _, which ->
                val baseOffset = if (isImage || isVideo || isAudio || isText || isOffice) 1 else 0
                when (which) {
                    0 -> if (baseOffset == 1) previewFile(file) else downloadFile(file)
                    1 -> if (baseOffset == 1) downloadFile(file) else showRenameDialog(file)
                    2 -> if (baseOffset == 1) showRenameDialog(file) else deleteFile(file)
                    3 -> if (baseOffset == 1) deleteFile(file) else showFileDetails(file)
                    4 -> if (baseOffset == 1) showFileDetails(file) else {}
                }
            }
            .show()
    }

    /**
     * 显示重命名对话框
     */
    private fun showRenameDialog(file: SmbFileInfo) {
        val user = currentUser ?: return

        val editText = EditText(requireContext()).apply {
            setText(file.fileName)
            setSelection(file.fileName.length) // 选中全部文本
        }

        MaterialAlertDialogBuilder(requireContext())
            .setTitle("重命名")
            .setMessage("请输入新名称")
            .setView(editText)
            .setPositiveButton("确定") { _, _ ->
                val newName = editText.text.toString().trim()
                if (newName.isEmpty()) {
                    Toast.makeText(requireContext(), "名称不能为空", Toast.LENGTH_SHORT).show()
                } else if (newName == file.fileName) {
                    Toast.makeText(requireContext(), "名称未改变", Toast.LENGTH_SHORT).show()
                } else {
                    viewModel.renameFile(user.userId, file, newName, currentPath)
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }
    
    private fun showFileDetails(file: SmbFileInfo) {
        val details = buildString {
            append("文件名: ${file.fileName}\n")
            append("大小: ${file.getFormattedSize()}\n")
            append("修改时间: ${java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date(file.lastModified))}\n")
            append("路径: ${file.filePath}\n")
            if (file.md5Checksum != null) {
                append("MD5: ${file.md5Checksum}\n")
            }
            append("可读: ${if (file.canRead) "是" else "否"}\n")
            append("可写: ${if (file.canWrite) "是" else "否"}")
        }
        
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("文件详情")
            .setMessage(details)
            .setPositiveButton("确定", null)
            .show()
    }
    
    private fun downloadFile(file: SmbFileInfo) {
        val user = currentUser ?: return
        
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("下载文件")
            .setMessage("请选择保存位置")
            .setPositiveButton("选择文件夹") { _, _ ->
                pendingDownloadFile = file
                downloadDirPickerLauncher.launch(null)
            }
            .setNeutralButton("默认下载目录") { _, _ ->
                Toast.makeText(requireContext(), "开始下载: ${file.fileName}", Toast.LENGTH_SHORT).show()
                viewModel.downloadFile(user.userId, file)
            }
            .setNegativeButton("取消", null)
            .show()
    }
    
    private fun executeDownload(file: SmbFileInfo, uri: Uri) {
        val user = currentUser ?: return
        // 注意：这里需要处理 Uri 到 File 的转换，或者让 ViewModel 支持 Uri
        // 为了简化，我们暂时打印路径并使用默认方式，或者尝试从 Uri 获取 File
        // 在 Android 中，通常下载到 Uri 指定的位置需要用到 DocumentFile 和 ContentResolver
        // 这里我们尝试通过 Uri 获取路径，如果失败则使用默认
        val path = uri.path ?: ""
        val localDir = if (path.isNotEmpty()) java.io.File(path) else null
        
        Toast.makeText(requireContext(), "开始下载到: $path", Toast.LENGTH_SHORT).show()
        viewModel.downloadFile(user.userId, file, localDir)
    }
    
    private fun downloadSelectedFiles() {
        val selectedFiles = fileAdapter.getSelectedItems()
        if (selectedFiles.isEmpty()) {
            Toast.makeText(requireContext(), "请先选择文件", Toast.LENGTH_SHORT).show()
            return
        }
        
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("批量下载")
            .setMessage("已选择 ${selectedFiles.size} 个文件，请选择保存位置")
            .setPositiveButton("选择文件夹") { _, _ ->
                pendingDownloadFiles = selectedFiles
                downloadDirPickerLauncher.launch(null)
            }
            .setNeutralButton("默认下载目录") { _, _ ->
                val user = currentUser ?: return@setNeutralButton
                Toast.makeText(requireContext(), "开始下载 ${selectedFiles.size} 个文件", Toast.LENGTH_SHORT).show()
                viewModel.downloadFiles(user.userId, selectedFiles)
                fileAdapter.exitSelectionMode()
                showBottomActionBar(false)
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun executeBatchDownload(files: List<SmbFileInfo>, uri: Uri) {
        val user = currentUser ?: return
        val path = uri.path ?: ""
        val localDir = if (path.isNotEmpty()) java.io.File(path) else null

        Toast.makeText(requireContext(), "开始批量下载到: $path", Toast.LENGTH_SHORT).show()
        viewModel.downloadFiles(user.userId, files, localDir)
        
        fileAdapter.exitSelectionMode()
        showBottomActionBar(false)
    }
    
    private fun deleteFile(file: SmbFileInfo) {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("删除文件")
            .setMessage("确定要删除 ${file.fileName} 吗？")
            .setPositiveButton("删除") { _, _ ->
                val user = currentUser ?: return@setPositiveButton
                viewModel.deleteFile(user.userId, file)
            }
            .setNegativeButton("取消", null)
            .show()
    }
    
    private fun deleteSelectedFiles() {
        val selectedFiles = fileAdapter.getSelectedItems()
        if (selectedFiles.isEmpty()) {
            Toast.makeText(requireContext(), "请先选择文件", Toast.LENGTH_SHORT).show()
            return
        }
        
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("删除文件")
            .setMessage(getString(R.string.file_delete_confirm, selectedFiles.size))
            .setPositiveButton("删除") { _, _ ->
                val user = currentUser ?: return@setPositiveButton
                viewModel.deleteFiles(user.userId, selectedFiles)
                fileAdapter.exitSelectionMode()
                showBottomActionBar(false)
            }
            .setNegativeButton("取消", null)
            .show()
    }
    
    private fun showBottomActionBar(show: Boolean) {
        binding.bottomActionBar.isVisible = show
    }
    
    private fun updateSelectionCount(count: Int = -1) {
        val finalCount = if (count >= 0) count else fileAdapter.getSelectedCount()
        binding.tvSelectionCount.text = "已选择 $finalCount 项"
    }
    
    /**
     * 预览文件（图片/视频/音频/文本/Office文档）
     */
    private fun previewFile(file: SmbFileInfo) {
        val user = currentUser ?: return
        
        when {
            isImageFile(file) -> {
                // 预览图片
                Toast.makeText(requireContext(), "正在加载图片...", Toast.LENGTH_SHORT).show()
                ImagePreviewDialog.newInstance(user.userId, file.filePath, file.fileName)
                    .show(childFragmentManager, "ImagePreviewDialog")
            }
            isVideoFile(file) -> {
                // 预览视频
                Toast.makeText(requireContext(), "正在加载视频...", Toast.LENGTH_SHORT).show()
                VideoPreviewDialog.newInstance(user.userId, file.filePath, file.fileName)
                    .show(childFragmentManager, "VideoPreviewDialog")
            }
            isAudioFile(file) -> {
                // 预览音频
                Toast.makeText(requireContext(), "正在加载音频...", Toast.LENGTH_SHORT).show()
                AudioPreviewDialog.newInstance(user.userId, file.filePath, file.fileName)
                    .show(childFragmentManager, "AudioPreviewDialog")
            }
            isTextFile(file) -> {
                // 预览文本
                Toast.makeText(requireContext(), "正在加载文本...", Toast.LENGTH_SHORT).show()
                TextPreviewDialog.newInstance(user.userId, file.filePath, file.fileName)
                    .show(childFragmentManager, "TextPreviewDialog")
            }
            isOfficeFile(file) -> {
                // 预览Office文档
                Toast.makeText(requireContext(), "正在加载Office文档...", Toast.LENGTH_SHORT).show()
                OfficePreviewDialog.newInstance(user.userId, file.filePath, file.fileName)
                    .show(childFragmentManager, "OfficePreviewDialog")
            }
            else -> {
                Toast.makeText(requireContext(), "不支持预览此文件类型", Toast.LENGTH_SHORT).show()
            }
        }
    }
    
    /**
     * 判断是否为图片文件
     */
    private fun isImageFile(file: SmbFileInfo): Boolean {
        if (file.isDirectory) return false
        val extension = file.fileName.substringAfterLast('.', "").lowercase()
        return extension in listOf("jpg", "jpeg", "png", "gif", "bmp", "webp")
    }
    
    /**
     * 判断是否为视频文件
     */
    private fun isVideoFile(file: SmbFileInfo): Boolean {
        if (file.isDirectory) return false
        val extension = file.fileName.substringAfterLast('.', "").lowercase()
        return extension in listOf("mp4", "avi", "mkv", "mov", "wmv", "flv", "m4v")
    }

    /**
     * 判断是否为音频文件
     */
    private fun isAudioFile(file: SmbFileInfo): Boolean {
        if (file.isDirectory) return false
        val extension = file.fileName.substringAfterLast('.', "").lowercase()
        return extension in listOf("mp3", "wav", "flac", "aac", "ogg", "m4a", "wma", "opus")
    }
    
    /**
     * 判断是否为文本文件
     */
    private fun isTextFile(file: SmbFileInfo): Boolean {
        if (file.isDirectory) return false
        val extension = file.fileName.substringAfterLast('.', "").lowercase()
        return extension in listOf("txt", "log", "xml", "json", "md", "csv", "html", "htm", "css", "js", "java", "kt", "py", "c", "cpp", "h", "sh", "bat", "ini", "cfg", "conf", "yaml", "yml", "properties")
    }
    
    /**
     * 判断是否为Office文档
     */
    private fun isOfficeFile(file: SmbFileInfo): Boolean {
        if (file.isDirectory) return false
        val extension = file.fileName.substringAfterLast('.', "").lowercase()
        return extension in listOf("doc", "docx", "xls", "xlsx", "ppt", "pptx")
    }
    
    /**
     * 切换FAB菜单的显示状态
     */
    private fun toggleFabMenu() {
        if (isFabMenuOpen) {
            closeFabMenu()
        } else {
            openFabMenu()
        }
    }
    
    /**
     * 打开FAB菜单
     */
    private fun openFabMenu() {
        isFabMenuOpen = true
        binding.fabCreateFolder.isVisible = true
        binding.fabUploadFile.isVisible = true
        
        // 动画效果
        binding.fabMenu.animate().rotation(45f).setDuration(200).start()
        
        binding.fabCreateFolder.animate()
            .translationY(-resources.getDimension(R.dimen.fab_margin_1))
            .alpha(1f)
            .setDuration(200)
            .start()
        
        binding.fabUploadFile.animate()
            .translationY(-resources.getDimension(R.dimen.fab_margin_2))
            .alpha(1f)
            .setDuration(200)
            .start()
    }
    
    /**
     * 关闭FAB菜单
     */
    private fun closeFabMenu() {
        isFabMenuOpen = false
        
        // 动画效果
        binding.fabMenu.animate().rotation(0f).setDuration(200).start()
        
        binding.fabCreateFolder.animate()
            .translationY(0f)
            .alpha(0f)
            .setDuration(200)
            .withEndAction {
                binding.fabCreateFolder.isVisible = false
            }
            .start()
        
        binding.fabUploadFile.animate()
            .translationY(0f)
            .alpha(0f)
            .setDuration(200)
            .withEndAction {
                binding.fabUploadFile.isVisible = false
            }
            .start()
    }
    
    /**
     * 显示创建文件夹对话框
     */
    private fun showCreateFolderDialog() {
        val user = currentUser
        if (user == null) {
            Toast.makeText(requireContext(), "请先选择用户", Toast.LENGTH_SHORT).show()
            return
        }
        
        val input = EditText(requireContext()).apply {
            hint = getString(R.string.folder_name_hint)
            setPadding(48, 24, 48, 24)
        }
        
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(getString(R.string.create_folder))
            .setView(input)
            .setPositiveButton("确定") { _, _ ->
                val folderName = input.text.toString().trim()
                if (folderName.isEmpty()) {
                    Toast.makeText(requireContext(), "请输入文件夹名称", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                
                if (folderName.contains("/") || folderName.contains("\\")) {
                    Toast.makeText(requireContext(), "文件夹名称不能包含 / 或 \\ 符号", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                
                createFolder(folderName)
            }
            .setNegativeButton("取消", null)
            .show()
    }
    
    /**
     * 创建文件夹
     */
    private fun createFolder(folderName: String) {
        val user = currentUser ?: return
        
        // 构建完整的远程路径
        val folderPath = buildRemoteFolderPath(currentPath, folderName)
        
        Log.d(TAG, "创建文件夹: folderName=$folderName, currentPath=$currentPath, folderPath=$folderPath")
        Toast.makeText(requireContext(), "正在创建文件夹...", Toast.LENGTH_SHORT).show()
        viewModel.createFolder(user.userId, folderPath)
    }
    
    /**
     * 构建远程文件夹路径
     */
    private fun buildRemoteFolderPath(currentPath: String, folderName: String): String {
        // 确保路径以 / 结尾
        val normalizedPath = if (currentPath.endsWith("/")) {
            currentPath
        } else {
            "$currentPath/"
        }
        
        // 添加文件夹名称，并确保以 / 结尾（SMB协议目录必须以 / 结尾）
        return "${normalizedPath}${folderName}/"
    }
    
    /**
     * 显示上传选项
     */
    private fun showUploadOptions() {
        val user = currentUser
        if (user == null) {
            Toast.makeText(requireContext(), "请先选择用户", Toast.LENGTH_SHORT).show()
            return
        }
        
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("上传文件")
            .setItems(arrayOf("选择单个文件", "选择多个文件")) { _, which ->
                when (which) {
                    0 -> openSingleFilePicker()
                    1 -> openMultiFilePicker()
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }
    
    /**
     * 打开单文件选择器
     */
    private fun openSingleFilePicker() {
        val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
            type = "*/*"
            addCategory(Intent.CATEGORY_OPENABLE)
        }
        filePickerLauncher.launch(intent)
    }
    
    /**
     * 打开多文件选择器
     */
    private fun openMultiFilePicker() {
        val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
            type = "*/*"
            addCategory(Intent.CATEGORY_OPENABLE)
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }
        multiFilePickerLauncher.launch(intent)
    }
    
    /**
     * 上传文件
     */
    private fun uploadFileWithUser(uri: Uri, user: SambaUser) {
        // 检查Fragment和Context是否仍然有效
        if (!isAdded || context == null) {
            Log.w(TAG, "Fragment未添加或Context无效，无法上传文件")
            return
        }
        
        try {
            val fileName = getFileNameFromUri(uri) ?: "unnamed_file"
            
            // 验证URI是否有效
            val inputStream = try {
                requireContext().contentResolver.openInputStream(uri)
            } catch (e: Exception) {
                if (isAdded && context != null) {
                    Toast.makeText(requireContext(), "无法访问所选文件: ${e.message}", Toast.LENGTH_LONG).show()
                }
                return
            }
            
            // 确保输入流可以正常读取
            try {
                requireContext().contentResolver.openInputStream(uri).use { stream ->
                    // 尝试读取一个字节来验证流是否可用
                    val peekByte = stream?.read()
                    if (peekByte == -1) {
                        if (isAdded && context != null) {
                            Toast.makeText(requireContext(), "所选文件为空或无法读取", Toast.LENGTH_LONG).show()
                        }
                        return
                    }
                }
            } catch (e: Exception) {
                if (isAdded && context != null) {
                    Toast.makeText(requireContext(), "验证文件时出错: ${e.message}", Toast.LENGTH_LONG).show()
                }
                return
            }
            
            if (isAdded && context != null) {
                Toast.makeText(requireContext(), "正在上传: $fileName", Toast.LENGTH_SHORT).show()
            }
            viewModel.uploadFile(user.userId, currentPath, uri, fileName)
        } catch (e: Exception) {
            if (isAdded && context != null) {
                Toast.makeText(requireContext(), "上传失败: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }
    
    /**
     * 上传文件（使用当前选中的用户）
     */
    private fun uploadFile(uri: Uri) {
        val user = currentUser
        if (user == null) {
            if (isAdded && context != null) {
                Toast.makeText(requireContext(), "请先选择用户", Toast.LENGTH_SHORT).show()
            }
            return
        }
        
        // 检查Fragment和Context是否仍然有效
        if (!isAdded || context == null) {
            Log.w(TAG, "Fragment未添加或Context无效，无法上传文件")
            return
        }
        
        try {
            val fileName = getFileNameFromUri(uri) ?: "unnamed_file"
            
            // 验证URI是否有效
            val inputStream = try {
                requireContext().contentResolver.openInputStream(uri)
            } catch (e: Exception) {
                if (isAdded && context != null) {
                    Toast.makeText(requireContext(), "无法访问所选文件: ${e.message}", Toast.LENGTH_LONG).show()
                }
                return
            }
            
            // 确保输入流可以正常读取
            try {
                requireContext().contentResolver.openInputStream(uri).use { stream ->
                    // 尝试读取一个字节来验证流是否可用
                    val peekByte = stream?.read()
                    if (peekByte == -1) {
                        if (isAdded && context != null) {
                            Toast.makeText(requireContext(), "所选文件为空或无法读取", Toast.LENGTH_LONG).show()
                        }
                        return
                    }
                }
            } catch (e: Exception) {
                if (isAdded && context != null) {
                    Toast.makeText(requireContext(), "验证文件时出错: ${e.message}", Toast.LENGTH_LONG).show()
                }
                return
            }
            
            if (isAdded && context != null) {
                Toast.makeText(requireContext(), "正在上传: $fileName", Toast.LENGTH_SHORT).show()
            }
            viewModel.uploadFile(user.userId, currentPath, uri, fileName)
        } catch (e: Exception) {
            if (isAdded && context != null) {
                Toast.makeText(requireContext(), "上传失败: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }
    
    /**
     * 从 URI 获取文件名
     */
    private fun getFileNameFromUri(uri: Uri): String? {
        var fileName: String? = null
        try {
            requireContext().contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val nameIndex = cursor.getColumnIndexOrThrow(android.provider.OpenableColumns.DISPLAY_NAME)
                if (cursor.moveToFirst() && nameIndex >= 0) {
                    fileName = cursor.getString(nameIndex)?.takeIf { it.isNotBlank() }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "获取文件名失败: ${e.message}", e)
        }
        
        return fileName ?: uri.lastPathSegment?.substringAfterLast("/", "unnamed_file")
    }

    /**
     * 显示或隐藏传输历史记录
     */
    private fun showTransferHistory(show: Boolean) {
        if (show) {
            binding.layoutTransferHistory.isVisible = true
            binding.layoutTransferHistory.alpha = 0f
            binding.layoutTransferHistory.translationY = 100f
            binding.layoutTransferHistory.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(300)
                .start()
        } else {
            binding.layoutTransferHistory.animate()
                .alpha(0f)
                .translationY(100f)
                .setDuration(300)
                .withEndAction {
                    binding.layoutTransferHistory.isVisible = false
                }
                .start()
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        if (isFabMenuOpen) {
            closeFabMenu()
        }
        _binding = null
    }
    
    companion object {
        private const val TAG = "FileBrowserFragment"
    }
}
