package com.sambasync.tool.core.sync

import android.util.Log
import com.google.gson.Gson
import com.sambasync.tool.core.samba.FileTransferService
import com.sambasync.tool.core.samba.SambaConnectionPool
import com.sambasync.tool.core.security.EncryptionService
import com.sambasync.tool.data.model.*
import com.sambasync.tool.data.repository.FileSnapshotRepository
import com.sambasync.tool.data.repository.SambaUserRepository
import jcifs.CIFSContext
import jcifs.smb.SmbFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 同步引擎
 * 核心同步逻辑实现
 */
@Singleton
class SyncEngine @Inject constructor(
    private val sambaConnectionPool: SambaConnectionPool,
    private val fileTransferService: FileTransferService,
    private val fileComparator: FileComparator,
    private val conflictResolver: ConflictResolver,
    private val userRepository: SambaUserRepository,
    private val fileSnapshotRepository: FileSnapshotRepository,
    private val encryptionService: EncryptionService
) {
    private val gson = Gson()

    companion object {
        private const val TAG = "SyncEngine"
    }

    private data class SnapshotEvidence(
        val localPaths: Set<String>,
        val remotePaths: Set<String>
    )
    
    /**
     * 执行同步任务
     */
    fun executeSync(task: SyncTask): Flow<SyncProgress> = flow {
        Log.d(TAG, "========== 开始执行同步任务 ==========")
        Log.d(TAG, "任务ID: ${task.taskId}")
        Log.d(TAG, "任务名称: ${task.taskName}")
        Log.d(TAG, "同步方向: ${task.syncDirection}")
        Log.d(TAG, "本地路径: ${task.localFolderPath}")
        Log.d(TAG, "远程路径: ${task.remoteFolderPath}")
        Log.d(TAG, "比对策略: ${task.compareStrategy}")
        Log.d(TAG, "同步删除: ${task.deleteSyncEnabled}")
        Log.d(TAG, "增量同步: ${task.incrementalSyncEnabled}")
        
        try {
            // 阶段1: 初始化
            emit(SyncProgress(
                taskId = task.taskId,
                phase = SyncPhase.SCANNING,
                progress = 0,
                message = "正在初始化..."
            ))
            
            // 获取用户配置
            Log.d(TAG, "获取用户配置: userId=${task.associatedUserId}")
            val user = userRepository.getUserById(task.associatedUserId)
                ?: throw Exception("用户配置不存在")
            Log.d(TAG, "用户配置: alias=${user.userAlias}, server=${user.serverAddress}:${user.serverPort}")
            
            val password = user.passwordKey?.let { passwordKey ->
                encryptionService.decryptPassword(passwordKey)
            }
            
            // 建立连接
            Log.d(TAG, "开始建立Samba连接...")
            val context = try {
                sambaConnectionPool.getConnection(user, password)
            } catch (e: Exception) {
                Log.e(TAG, "建立Samba连接失败: ${e.message}", e)
                throw Exception("建立Samba连接失败: ${e.message}")
            }
            Log.d(TAG, "Samba连接建立成功")
            
            // 阶段2: 扫描文件
            emit(SyncProgress(
                taskId = task.taskId,
                phase = SyncPhase.SCANNING,
                progress = 10,
                message = "正在扫描文件..."
            ))
            
            Log.d(TAG, "开始扫描本地和远程文件...")
            var localFiles = scanLocalFiles(task.localFolderPath)
            // 构建完整的远程路径
            val remoteFullPath = buildSmbPath(user, task.remoteFolderPath)
            Log.d(TAG, "远程完整路径: $remoteFullPath")
            
            // 验证远程路径可访问性
            try {
                val testFile = SmbFile(remoteFullPath, context)
                if (!testFile.exists()) {
                    Log.e(TAG, "远程路径不存在: $remoteFullPath")
                    throw Exception("远程目录不存在: $remoteFullPath")
                }
                if (!testFile.isDirectory) {
                    Log.e(TAG, "远程路径不是目录: $remoteFullPath")
                    throw Exception("远程路径不是目录: $remoteFullPath")
                }
                Log.d(TAG, "远程路径验证成功: $remoteFullPath")
            } catch (e: Exception) {
                Log.e(TAG, "验证远程路径失败: ${e.message}", e)
                throw Exception("无法访问远程路径: ${e.message}")
            }
            
            var remoteFiles = scanRemoteFiles(context, remoteFullPath)

            // 应用文件过滤规则
            val filterRules = parseFileFilterRules(task.fileFilterRules)
            if (filterRules != null) {
                Log.d(TAG, "应用文件过滤规则...")
                localFiles = filterLocalFiles(localFiles, filterRules)
                remoteFiles = filterRemoteFiles(remoteFiles, filterRules)
            }

            // 增量同步：过滤掉上次同步后未修改的文件
            if (task.incrementalSyncEnabled && task.lastSyncTime != null) {
                val lastSyncTime = task.lastSyncTime
                Log.d(TAG, "增量同步模式：过滤上次同步时间 ($lastSyncTime) 之前修改的文件")
                
                val originalLocalCount = localFiles.size
                val originalRemoteCount = remoteFiles.size
                
                localFiles = localFiles.filter { it.lastModified > lastSyncTime }
                remoteFiles = remoteFiles.filter { it.lastModified > lastSyncTime }
                
                Log.d(TAG, "增量过滤: 本地 $originalLocalCount -> ${localFiles.size}, 远程 $originalRemoteCount -> ${remoteFiles.size}")
            }
            
            Log.d(TAG, "扫描完成: 本地${localFiles.size}个文件, 远程${remoteFiles.size}个文件")
            
            emit(SyncProgress(
                taskId = task.taskId,
                phase = SyncPhase.SCANNING,
                progress = 30,
                message = "扫描完成：本地${localFiles.size}个文件，远程${remoteFiles.size}个文件"
            ))
            
            // 阶段3: 对比差异
            emit(SyncProgress(
                taskId = task.taskId,
                phase = SyncPhase.COMPARING,
                progress = 40,
                message = "正在对比文件差异..."
            ))
            
            // 设置文件比对策略
            fileComparator.setStrategy(task.compareStrategy)
            
            Log.d(TAG, "开始对比文件差异...")
            val compareResults = fileComparator.compareDirectories(localFiles, remoteFiles)
            val conflicts = fileComparator.findConflicts(compareResults)
            val snapshotEvidence = loadSnapshotEvidence(task)
            
            // 输出详细对比结果
            val diffSummary = fileComparator.generateDiffSummary(compareResults)
            val summaryText = """
                对比结果汇总:
                - 仅本地存在: ${diffSummary.localOnlyCount} 个文件
                - 仅远程存在: ${diffSummary.remoteOnlyCount} 个文件
                - 双方不同: ${diffSummary.conflictCount} 个文件
                - 双方相同: ${diffSummary.sameCount} 个文件
                - 需要处理的冲突: ${conflicts.size} 个
            """.trimIndent()
            
            Log.d(TAG, summaryText)
            
            emit(SyncProgress(
                taskId = task.taskId,
                phase = SyncPhase.COMPARING,
                progress = 50,
                message = "对比完成：发现${conflicts.size}个冲突",
                scanSummary = summaryText
            ))
            
            // 阶段4: 处理冲突
            val conflictResolutions = mutableMapOf<String, ConflictResolver.ResolutionResult>()
            if (conflicts.isNotEmpty()) {
                val resolutions = conflicts.map { conflict ->
                    conflictResolver.resolveConflict(
                        conflict.localFile,
                        conflict.remoteFile,
                        task.conflictStrategy
                    )
                }
                
                // 存储冲突解决结果
                conflicts.forEachIndexed { index, conflict ->
                    conflictResolutions[conflict.localFile.relativePath] = resolutions[index]
                }
                
                // 检查是否需要用户介入
                val needManual = resolutions.any { conflictResolver.needsUserInteraction(it) }
                if (needManual) {
                    emit(SyncProgress(
                        taskId = task.taskId,
                        phase = SyncPhase.SYNCING,
                        progress = 50,
                        message = "有${resolutions.filter { conflictResolver.needsUserInteraction(it) }.size}个冲突需要手动处理",
                        needUserInput = true
                    ))
                    return@flow
                }
            }
            
            // 阶段5: 执行同步
            emit(SyncProgress(
                taskId = task.taskId,
                phase = SyncPhase.SYNCING,
                progress = 60,
                message = "正在同步文件..."
            ))
            
            Log.d(TAG, "开始执行同步, 方向: ${task.syncDirection}")
            when (task.syncDirection) {
                SyncDirection.LOCAL_TO_REMOTE -> {
                    Log.d(TAG, "执行本地到远程同步...")
                    syncLocalToRemote(task, context, compareResults, localFiles.size, conflictResolutions, user, snapshotEvidence)
                        .collect { emit(it) }
                    
                    // 同步删除操作：删除远程存在但本地不存在的文件
                    if (task.deleteSyncEnabled) {
                        Log.d(TAG, "执行删除同步（远程端）...")
                        syncDeleteRemote(task, context, compareResults, user, snapshotEvidence)
                            .collect { emit(it) }
                    }
                }
                SyncDirection.REMOTE_TO_LOCAL -> {
                    Log.d(TAG, "执行远程到本地同步...")
                    syncRemoteToLocal(task, context, compareResults, remoteFiles.size, conflictResolutions, snapshotEvidence)
                        .collect { emit(it) }
                    
                    // 同步删除操作：删除本地存在但远程不存在的文件
                    if (task.deleteSyncEnabled) {
                        Log.d(TAG, "执行删除同步（本地端）...")
                        syncDeleteLocal(task, context, compareResults, snapshotEvidence)
                            .collect { emit(it) }
                    }
                }
                SyncDirection.BIDIRECTIONAL -> {
                    Log.d(TAG, "执行双向同步...")
                    syncBidirectional(task, context, compareResults, localFiles.size + remoteFiles.size, conflictResolutions, user, snapshotEvidence)
                        .collect { emit(it) }
                }
            }
            
            // 阶段6: 完成
            Log.d(TAG, "========== 同步任务完成 ==========")
            emit(SyncProgress(
                taskId = task.taskId,
                phase = SyncPhase.COMPLETED,
                progress = 100,
                message = "同步完成"
            ))
            
        } catch (e: Exception) {
            Log.e(TAG, "========== 同步任务失败 ==========")
            Log.e(TAG, "错误信息: ${e.message}", e)
            emit(SyncProgress(
                taskId = task.taskId,
                phase = SyncPhase.FAILED,
                progress = 0,
                message = "同步失败: ${e.message}",
                error = e.message
            ))
        }
    }
    
    /**
     * 扫描本地文件（递归扫描子目录）
     */
    private suspend fun scanLocalFiles(path: String): List<LocalFileInfo> = withContext(Dispatchers.IO) {
        Log.d(TAG, "开始扫描本地目录: $path")
        
        val folder = File(path)
        if (!folder.exists()) {
            Log.e(TAG, "本地目录不存在: $path")
            throw Exception("本地目录不存在: $path")
        }
        
        if (!folder.isDirectory) {
            Log.e(TAG, "路径不是目录: $path")
            throw Exception("路径不是目录: $path")
        }
        
        if (!folder.canRead()) {
            Log.e(TAG, "无权限读取本地目录: $path")
            throw Exception("无权限读取本地目录: $path")
        }
        
        val files = mutableListOf<LocalFileInfo>()
        try {
            scanLocalFilesRecursive(folder, path, files)
            Log.d(TAG, "本地扫描完成: 找到 ${files.size} 个文件")
        } catch (e: Exception) {
            Log.e(TAG, "扫描本地目录失败: ${e.message}", e)
            throw Exception("扫描本地目录失败: ${e.message}")
        }
        files
    }
    
    /**
     * 递归扫描本地文件
     */
    private fun scanLocalFilesRecursive(folder: File, rootPath: String, resultList: MutableList<LocalFileInfo>) {
        folder.listFiles()?.forEach { file ->
            if (file.isFile) {
                val fileInfo = LocalFileInfo.fromFile(file, rootPath)
                resultList.add(fileInfo)
                Log.d(TAG, "找到本地文件: ${fileInfo.relativePath}, 大小: ${file.length()}")
            } else if (file.isDirectory) {
                Log.d(TAG, "进入子目录: ${file.name}")
                scanLocalFilesRecursive(file, rootPath, resultList)
            }
        }
    }
    
    /**
     * 扫描远程文件（递归扫描子目录）
     */
    private suspend fun scanRemoteFiles(context: CIFSContext, path: String): List<SmbFileInfo> = withContext(Dispatchers.IO) {
        Log.d(TAG, "开始扫描远程目录: $path")
        
        try {
            val smbFile = SmbFile(path, context)
            
            if (!smbFile.exists()) {
                Log.e(TAG, "远程目录不存在: $path")
                throw Exception("远程目录不存在: $path")
            }
            
            if (!smbFile.isDirectory) {
                Log.e(TAG, "远程路径不是目录: $path")
                throw Exception("远程路径不是目录: $path")
            }
            
            Log.d(TAG, "远程目录存在，开始列出文件...")
            val files = mutableListOf<SmbFileInfo>()
            
            scanRemoteFilesRecursive(context, path, "", files)
            
            Log.d(TAG, "远程扫描完成: 找到 ${files.size} 个文件")
            files
        } catch (e: jcifs.smb.SmbAuthException) {
            Log.e(TAG, "远程目录认证失败: ${e.message}", e)
            throw Exception("远程目录认证失败，请检查账号密码: ${e.message}")
        } catch (e: jcifs.smb.SmbException) {
            Log.e(TAG, "SMB错误: ${e.message}", e)
            throw Exception("SMB连接错误: ${e.message}")
        } catch (e: java.net.UnknownHostException) {
            Log.e(TAG, "无法解析服务器地址: ${e.message}", e)
            throw Exception("无法解析服务器地址，请检查网络连接: ${e.message}")
        } catch (e: java.net.SocketTimeoutException) {
            Log.e(TAG, "连接超时: ${e.message}", e)
            throw Exception("连接服务器超时，请检查网络连接: ${e.message}")
        } catch (e: java.net.ConnectException) {
            Log.e(TAG, "无法连接到服务器: ${e.message}", e)
            throw Exception("无法连接到服务器，请检查服务器是否运行: ${e.message}")
        } catch (e: Exception) {
            Log.e(TAG, "扫描远程目录失败: ${e.message}", e)
            throw Exception("扫描远程目录失败: ${e.message}")
        }
    }
    
    /**
     * 递归扫描远程文件
     */
    private fun scanRemoteFilesRecursive(
        context: CIFSContext,
        currentPath: String,
        relativePath: String,
        resultList: MutableList<SmbFileInfo>
    ) {
        try {
            val smbFile = SmbFile(currentPath, context)
            if (!smbFile.exists() || !smbFile.isDirectory) {
                return
            }
            
            val smbFiles = smbFile.listFiles()
            if (smbFiles == null) {
                Log.w(TAG, "无法列出远程目录内容: $currentPath")
                return
            }
            
            smbFiles.forEach { file ->
                if (file.isFile) {
                    val fileRelativePath = if (relativePath.isEmpty()) {
                        file.name
                    } else {
                        "$relativePath/${file.name}"
                    }
                    
                    val fileInfo = SmbFileInfo(
                        fileName = file.name,
                        filePath = file.path,
                        fileSize = file.length(),
                        lastModified = file.lastModified,
                        isDirectory = false,
                        mimeType = getMimeType(file.name),
                        relativePath = fileRelativePath
                    )
                    resultList.add(fileInfo)
                    Log.d(TAG, "找到远程文件: $fileRelativePath, 大小: ${file.length()}")
                } else if (file.isDirectory) {
                    val dirName = file.name.trimEnd('/')
                    val subRelativePath = if (relativePath.isEmpty()) {
                        dirName
                    } else {
                        "$relativePath/$dirName"
                    }
                    Log.d(TAG, "进入远程子目录: $subRelativePath")
                    scanRemoteFilesRecursive(context, file.path, subRelativePath, resultList)
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "扫描远程目录失败: $currentPath, 错误: ${e.message}", e)
        }
    }
    
    /**
     * 本地到远程同步（支持子目录和冲突处理）
     */
    private suspend fun syncLocalToRemote(
        task: SyncTask,
        context: CIFSContext,
        compareResults: List<FileComparator.CompareResult>,
        totalFiles: Int,
        conflictResolutions: Map<String, ConflictResolver.ResolutionResult>,
        user: SambaUser,
        snapshotEvidence: SnapshotEvidence
    ): Flow<SyncProgress> = flow {
        val filesToUpload = mutableListOf<LocalFileInfo>()
        val keepBothFiles = mutableListOf<Pair<LocalFileInfo, String>>() // 原文件 + 重命名
        
        // 处理比较结果
        for (result in compareResults) {
            when (result) {
                is FileComparator.CompareResult.LocalOnly -> {
                    val action = classifyOneSidedFile(
                        task = task,
                        location = OneSidedFileLocation.LOCAL_ONLY,
                        relativePath = result.localFile.relativePath,
                        snapshotEvidence = snapshotEvidence
                    )
                    if (action == SyncFileAction.UPLOAD) {
                        filesToUpload.add(result.localFile)
                    } else {
                        Log.d(TAG, "跳过本地独有文件: ${result.localFile.relativePath}, action=$action")
                    }
                }
                is FileComparator.CompareResult.Both -> {
                    if (result.isDifferent) {
                        // 检查冲突解决策略
                        val resolution = conflictResolutions[result.localFile.relativePath]
                        when (resolution) {
                            is ConflictResolver.ResolutionResult.KeepLocal -> {
                                filesToUpload.add(result.localFile)
                            }
                            is ConflictResolver.ResolutionResult.KeepBoth -> {
                                // 原文件上传
                                filesToUpload.add(result.localFile)
                                // 重命名文件也上传
                                keepBothFiles.add(result.localFile to resolution.renamedLocalName!!)
                            }
                            is ConflictResolver.ResolutionResult.KeepRemote -> {
                                // 不上传，保留远程版本
                                Log.d(TAG, "冲突解决：保留远程版本 ${result.localFile.relativePath}")
                            }
                            else -> {
                                filesToUpload.add(result.localFile)
                            }
                        }
                    }
                }
                else -> {}
            }
        }
        
        var uploadedCount = 0
        var successCount = 0
        var failedCount = 0
        val failedFiles = mutableListOf<String>()
        
        val totalBytesToTransfer = filesToUpload.sumOf { it.fileSize } + keepBothFiles.sumOf { it.first.fileSize }
        var transferredBytes = 0L
        
        Log.d(TAG, "开始同步: 需要上传 ${filesToUpload.size} 个文件, 重命名 ${keepBothFiles.size} 个文件")
        
        if (filesToUpload.isEmpty() && keepBothFiles.isEmpty()) {
            emit(SyncProgress(
                taskId = task.taskId,
                phase = SyncPhase.SYNCING,
                progress = 95,
                totalFiles = 0,
                syncedFiles = 0,
                filesProcessed = 0,
                totalBytes = 0L,
                syncedBytes = 0L,
                message = "没有需要同步的文件"
            ))
            return@flow
        }
        
        // 上传普通文件
        for (fileInfo in filesToUpload) {
            yield()
            val file = fileInfo.file
            val fileSize = fileInfo.fileSize
            try {
                val remotePath = buildSmbPathForRelativePath(user, task.remoteFolderPath, fileInfo.relativePath)
                Log.d(TAG, "上传文件: ${fileInfo.relativePath} (${fileSize}字节) -> $remotePath")
                
                ensureRemoteDirectoryExists(context, remotePath)
                
                emit(SyncProgress(
                    taskId = task.taskId,
                    phase = SyncPhase.SYNCING,
                    progress = 60 + (uploadedCount * 35 / (filesToUpload.size + keepBothFiles.size).coerceAtLeast(1)),
                    totalFiles = filesToUpload.size + keepBothFiles.size,
                    syncedFiles = successCount,
                    filesProcessed = uploadedCount,
                    totalBytes = totalBytesToTransfer,
                    syncedBytes = transferredBytes,
                    currentFile = fileInfo.relativePath,
                    currentFileSize = fileSize,
                    message = "正在上传: ${fileInfo.relativePath}"
                ))
                
                fileTransferService.uploadFile(context, file, remotePath)
                    .collect { }
                
                val uploadedFile = SmbFile(remotePath, context)
                if (uploadedFile.exists() && uploadedFile.length() == fileSize) {
                    successCount++
                    Log.d(TAG, "上传成功: ${fileInfo.relativePath}")
                } else {
                    failedCount++
                    failedFiles.add(fileInfo.relativePath)
                    Log.e(TAG, "上传失败或不完整: ${fileInfo.relativePath}")
                }
                
                uploadedCount++
                transferredBytes += fileSize
                
            } catch (e: Exception) {
                Log.e(TAG, "上传文件失败: ${fileInfo.relativePath}, 错误: ${e.message}", e)
                failedCount++
                failedFiles.add(fileInfo.relativePath)
                uploadedCount++
            }
        }
        
        // 上传重命名文件（KEEP_BOTH策略）
        for ((fileInfo, renamedName) in keepBothFiles) {
            yield()
            val file = fileInfo.file
            val fileSize = fileInfo.fileSize
            try {
                // 构建重命名后的远程路径
                val relativeDir = fileInfo.relativePath.substringBeforeLast('/', "")
                val renamedRelativePath = if (relativeDir.isEmpty()) renamedName else "$relativeDir/$renamedName"
                val remotePath = buildSmbPathForRelativePath(user, task.remoteFolderPath, renamedRelativePath)
                Log.d(TAG, "上传重命名文件: $renamedRelativePath (${fileSize}字节) -> $remotePath")
                
                ensureRemoteDirectoryExists(context, remotePath)
                
                emit(SyncProgress(
                    taskId = task.taskId,
                    phase = SyncPhase.SYNCING,
                    progress = 60 + (uploadedCount * 35 / (filesToUpload.size + keepBothFiles.size).coerceAtLeast(1)),
                    totalFiles = filesToUpload.size + keepBothFiles.size,
                    syncedFiles = successCount,
                    filesProcessed = uploadedCount,
                    totalBytes = totalBytesToTransfer,
                    syncedBytes = transferredBytes,
                    currentFile = renamedRelativePath,
                    currentFileSize = fileSize,
                    message = "正在上传重命名文件: $renamedRelativePath"
                ))
                
                fileTransferService.uploadFile(context, file, remotePath)
                    .collect { }
                
                successCount++
                uploadedCount++
                transferredBytes += fileSize
                Log.d(TAG, "重命名文件上传成功: $renamedRelativePath")
                
            } catch (e: Exception) {
                Log.e(TAG, "上传重命名文件失败: $renamedName, 错误: ${e.message}", e)
                failedCount++
                failedFiles.add(renamedName)
                uploadedCount++
            }
        }
        
        val summary = if (failedCount > 0) {
            "同步完成: 成功 $successCount 个, 失败 $failedCount 个"
        } else {
            "同步完成: 成功上传 $successCount 个文件"
        }
        Log.d(TAG, summary)
        
        emit(SyncProgress(
            taskId = task.taskId,
            phase = SyncPhase.SYNCING,
            progress = 95,
            totalFiles = filesToUpload.size + keepBothFiles.size,
            syncedFiles = successCount,
            filesProcessed = uploadedCount,
            totalBytes = totalBytesToTransfer,
            syncedBytes = transferredBytes,
            message = summary
        ))
    }
    
    /**
     * 远程到本地同步（支持子目录和冲突处理）
     */
    private fun syncRemoteToLocal(
        task: SyncTask,
        context: CIFSContext,
        compareResults: List<FileComparator.CompareResult>,
        totalFiles: Int,
        conflictResolutions: Map<String, ConflictResolver.ResolutionResult>,
        snapshotEvidence: SnapshotEvidence
    ): Flow<SyncProgress> = flow {
        val filesToDownload = mutableListOf<SmbFileInfo>()
        val keepBothFiles = mutableListOf<Pair<SmbFileInfo, String>>() // 原文件 + 重命名
        
        // 处理比较结果
        for (result in compareResults) {
            when (result) {
                is FileComparator.CompareResult.RemoteOnly -> {
                    val action = classifyOneSidedFile(
                        task = task,
                        location = OneSidedFileLocation.REMOTE_ONLY,
                        relativePath = result.remoteFile.relativePath,
                        snapshotEvidence = snapshotEvidence
                    )
                    if (action == SyncFileAction.DOWNLOAD) {
                        filesToDownload.add(result.remoteFile)
                    } else {
                        Log.d(TAG, "跳过远程独有文件: ${result.remoteFile.relativePath}, action=$action")
                    }
                }
                is FileComparator.CompareResult.Both -> {
                    if (result.isDifferent) {
                        val resolution = conflictResolutions[result.localFile.relativePath]
                        when (resolution) {
                            is ConflictResolver.ResolutionResult.KeepRemote -> {
                                filesToDownload.add(result.remoteFile)
                            }
                            is ConflictResolver.ResolutionResult.KeepBoth -> {
                                // 原文件下载
                                filesToDownload.add(result.remoteFile)
                                // 重命名文件也下载
                                keepBothFiles.add(result.remoteFile to resolution.renamedRemoteName!!)
                            }
                            is ConflictResolver.ResolutionResult.KeepLocal -> {
                                Log.d(TAG, "冲突解决：保留本地版本 ${result.remoteFile.relativePath}")
                            }
                            else -> {
                                filesToDownload.add(result.remoteFile)
                            }
                        }
                    }
                }
                else -> {}
            }
        }
        
        var downloadedCount = 0
        var successCount = 0
        var failedCount = 0
        val failedFiles = mutableListOf<String>()
        
        val totalBytesToTransfer = filesToDownload.sumOf { it.fileSize } + keepBothFiles.sumOf { it.first.fileSize }
        var transferredBytes = 0L
        
        Log.d(TAG, "开始下载: 需要下载 ${filesToDownload.size} 个文件, 重命名 ${keepBothFiles.size} 个文件")
        
        if (filesToDownload.isEmpty() && keepBothFiles.isEmpty()) {
            emit(SyncProgress(
                taskId = task.taskId,
                phase = SyncPhase.SYNCING,
                progress = 95,
                totalFiles = 0,
                syncedFiles = 0,
                filesProcessed = 0,
                totalBytes = 0L,
                syncedBytes = 0L,
                message = "没有需要下载的文件"
            ))
            return@flow
        }
        
        // 下载普通文件
        for (fileInfo in filesToDownload) {
            yield()
            val fileSize = fileInfo.fileSize
            try {
                val localPath = "${task.localFolderPath}/${fileInfo.relativePath}"
                Log.d(TAG, "下载文件: ${fileInfo.filePath} (${fileSize}字节) -> $localPath")
                
                ensureLocalDirectoryExists(localPath)
                
                emit(SyncProgress(
                    taskId = task.taskId,
                    phase = SyncPhase.SYNCING,
                    progress = 60 + (downloadedCount * 35 / (filesToDownload.size + keepBothFiles.size).coerceAtLeast(1)),
                    totalFiles = filesToDownload.size + keepBothFiles.size,
                    syncedFiles = successCount,
                    filesProcessed = downloadedCount,
                    totalBytes = totalBytesToTransfer,
                    syncedBytes = transferredBytes,
                    currentFile = fileInfo.relativePath,
                    currentFileSize = fileSize,
                    message = "正在下载: ${fileInfo.relativePath}"
                ))
                
                fileTransferService.downloadFile(context, fileInfo.filePath, File(localPath))
                    .collect { }
                
                successCount++
                downloadedCount++
                transferredBytes += fileSize
                Log.d(TAG, "下载成功: ${fileInfo.relativePath}")
                
            } catch (e: Exception) {
                Log.e(TAG, "下载文件失败: ${fileInfo.relativePath}, 错误: ${e.message}", e)
                failedCount++
                failedFiles.add(fileInfo.relativePath)
                downloadedCount++
            }
        }
        
        // 下载重命名文件（KEEP_BOTH策略）
        for ((fileInfo, renamedName) in keepBothFiles) {
            yield()
            val fileSize = fileInfo.fileSize
            try {
                val relativeDir = fileInfo.relativePath.substringBeforeLast('/', "")
                val renamedRelativePath = if (relativeDir.isEmpty()) renamedName else "$relativeDir/$renamedName"
                val localPath = "${task.localFolderPath}/$renamedRelativePath"
                Log.d(TAG, "下载重命名文件: ${fileInfo.filePath} (${fileSize}字节) -> $localPath")
                
                ensureLocalDirectoryExists(localPath)
                
                emit(SyncProgress(
                    taskId = task.taskId,
                    phase = SyncPhase.SYNCING,
                    progress = 60 + (downloadedCount * 35 / (filesToDownload.size + keepBothFiles.size).coerceAtLeast(1)),
                    totalFiles = filesToDownload.size + keepBothFiles.size,
                    syncedFiles = successCount,
                    filesProcessed = downloadedCount,
                    totalBytes = totalBytesToTransfer,
                    syncedBytes = transferredBytes,
                    currentFile = renamedRelativePath,
                    currentFileSize = fileSize,
                    message = "正在下载重命名文件: $renamedRelativePath"
                ))
                
                fileTransferService.downloadFile(context, fileInfo.filePath, File(localPath))
                    .collect { }
                
                successCount++
                downloadedCount++
                transferredBytes += fileSize
                Log.d(TAG, "重命名文件下载成功: $renamedRelativePath")
                
            } catch (e: Exception) {
                Log.e(TAG, "下载重命名文件失败: $renamedName, 错误: ${e.message}", e)
                failedCount++
                failedFiles.add(renamedName)
                downloadedCount++
            }
        }
        
        val summary = if (failedCount > 0) {
            "下载完成: 成功 $successCount 个, 失败 $failedCount 个"
        } else {
            "下载完成: 成功下载 $successCount 个文件"
        }
        Log.d(TAG, summary)
        
        emit(SyncProgress(
            taskId = task.taskId,
            phase = SyncPhase.SYNCING,
            progress = 95,
            totalFiles = filesToDownload.size + keepBothFiles.size,
            syncedFiles = successCount,
            filesProcessed = downloadedCount,
            totalBytes = totalBytesToTransfer,
            syncedBytes = transferredBytes,
            message = summary
        ))
    }
    
    /**
     * 双向同步
     */
    private fun syncBidirectional(
        task: SyncTask,
        context: CIFSContext,
        compareResults: List<FileComparator.CompareResult>,
        totalFiles: Int,
        conflictResolutions: Map<String, ConflictResolver.ResolutionResult>,
        user: SambaUser,
        snapshotEvidence: SnapshotEvidence
    ): Flow<SyncProgress> = flow {
        // 双向同步时，先处理冲突和两边都有的文件
        // LocalOnly 和 RemoteOnly 根据删除同步设置处理
        
        // 先上传（只处理 Both 冲突和 LocalOnly 新文件）
        syncLocalToRemote(task, context, compareResults, totalFiles, conflictResolutions, user, snapshotEvidence)
            .collect { emit(it) }
        
        // 再下载（只处理 Both 冲突和 RemoteOnly 新文件）
        syncRemoteToLocal(task, context, compareResults, totalFiles, conflictResolutions, snapshotEvidence)
            .collect { emit(it) }
        
        // 双向同步的删除处理
        if (task.deleteSyncEnabled) {
            // 删除远程存在但本地不存在的文件（本地已删除）
            syncDeleteRemote(task, context, compareResults, user, snapshotEvidence)
                .collect { emit(it) }
            
            // 删除本地存在但远程不存在的文件（远程已删除）
            syncDeleteLocal(task, context, compareResults, snapshotEvidence)
                .collect { emit(it) }
        }
    }
    
    /**
     * 同步删除远程文件（本地删除后同步删除远程）
     */
    private fun syncDeleteRemote(
        task: SyncTask,
        context: CIFSContext,
        compareResults: List<FileComparator.CompareResult>,
        user: SambaUser,
        snapshotEvidence: SnapshotEvidence
    ): Flow<SyncProgress> = flow {
        // 找出仅远程存在的文件（本地已删除）
        val filesToDelete = compareResults
            .filterIsInstance<FileComparator.CompareResult.RemoteOnly>()
            .filter {
                classifyOneSidedFile(
                    task = task,
                    location = OneSidedFileLocation.REMOTE_ONLY,
                    relativePath = it.remoteFile.relativePath,
                    snapshotEvidence = snapshotEvidence
                ) == SyncFileAction.DELETE_REMOTE
            }
            .map { it.remoteFile }
        
        if (filesToDelete.isEmpty()) {
            Log.d(TAG, "没有需要删除的远程文件")
            return@flow
        }
        
        Log.d(TAG, "开始删除远程文件: ${filesToDelete.size} 个")
        var deletedCount = 0
        var failedCount = 0
        
        for (fileInfo in filesToDelete) {
            yield()
            try {
                val remotePath = buildSmbPathForRelativePath(user, task.remoteFolderPath, fileInfo.relativePath)
                Log.d(TAG, "删除远程文件: $remotePath")
                
                val smbFile = SmbFile(remotePath, context)
                if (smbFile.exists()) {
                    smbFile.delete()
                    deletedCount++
                    Log.d(TAG, "删除远程文件成功: ${fileInfo.relativePath}")
                }
            } catch (e: Exception) {
                Log.e(TAG, "删除远程文件失败: ${fileInfo.relativePath}, 错误: ${e.message}", e)
                failedCount++
            }
        }
        
        Log.d(TAG, "远程删除完成: 成功 $deletedCount 个, 失败 $failedCount 个")
    }
    
    /**
     * 同步删除本地文件（远程删除后同步删除本地）
     */
    private fun syncDeleteLocal(
        task: SyncTask,
        context: CIFSContext,
        compareResults: List<FileComparator.CompareResult>,
        snapshotEvidence: SnapshotEvidence
    ): Flow<SyncProgress> = flow {
        // 找出仅本地存在的文件（远程已删除）
        val filesToDelete = compareResults
            .filterIsInstance<FileComparator.CompareResult.LocalOnly>()
            .filter {
                classifyOneSidedFile(
                    task = task,
                    location = OneSidedFileLocation.LOCAL_ONLY,
                    relativePath = it.localFile.relativePath,
                    snapshotEvidence = snapshotEvidence
                ) == SyncFileAction.DELETE_LOCAL
            }
            .map { it.localFile }
        
        if (filesToDelete.isEmpty()) {
            Log.d(TAG, "没有需要删除的本地文件")
            return@flow
        }
        
        Log.d(TAG, "开始删除本地文件: ${filesToDelete.size} 个")
        var deletedCount = 0
        var failedCount = 0
        
        for (fileInfo in filesToDelete) {
            yield()
            try {
                val localPath = "${task.localFolderPath}/${fileInfo.relativePath}"
                Log.d(TAG, "删除本地文件: $localPath")
                
                val file = File(localPath)
                if (file.exists()) {
                    if (file.delete()) {
                        deletedCount++
                        Log.d(TAG, "删除本地文件成功: ${fileInfo.relativePath}")
                    } else {
                        failedCount++
                        Log.e(TAG, "删除本地文件失败: ${fileInfo.relativePath}")
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "删除本地文件失败: ${fileInfo.relativePath}, 错误: ${e.message}", e)
                failedCount++
            }
        }
        
        Log.d(TAG, "本地删除完成: 成功 $deletedCount 个, 失败 $failedCount 个")
    }
    
    /**
     * 根据文件名获取MIME类型
     */
    private fun getMimeType(fileName: String): String {
        val extension = fileName.substringAfterLast('.', "").lowercase()
        return when (extension) {
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "gif" -> "image/gif"
            "pdf" -> "application/pdf"
            "doc" -> "application/msword"
            "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
            "xls" -> "application/vnd.ms-excel"
            "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            "txt" -> "text/plain"
            "mp4" -> "video/mp4"
            "mp3" -> "audio/mpeg"
            "zip" -> "application/zip"
            else -> "application/octet-stream"
        }
    }
    
    /**
     * 构建完整的 SMB 路径
     */
    private fun buildSmbPath(user: SambaUser, relativePath: String?, fileName: String? = null): String {
        val path = relativePath ?: ""
        
        if (path.startsWith("smb://")) {
            return if (fileName != null) {
                "${path.trimEnd('/')}/$fileName"
            } else {
                path
            }
        }
        
        val baseUrl = if (user.serverPort == 445) {
            "smb://${user.serverAddress}"
        } else {
            "smb://${user.serverAddress}:${user.serverPort}"
        }
        
        val processedPath = processSmbPath(user, path)
        
        val fullPath = if (fileName != null) {
            "$baseUrl/$processedPath/$fileName"
        } else {
            "$baseUrl/$processedPath/"
        }
        
        Log.d(TAG, "构建 SMB 路径: $fullPath")
        return fullPath
    }
    
    /**
     * 根据相对路径构建完整的 SMB 路径
     */
    private fun buildSmbPathForRelativePath(user: SambaUser, remoteFolderPath: String?, fileRelativePath: String): String {
        val baseUrl = if (user.serverPort == 445) {
            "smb://${user.serverAddress}"
        } else {
            "smb://${user.serverAddress}:${user.serverPort}"
        }
        
        val folderPath = processSmbPath(user, remoteFolderPath ?: "")
        val fullPath = "$baseUrl/$folderPath/$fileRelativePath"
        
        Log.d(TAG, "构建 SMB 路径（相对路径）: $fullPath")
        return fullPath
    }
    
    /**
     * 确保远程目录存在
     */
    private fun ensureRemoteDirectoryExists(context: CIFSContext, filePath: String) {
        try {
            val lastSlashIndex = filePath.lastIndexOf('/')
            if (lastSlashIndex > 0) {
                val dirPath = filePath.substring(0, lastSlashIndex + 1)
                val dir = SmbFile(dirPath, context)
                if (!dir.exists()) {
                    Log.d(TAG, "创建远程目录: $dirPath")
                    dir.mkdirs()
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "创建远程目录失败: ${e.message}", e)
        }
    }
    
    /**
     * 确保本地目录存在
     */
    private fun ensureLocalDirectoryExists(filePath: String) {
        try {
            val file = File(filePath)
            val parentDir = file.parentFile
            if (parentDir != null && !parentDir.exists()) {
                Log.d(TAG, "创建本地目录: ${parentDir.absolutePath}")
                parentDir.mkdirs()
            }
        } catch (e: Exception) {
            Log.e(TAG, "创建本地目录失败: ${e.message}", e)
        }
    }

    private suspend fun loadSnapshotEvidence(task: SyncTask): SnapshotEvidence = withContext(Dispatchers.IO) {
        try {
            val localSnapshots = fileSnapshotRepository.getSnapshotsByTaskIdAndLocation(
                task.taskId,
                FileLocation.LOCAL
            )
            val remoteSnapshots = fileSnapshotRepository.getSnapshotsByTaskIdAndLocation(
                task.taskId,
                FileLocation.REMOTE
            )

            SnapshotEvidence(
                localPaths = localSnapshots.map { normalizeSnapshotPath(it.filePath) }.toSet(),
                remotePaths = remoteSnapshots.map { normalizeSnapshotPath(it.filePath) }.toSet()
            ).also {
                Log.d(TAG, "加载快照证据: local=${it.localPaths.size}, remote=${it.remotePaths.size}")
            }
        } catch (e: Exception) {
            Log.w(TAG, "加载快照证据失败，将按无快照处理: ${e.message}", e)
            SnapshotEvidence(emptySet(), emptySet())
        }
    }

    private fun classifyOneSidedFile(
        task: SyncTask,
        location: OneSidedFileLocation,
        relativePath: String,
        snapshotEvidence: SnapshotEvidence
    ): SyncFileAction {
        val normalizedPath = normalizeSnapshotPath(relativePath)
        return SyncDecisionClassifier.classify(
            SyncDecisionInput(
                direction = task.syncDirection,
                location = location,
                deleteSyncEnabled = task.deleteSyncEnabled,
                previousLocalExists = normalizedPath in snapshotEvidence.localPaths,
                previousRemoteExists = normalizedPath in snapshotEvidence.remotePaths
            )
        )
    }

    private fun normalizeSnapshotPath(path: String): String {
        return path.replace('\\', '/').trim().trimStart('/').trimEnd('/')
    }
    
    /**
     * 处理SMB路径
     */
    private fun processSmbPath(user: SambaUser, path: String?): String {
        var cleanPath = (path ?: "").trim()

        if (cleanPath.startsWith("/")) {
            cleanPath = cleanPath.substring(1)
        }

        if (cleanPath.isEmpty()) {
            if (!user.defaultSharePath.isNullOrEmpty()) {
                cleanPath = user.defaultSharePath.trimStart('/').trimEnd('/')
                Log.d(TAG, "使用用户默认共享路径: $cleanPath")
            } else {
                Log.w(TAG, "路径为空且无默认共享路径")
                return ""
            }
        }

        Log.d(TAG, "处理后路径: $cleanPath")
        return cleanPath
    }

    /**
     * 解析文件过滤规则
     */
    private fun parseFileFilterRules(rulesJson: String?): FileFilterRules? {
        return try {
            if (rulesJson.isNullOrEmpty()) null
            else gson.fromJson(rulesJson, FileFilterRules::class.java)
        } catch (e: Exception) {
            Log.e(TAG, "解析文件过滤规则失败: ${e.message}")
            null
        }
    }

    /**
     * 过滤本地文件列表
     */
    private fun filterLocalFiles(
        files: List<LocalFileInfo>,
        rules: FileFilterRules?
    ): List<LocalFileInfo> {
        if (rules == null) return files

        return files.filter { file ->
            shouldIncludeFile(file.fileName, file.fileSize, file.lastModified, rules)
        }.also { filtered ->
            Log.d(TAG, "本地文件过滤: ${files.size} -> ${filtered.size}")
        }
    }

    /**
     * 过滤远程文件列表
     */
    private fun filterRemoteFiles(
        files: List<SmbFileInfo>,
        rules: FileFilterRules?
    ): List<SmbFileInfo> {
        if (rules == null) return files

        return files.filter { file ->
            shouldIncludeFile(file.fileName, file.fileSize, file.lastModified, rules)
        }.also { filtered ->
            Log.d(TAG, "远程文件过滤: ${files.size} -> ${filtered.size}")
        }
    }

    /**
     * 判断文件是否应该被包含
     */
    private fun shouldIncludeFile(
        fileName: String,
        fileSize: Long,
        lastModified: Long,
        rules: FileFilterRules
    ): Boolean {
        // 获取扩展名（不包含点）
        val extension = fileName.substringAfterLast('.', "").lowercase()

        // 白名单检查：如果有白名单，文件必须匹配
        if (!rules.includeExtensions.isNullOrEmpty()) {
            val normalizedExtensions = rules.includeExtensions.map {
                it.lowercase().removePrefix(".")
            }
            if (extension !in normalizedExtensions) {
                Log.d(TAG, "文件 $fileName 扩展名不在白名单中: $extension")
                return false
            }
        }

        // 黑名单检查
        if (!rules.excludeExtensions.isNullOrEmpty()) {
            val normalizedExtensions = rules.excludeExtensions.map {
                it.lowercase().removePrefix(".")
            }
            if (extension in normalizedExtensions) {
                Log.d(TAG, "文件 $fileName 扩展名在黑名单中: $extension")
                return false
            }
        }

        // 文件大小检查
        rules.minFileSize?.let { minSize ->
            if (fileSize < minSize) {
                Log.d(TAG, "文件 $fileName 大小小于最小值: $fileSize < $minSize")
                return false
            }
        }

        rules.maxFileSize?.let { maxSize ->
            if (fileSize > maxSize) {
                Log.d(TAG, "文件 $fileName 大小大于最大值: $fileSize > $maxSize")
                return false
            }
        }

        // 修改时间检查
        rules.modifiedAfter?.let { afterTime ->
            if (lastModified < afterTime) {
                Log.d(TAG, "文件 $fileName 修改时间早于指定时间: $lastModified < $afterTime")
                return false
            }
        }

        return true
    }
}
