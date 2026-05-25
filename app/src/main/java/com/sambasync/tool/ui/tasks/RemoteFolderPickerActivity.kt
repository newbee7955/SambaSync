package com.sambasync.tool.ui.tasks

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.sambasync.tool.databinding.ActivityRemoteFolderPickerBinding
import com.sambasync.tool.ui.files.FileBrowserViewModel
import com.sambasync.tool.ui.files.FileAdapter
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch

/**
 * 远程文件夹选择器Activity
 * 用于在同步任务中选择Samba服务器上的文件夹
 */
@AndroidEntryPoint
class RemoteFolderPickerActivity : AppCompatActivity() {
    
    private lateinit var binding: ActivityRemoteFolderPickerBinding
    private val viewModel: FileBrowserViewModel by viewModels()
    private lateinit var fileAdapter: FileAdapter
    
    private var userId: String = ""
    private var userAlias: String = ""
    private var serverAddress: String = ""
    private var serverPort: Int = 445
    private var defaultSharePath: String = ""
    private var currentPath: String = "/"
    private val pathHistory = mutableListOf<String>()
    
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityRemoteFolderPickerBinding.inflate(layoutInflater)
        setContentView(binding.root)
        
        // 获取传递的参数
        userId = intent.getStringExtra("user_id") ?: ""
        userAlias = intent.getStringExtra("user_alias") ?: ""
        serverAddress = intent.getStringExtra("server_address") ?: ""
        serverPort = intent.getIntExtra("server_port", 445)
        defaultSharePath = intent.getStringExtra("default_share_path") ?: ""
        val inputPath = intent.getStringExtra("current_path") ?: ""
        
        android.util.Log.d("RemoteFolderPicker", "=== 接收到的参数 ===")
        android.util.Log.d("RemoteFolderPicker", "userId: $userId")
        android.util.Log.d("RemoteFolderPicker", "userAlias: $userAlias")
        android.util.Log.d("RemoteFolderPicker", "serverAddress: $serverAddress")
        android.util.Log.d("RemoteFolderPicker", "serverPort: $serverPort")
        android.util.Log.d("RemoteFolderPicker", "defaultSharePath: $defaultSharePath")
        android.util.Log.d("RemoteFolderPicker", "inputPath: $inputPath")
        
