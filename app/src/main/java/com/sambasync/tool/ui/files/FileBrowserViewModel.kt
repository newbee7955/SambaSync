package com.sambasync.tool.ui.files

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.asFlow
import androidx.lifecycle.viewModelScope
import com.sambasync.tool.data.model.*
import com.sambasync.tool.data.repository.LogRepository
import com.sambasync.tool.data.repository.SambaFileRepository
import com.sambasync.tool.data.repository.SambaUserRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.io.File
import javax.inject.Inject

@HiltViewModel
class FileBrowserViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val fileRepository: SambaFileRepository,
    private val userRepository: SambaUserRepository,
    private val logRepository: LogRepository
) : ViewModel() {
    
    // 用户列表
    val users: StateFlow<List<SambaUser>> = userRepository.getAllUsers()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )
    
    // 文件列表
    private val _files = MutableStateFlow<List<SmbFileInfo>>(emptyList())
    val files: StateFlow<List<SmbFileInfo>> = _files.asStateFlow()
    
    // 当前选择的用户ID
    private val _selectedUserId = MutableStateFlow<String?>(null)
    
    // 加载状态
    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()
    
    // UI状态
    private val _uiState = MutableStateFlow<UiState>(UiState.Idle)
    val uiState: StateFlow<UiState> = _uiState.asStateFlow()

    // 文件操作日志（根据当前选择的用户过滤）
    val operationLogs: StateFlow<List<FileOperationLog>> = _selectedUserId
        .flatMapLatest { userId ->
            if (userId == null) {
                flowOf(emptyList())
            } else {
                logRepository.getFileOperationLogsByUser(userId, 200)
            }
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )
    
    /**
     * 加载文件列表
     */
    fun loadFiles(userId: String, remotePath: String) {
        _selectedUserId.value = userId
        viewModelScope.launch {
            _isLoading.value = true
            Log.d(TAG, "开始加载文件: userId=$userId, path=$remotePath")
            try {
                fileRepository.listRemoteFiles(userId, remotePath)
                    .catch { e ->
                        Log.e(TAG, "加载文件失败: ${e.message}", e)
                        _uiState.value = UiState.Error("连接失败: ${e.message}")
                        emit(emptyList())
                    }
                    .collectLatest { fileList ->
                        Log.d(TAG, "成功加载 ${fileList.size} 个文件")
                        _files.value = fileList
                        if (fileList.isEmpty()) {
                            Log.w(TAG, "目录为空或无读取权限")
                        }
                    }
            } catch (e: Exception) {
                Log.e(TAG, "加载文件异常: ${e.message}", e)
                _uiState.value = UiState.Error("加载失败: ${e.message}")
            } finally {
                _isLoading.value = false
            }
        }
    }
    
    /**
     * 下载文件
     * @param userId 用户ID
     * @param file 远程文件信息
     * @param localDir 本地保存目录（可选，如果为null则使用默认下载目录）
     */
    fun downloadFile(userId: String, file: SmbFileInfo, localDir: File? = null) {
        val targetDir = localDir ?: android.os.Environment.getExternalStoragePublicDirectory(
            android.os.Environment.DIRECTORY_DOWNLOADS
        )
        
        if (!targetDir.exists()) {
            targetDir.mkdirs()
        }
        
        val localFile = File(targetDir, file.fileName)
        
        viewModelScope.launch {
            try {
                _uiState.value = UiState.Progress(0, "开始下载: ${file.fileName}")
                
                // 使用 Repository 直接下载文件
                fileRepository.downloadFile(userId, file.filePath, localFile)
                    .collect { bytesDownloaded ->
                        val percentage = if (file.fileSize > 0) (bytesDownloaded * 100 / file.fileSize).toInt() else 0
                        _uiState.value = UiState.Progress(percentage, "正在下载: ${file.fileName} ($percentage%)")
                    }
                
                _uiState.value = UiState.Success("下载成功: ${file.fileName}")
            } catch (e: Exception) {
                Log.e(TAG, "下载失败: ${e.message}", e)
                _uiState.value = UiState.Error("下载失败: ${e.message}")
            }
        }
    }
    
    /**
     * 删除文件
     */
    fun deleteFile(userId: String, file: SmbFileInfo) {
        viewModelScope.launch {
            try {
                val result = fileRepository.deleteFile(userId, file.filePath)
                if (result.isSuccess) {
                    _uiState.value = UiState.Success("删除成功: ${file.fileName}")
                } else {
                    _uiState.value = UiState.Error("删除失败: ${result.exceptionOrNull()?.message}")
                }
            } catch (e: Exception) {
                _uiState.value = UiState.Error("删除失败: ${e.message}")
            }
        }
    }
    
    /**
     * 创建文件夹
     */
    fun createFolder(userId: String, folderPath: String) {
        viewModelScope.launch {
            try {
                val result = fileRepository.createFolder(userId, folderPath)
                if (result.isSuccess) {
                    _uiState.value = UiState.Success("创建文件夹成功")
                } else {
                    _uiState.value = UiState.Error("创建失败: ${result.exceptionOrNull()?.message}")
                }
            } catch (e: Exception) {
                _uiState.value = UiState.Error("创建失败: ${e.message}")
            }
        }
    }

    /**
     * 重命名文件或文件夹
     * @param userId 用户ID
     * @param file 要重命名的文件
     * @param newName 新名称
     * @param currentPath 当前目录路径（用于刷新）
     */
    fun renameFile(userId: String, file: SmbFileInfo, newName: String, currentPath: String) {
        viewModelScope.launch {
            try {
                // 构建新路径
                val parentPath = file.filePath.substringBeforeLast('/', "")
                val newPath = if (parentPath.isNotEmpty()) {
                    "$parentPath/$newName"
                } else {
                    // 处理根目录下的文件
                    val pathParts = file.filePath.split("/")
                    if (pathParts.size >= 4) {
                        // smb://server/share/filename -> smb://server/share/newname
                        val baseUrl = pathParts.take(4).dropLast(1).joinToString("/")
                        "$baseUrl/$newName"
                    } else {
                        file.filePath
                    }
                }

                Log.d(TAG, "重命名: ${file.filePath} -> $newPath")

                val result = fileRepository.renameFile(userId, file.filePath, newPath)
                if (result.isSuccess) {
                    _uiState.value = UiState.Success("重命名成功: ${file.fileName} -> $newName")
                    // 刷新文件列表
                    loadFiles(userId, currentPath)
                } else {
                    _uiState.value = UiState.Error("重命名失败: ${result.exceptionOrNull()?.message}")
                }
            } catch (e: Exception) {
                Log.e(TAG, "重命名失败: ${e.message}", e)
                _uiState.value = UiState.Error("重命名失败: ${e.message}")
            }
        }
    }
    
    /**
     * 上传文件
     */
    fun uploadFile(userId: String, remotePath: String, fileUri: Uri, fileName: String) {
        viewModelScope.launch {
            try {
                // 在 ViewModel 层面先处理 URI 复制，因为 URI 生命周期较短
                val tempFile = File(context.cacheDir, "upload_temp_${'$'}{System.currentTimeMillis()}_${fileName}")
                
                // 检查 URI 是否可访问
                val inputStream = try {
                    context.contentResolver.openInputStream(fileUri)
                } catch (e: Exception) {
                    Log.e(TAG, "无法打开文件输入流: ${e.message}", e)
                    _uiState.value = UiState.Error("无法访问所选文件，请重试")
                    return@launch
                }
                
                inputStream?.use { input ->
                    tempFile.outputStream().use { output ->
                        input.copyTo(output)
                    }
                }
                
                // 构建远程文件路径
                val remoteFilePath = if (remotePath.endsWith("/")) {
                    "${remotePath}${fileName}"
                } else {
                    "${remotePath}/${fileName}"
                }

                // 直接执行上传，不使用后台任务
                _uiState.value = UiState.Progress(0, "开始上传: ${'$'}fileName")
                
                // 使用 Repository 直接上传文件
                fileRepository.uploadFile(userId, tempFile, remoteFilePath)
                    .collect { bytesUploaded ->
                        val totalBytes = tempFile.length()
                        val percentage = if (totalBytes > 0) (bytesUploaded * 100 / totalBytes).toInt() else 0
                        _uiState.value = UiState.Progress(percentage, "正在上传: ${fileName} ($percentage%)")
                    }
                
                // 上传完成
                _uiState.value = UiState.Success("上传成功: ${fileName}")
                
                // 删除临时文件
                if (tempFile.exists()) tempFile.delete()
                
                // 刷新文件列表
                loadFiles(userId, remotePath)
                
            } catch (e: Exception) {
                Log.e(TAG, "上传失败: ${e.message}", e)
                _uiState.value = UiState.Error("上传失败: ${e.message}")
                
                // 确保临时文件被清理
                try {
                    val tempFile = File(context.cacheDir, "upload_temp_${'$'}{System.currentTimeMillis()}_${fileName}")
                    if (tempFile.exists()) tempFile.delete()
                } catch (cleanupException: Exception) {
                    Log.e(TAG, "清理临时文件失败: ${cleanupException.message}", cleanupException)
                }
            }
        }
    }
    
    /**
     * 批量下载文件
     */
    fun downloadFiles(userId: String, files: List<SmbFileInfo>, localDir: File? = null) {
        val targetDir = localDir ?: android.os.Environment.getExternalStoragePublicDirectory(
            android.os.Environment.DIRECTORY_DOWNLOADS
        )
        if (!targetDir.exists()) targetDir.mkdirs()

        viewModelScope.launch {
            try {
                var successCount = 0
                var errorCount = 0
                
                files.forEachIndexed { index, file ->
                    try {
                        _uiState.value = UiState.Progress(
                            (index * 100 / files.size),
                            "正在下载 (${index + 1}/${files.size}): ${file.fileName}"
                        )
                        
                        val localFile = File(targetDir, file.fileName)
                        
                        // 使用 Repository 直接下载文件
                        fileRepository.downloadFile(userId, file.filePath, localFile)
                            .collect { bytesDownloaded ->
                                val percentage = if (file.fileSize > 0) (bytesDownloaded * 100 / file.fileSize).toInt() else 0
                                _uiState.value = UiState.Progress(
                                    ((index * 100 / files.size) + (percentage / files.size)).coerceAtMost(100),
                                    "正在下载 (${index + 1}/${files.size}): ${file.fileName} ($percentage%)"
                                )
                            }
                        
                        successCount++
                    } catch (e: Exception) {
                        Log.e(TAG, "下载文件失败: ${file.fileName}, 错误: ${e.message}", e)
                        errorCount++
                    }
                }

                _uiState.value = UiState.Success("批量下载完成\n成功: ${successCount}个, 失败: ${errorCount}个")
            } catch (e: Exception) {
                _uiState.value = UiState.Error("批量下载异常: ${e.message}")
            }
        }
    }

    /**
     * 批量删除文件
     */
    fun deleteFiles(userId: String, files: List<SmbFileInfo>) {
        viewModelScope.launch {
            try {
                var successCount = 0
                var errorCount = 0
                
                files.forEachIndexed { index, file ->
                    _uiState.value = UiState.Progress(
                        (index * 100 / files.size),
                        "正在删除 (${index + 1}/${files.size}): ${file.fileName}"
                    )
                    val result = fileRepository.deleteFile(userId, file.filePath)
                    if (result.isSuccess) successCount++ else errorCount++
                }

                _uiState.value = UiState.Success("批量删除完成\n成功: ${successCount}个, 失败: ${errorCount}个")
            } catch (e: Exception) {
                _uiState.value = UiState.Error("批量删除异常: ${e.message}")
            }
        }
    }

    /**
     * 批量上传文件
     */
    fun uploadFiles(userId: String, remotePath: String, fileUris: List<Uri>, fileNames: List<String>) {
        viewModelScope.launch {
            try {
                var successCount = 0
                var errorCount = 0
                
                fileUris.forEachIndexed { index, uri ->
                    val fileName = fileNames[index]
                    val tempFile = File(context.cacheDir, "upload_temp_${'$'}{System.currentTimeMillis()}_${fileName}")
                    
                    try {
                        // 检查 URI 是否可访问
                        val inputStream = context.contentResolver.openInputStream(uri)
                        inputStream?.use { input ->
                            tempFile.outputStream().use { output -> input.copyTo(output) }
                        }
                        
                        // 构建远程文件路径
                        val remoteFilePath = if (remotePath.endsWith("/")) "${remotePath}${fileName}" else "${remotePath}/${fileName}"
                        
                        // 直接执行上传，不使用后台任务
                        _uiState.value = UiState.Progress((index * 100 / fileUris.size), "正在上传 (${index + 1}/${fileUris.size}): ${fileName}")
                        
                        // 使用 Repository 直接上传文件
                        fileRepository.uploadFile(userId, tempFile, remoteFilePath)
                            .collect { bytesUploaded ->
                                val totalBytes = tempFile.length()
                                val percentage = if (totalBytes > 0) (bytesUploaded * 100 / totalBytes).toInt() else 0
                                _uiState.value = UiState.Progress(((index * 100 / fileUris.size) + (percentage / fileUris.size)).coerceAtMost(100), 
                                    "正在上传 (${index + 1}/${fileUris.size}): ${fileName} ($percentage%)")
                            }
                        
                        successCount++
                    } catch (e: Exception) {
                        Log.e(TAG, "处理文件失败 (索引 $index, 文件: $fileName): ${e.message}", e)
                        _uiState.value = UiState.Error("无法处理文件 '${fileName}': ${e.message}")
                        errorCount++
                        // 继续处理下一个文件，而不是停止整个操作
                    } finally {
                        // 清理临时文件
                        if (tempFile.exists()) tempFile.delete()
                    }
                }
                
                _uiState.value = UiState.Success("批量上传完成\n成功: ${successCount}个, 失败: ${errorCount}个")
                
                // 刷新文件列表
                loadFiles(userId, remotePath)
                
            } catch (e: Exception) {
                _uiState.value = UiState.Error("批量上传准备失败: ${e.message}")
            }
        }
    }

    /**
     * 重置UI状态
     */
    fun resetUiState() {
        _uiState.value = UiState.Idle
    }
    
    /**
     * UI状态
     */
    sealed class UiState {
        object Idle : UiState()
        data class Progress(val percentage: Int, val message: String) : UiState()
        data class Success(val message: String) : UiState()
        data class Error(val message: String) : UiState()
    }
    
    companion object {
        private const val TAG = "FileBrowserViewModel"
    }
}