        if (userId.isEmpty()) {
            Toast.makeText(this, "用户ID不能为空", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        
        if (serverAddress.isEmpty()) {
            android.util.Log.e("RemoteFolderPicker", "服务器地址为空！")
            Toast.makeText(this, "服务器地址不能为空，请检查Samba用户配置", Toast.LENGTH_LONG).show()
            finish()
            return
        }
        
        setupToolbar()
        setupUI()
        observeData()
        
        // 初始化路径：构建完整的 SMB 路径
        currentPath = buildInitialPath(inputPath)
        loadFiles(currentPath)
    }
    
    private fun setupToolbar() {
        setSupportActionBar(binding.toolbar)
        supportActionBar?.apply {
            setDisplayHomeAsUpEnabled(true)
            setDisplayShowHomeEnabled(true)
            title = "选择文件夹 - $userAlias"
        }
        
        binding.toolbar.setNavigationOnClickListener {
            finish()
        }
    }
    
    private fun setupUI() {
        // 设置RecyclerView
        fileAdapter = FileAdapter(
            onItemClick = { file ->
                if (file.isDirectory) {
                    // 进入子目录
                    loadFiles(file.filePath)
                }
            },
            onItemLongClick = { file ->
                // 文件夹选择器不支持长按
                true
            }
        )
        
        binding.recyclerView.apply {
            layoutManager = LinearLayoutManager(this@RemoteFolderPickerActivity)
            adapter = fileAdapter
        }
        
        // 返回上级目录按钮
        binding.btnBack.setOnClickListener {
            navigateUp()
        }
        
        // 选择当前目录按钮
        binding.btnSelectCurrent.setOnClickListener {
            selectCurrentFolder()
        }
    }
    
    private fun observeData() {
        lifecycleScope.launch {
            viewModel.files.collect { files ->
                // 只显示文件夹
                val folders = files.filter { it.isDirectory }
                fileAdapter.submitList(folders)
                
                // 显示/隐藏空状态
                if (folders.isEmpty()) {
                    binding.recyclerView.visibility = View.GONE
                    binding.tvEmpty.visibility = View.VISIBLE
                    binding.tvEmpty.text = "当前目录无子文件夹"
                } else {
                    binding.recyclerView.visibility = View.VISIBLE
                    binding.tvEmpty.visibility = View.GONE
                }
            }
        }
        
        lifecycleScope.launch {
            viewModel.uiState.collect { state ->
                when (state) {
                    is FileBrowserViewModel.UiState.Idle -> {
                        binding.progressBar.visibility = View.GONE
                    }
                    is FileBrowserViewModel.UiState.Success -> {
                        binding.progressBar.visibility = View.GONE
                        binding.recyclerView.visibility = View.VISIBLE
                    }
                    is FileBrowserViewModel.UiState.Error -> {
                        binding.progressBar.visibility = View.GONE
                        Toast.makeText(this@RemoteFolderPickerActivity, state.message, Toast.LENGTH_SHORT).show()
                    }
                    is FileBrowserViewModel.UiState.Progress -> {
                        binding.progressBar.visibility = View.VISIBLE
                        // 可以选择是否显示具体的进度百分比
                    }
                    else -> {}
                }
            }
        }
        
        lifecycleScope.launch {
            viewModel.isLoading.collect { isLoading ->
                binding.progressBar.visibility = if (isLoading) View.VISIBLE else View.GONE
            }
        }
    }
    
    /**
     * 选择当前文件夹
     */
    private fun selectCurrentFolder() {
        if (currentPath.isEmpty()) {
            Toast.makeText(this, "请选择一个文件夹", Toast.LENGTH_SHORT).show()
            return
        }
        
        // 转换为相对路径（移除 smb://server:port/ 部分）
        val relativePath = convertToRelativePath(currentPath)
        
        val resultIntent = Intent()
        resultIntent.putExtra("selected_path", relativePath)
        setResult(Activity.RESULT_OK, resultIntent)
        finish()
    }
    
    /**
     * 将完整 SMB 路径转换为相对路径
     * 例如: smb://192.168.1.1/sync/test -> /sync/test
     */
    private fun convertToRelativePath(smbPath: String): String {
        if (!smbPath.startsWith("smb://")) {
            return smbPath
        }
        
        try {
            // 移除 smb:// 前缀
            val withoutProtocol = smbPath.substringAfter("smb://")
            // 移除服务器地址和端口
            val pathPart = withoutProtocol.substringAfter('/', "")
            // 确保以 / 开头
            return if (pathPart.startsWith("/")) pathPart else "/$pathPart"
        } catch (e: Exception) {
            android.util.Log.e("RemoteFolderPicker", "Failed to convert path: $smbPath", e)
            return smbPath
        }
    }
    
    /**
     * 加载文件列表
     */
    private fun loadFiles(path: String) {
        // 保存到历史记录
        if (pathHistory.isEmpty() || pathHistory.last() != path) {
            pathHistory.add(path)
        }
        
        currentPath = path
        updatePathDisplay()
        viewModel.loadFiles(userId, path)
    }
    
    /**
     * 返回上级目录
     */
    private fun navigateUp() {
        android.util.Log.d("RemoteFolderPicker", "navigateUp: currentPath=$currentPath")
        
        // 计算父目录路径
        val parentPath = getParentPath(currentPath)
        android.util.Log.d("RemoteFolderPicker", "navigateUp: parentPath=$parentPath")
        
        if (parentPath == null) {
            // 已经在共享根目录，无法再返回
            android.util.Log.d("RemoteFolderPicker", "已在共享根目录，无法返回")
            Toast.makeText(this, "已到达共享根目录", Toast.LENGTH_SHORT).show()
            return
        }
        
        // 更新历史记录
        if (pathHistory.isNotEmpty() && pathHistory.last() == currentPath) {
            pathHistory.removeAt(pathHistory.size - 1)
        }
        
        currentPath = parentPath
        if (pathHistory.isEmpty() || pathHistory.last() != parentPath) {
            pathHistory.add(parentPath)
        }
        
        updatePathDisplay()
        viewModel.loadFiles(userId, parentPath)
    }
    
    /**
     * 获取父目录路径
     * @return 父目录路径，如果已经在共享根目录则返回null
     */
    private fun getParentPath(path: String): String? {
        if (!path.startsWith("smb://")) {
            return null
        }
        
        // 移除末尾的 /
        val cleanPath = path.trimEnd('/')
        
        // 解析路径: smb://server:port/share/folder/subfolder
        // 找到服务器部分结束的位置
        val protocolEnd = "smb://".length
        val pathAfterProtocol = cleanPath.substring(protocolEnd)
        
        // 找到第一个 / （共享名开始）
        val firstSlashIndex = pathAfterProtocol.indexOf('/')
        if (firstSlashIndex == -1) {
            // 没有共享路径，已经是根
            return null
        }
        
        // 服务器部分 (如 111.229.236.242:22445)
        val serverPart = pathAfterProtocol.substring(0, firstSlashIndex)
        // 共享及子目录部分 (如 sync/folder/subfolder)
        val sharePath = pathAfterProtocol.substring(firstSlashIndex + 1)
        
        // 如果共享路径中没有 /，说明已经在共享根目录
        val lastSlashInShare = sharePath.lastIndexOf('/')
        if (lastSlashInShare == -1) {
            // 已在共享根目录（如 sync），无法再返回
            android.util.Log.d("RemoteFolderPicker", "已在共享根目录: $sharePath")
            return null
        }
        
        // 计算父目录
        val parentSharePath = sharePath.substring(0, lastSlashInShare)
        val parentFullPath = "smb://$serverPart/$parentSharePath/"
        
        android.util.Log.d("RemoteFolderPicker", "父目录: $parentFullPath")
        return parentFullPath
    }
    
    /**
     * 更新路径显示
     */
    private fun updatePathDisplay() {
        binding.tvCurrentPath.text = "当前路径: $currentPath"
        // 如果无法返回上级（已在共享根目录），禁用返回按钮
        binding.btnBack.isEnabled = getParentPath(currentPath) != null
    }
    
    /**
     * 构建初始 SMB 路径
     */
    private fun buildInitialPath(inputPath: String): String {
        android.util.Log.d("RemoteFolderPicker", "=== 开始构建路径 ===")
        android.util.Log.d("RemoteFolderPicker", "inputPath: $inputPath")
        android.util.Log.d("RemoteFolderPicker", "serverAddress: $serverAddress")
        android.util.Log.d("RemoteFolderPicker", "serverPort: $serverPort")
        android.util.Log.d("RemoteFolderPicker", "defaultSharePath: $defaultSharePath")
        
        // 如果输入路径已经是完整的 SMB 路径，直接使用
        if (inputPath.startsWith("smb://")) {
            android.util.Log.d("RemoteFolderPicker", "使用完整路径: $inputPath")
            return inputPath
        }
        
        // 构建基础 SMB 路径: smb://server:port/
        val basePath = if (serverPort == 445) {
            "smb://$serverAddress/"
        } else {
            "smb://$serverAddress:$serverPort/"
        }
        android.util.Log.d("RemoteFolderPicker", "basePath: $basePath")
        
        // 如果有输入路径且不为空
        if (inputPath.isNotEmpty() && inputPath != "/") {
            // 移除前导 /
            val cleanPath = inputPath.trimStart('/')
            val result = "$basePath$cleanPath"
            android.util.Log.d("RemoteFolderPicker", "使用输入路径: $result")
            return result
        }
        
        // 如果有默认共享路径
        if (defaultSharePath.isNotEmpty()) {
            val cleanPath = defaultSharePath.trimStart('/')
            val result = "$basePath$cleanPath/"
            android.util.Log.d("RemoteFolderPicker", "使用默认共享: $result")
            return result
        }
        
        // 默认返回根路径
        android.util.Log.d("RemoteFolderPicker", "使用根路径: $basePath")
        return basePath
    }
}
