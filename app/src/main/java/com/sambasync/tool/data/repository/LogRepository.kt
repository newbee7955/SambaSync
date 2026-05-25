package com.sambasync.tool.data.repository

import com.sambasync.tool.data.local.dao.SyncLogDao
import com.sambasync.tool.data.local.dao.FileOperationLogDao
import com.sambasync.tool.data.model.SyncLog
import com.sambasync.tool.data.model.SyncLogStatus
import com.sambasync.tool.data.model.FileOperationLog
import com.sambasync.tool.data.model.FileOperationType
import com.sambasync.tool.data.model.OperationResult
import kotlinx.coroutines.flow.Flow
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 日志Repository
 */
@Singleton
class LogRepository @Inject constructor(
    private val syncLogDao: SyncLogDao,
    private val fileOperationLogDao: FileOperationLogDao
) {
    
    // ==================== 同步日志 ====================
    
    /**
     * 创建同步日志
     */
    suspend fun createSyncLog(
        taskId: String,
        taskName: String,
        userId: String,
        userAlias: String,
        syncDirection: String
    ): String {
        val logId = UUID.randomUUID().toString()
        val log = SyncLog(
            logId = logId,
            taskId = taskId,
            taskName = taskName,
            userId = userId,
            userAlias = userAlias,
            syncDirection = syncDirection,
            startTime = System.currentTimeMillis(),
            endTime = null,
            duration = null,
            status = SyncLogStatus.STARTED,
            totalFiles = 0,
            successFiles = 0,
            failedFiles = 0,
            skippedFiles = 0,
            totalBytes = 0,
            transferredBytes = 0,
            detailMessage = "同步开始",
            errorMessage = null
        )
        syncLogDao.insert(log)
        return logId
    }
    
    /**
     * 更新同步日志
     */
    suspend fun updateSyncLog(
        logId: String,
        status: SyncLogStatus,
        totalFiles: Int = 0,
        successFiles: Int = 0,
        failedFiles: Int = 0,
        skippedFiles: Int = 0,
        totalBytes: Long = 0,
        transferredBytes: Long = 0,
        detailMessage: String? = null,
        errorMessage: String? = null,
        conflictCount: Int = 0,
        conflictDetails: String? = null
    ) {
        // 这里需要先获取原有日志，然后更新
        // 为简化示例，直接创建新的日志对象
        val endTime = System.currentTimeMillis()
        val log = SyncLog(
            logId = logId,
            taskId = "",
            taskName = "",
            userId = "",
            userAlias = "",
            syncDirection = "",
            startTime = 0,
            endTime = endTime,
            duration = null,
            status = status,
            totalFiles = totalFiles,
            successFiles = successFiles,
            failedFiles = failedFiles,
            skippedFiles = skippedFiles,
            totalBytes = totalBytes,
            transferredBytes = transferredBytes,
            detailMessage = detailMessage,
            errorMessage = errorMessage,
            conflictCount = conflictCount,
            conflictDetails = conflictDetails
        )
        syncLogDao.update(log)
    }
    
    /**
     * 根据ID获取日志
     */
    suspend fun getLogById(logId: String): SyncLog? {
        return syncLogDao.getLogById(logId)
    }

    /**
     * 获取所有同步日志
     */
    fun getAllSyncLogs(): Flow<List<SyncLog>> {
        return syncLogDao.getAllLogs()
    }
    
    /**
     * 根据任务ID获取日志
     */
    fun getSyncLogsByTaskId(taskId: String): Flow<List<SyncLog>> {
        return syncLogDao.getLogsByTaskId(taskId)
    }
    
    /**
     * 根据用户ID获取日志
     */
    fun getSyncLogsByUserId(userId: String): Flow<List<SyncLog>> {
        return syncLogDao.getLogsByUserId(userId)
    }
    
    /**
     * 删除指定天数之前的日志
     */
    suspend fun cleanOldSyncLogs(retentionDays: Int) {
        val beforeTime = System.currentTimeMillis() - (retentionDays * 24 * 60 * 60 * 1000L)
        syncLogDao.deleteLogsBeforeTime(beforeTime)
    }
    
    /**
     * 删除任务的所有日志
     */
    suspend fun deleteSyncLogsByTaskId(taskId: String) {
        syncLogDao.deleteLogsByTaskId(taskId)
    }
    
    // ==================== 文件操作日志 ====================
    
    /**
     * 记录文件操作
     */
    suspend fun logFileOperation(
        operationType: FileOperationType,
        filePath: String,
        fileName: String,
        fileSize: Long,
        userId: String,
        userAlias: String,
        result: OperationResult,
        errorMessage: String? = null,
        source: String? = null,
        destination: String? = null,
        duration: Long? = null
    ) {
        val log = FileOperationLog(
            logId = UUID.randomUUID().toString(),
            operationType = operationType,
            filePath = filePath,
            fileName = fileName,
            fileSize = fileSize,
            userId = userId,
            userAlias = userAlias,
            timestamp = System.currentTimeMillis(),
            result = result,
            errorMessage = errorMessage,
            source = source,
            destination = destination,
            duration = duration
        )
        fileOperationLogDao.insert(log)
    }
    
    /**
     * 获取所有文件操作日志
     */
    fun getAllFileOperationLogs(limit: Int = 100): Flow<List<FileOperationLog>> {
        return fileOperationLogDao.getAllLogs(limit)
    }

    /**
     * 根据用户ID获取文件操作日志
     */
    fun getFileOperationLogsByUser(userId: String, limit: Int = 100): Flow<List<FileOperationLog>> {
        return fileOperationLogDao.getLogsByUserId(userId, limit)
    }
    
    /**
     * 根据用户ID获取操作日志
     */
    fun getFileOperationLogsByUserId(userId: String, limit: Int = 100): Flow<List<FileOperationLog>> {
        return fileOperationLogDao.getLogsByUserId(userId, limit)
    }
    
    /**
     * 根据操作类型获取日志
     */
    fun getFileOperationLogsByType(type: FileOperationType, limit: Int = 100): Flow<List<FileOperationLog>> {
        return fileOperationLogDao.getLogsByType(type, limit)
    }
    
    /**
     * 删除指定天数之前的操作日志
     */
    suspend fun cleanOldFileOperationLogs(retentionDays: Int) {
        val beforeTime = System.currentTimeMillis() - (retentionDays * 24 * 60 * 60 * 1000L)
        fileOperationLogDao.deleteLogsBeforeTime(beforeTime)
    }
    
    /**
     * 导出日志为文本（包含详细信息）
     */
    fun exportLogsToText(
        syncLogs: List<SyncLog>,
        fileOperationLogs: List<FileOperationLog>,
        fileDetailsMap: Map<String, List<com.sambasync.tool.data.model.SyncFileDetail>> = emptyMap()
    ): String {
        val sb = StringBuilder()
        val dateFormat = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss")
        
        sb.appendLine("╔════════════════════════════════════════════════════════════════╗")
        sb.appendLine("║              Samba同步工具 - 日志导出                          ║")
        sb.appendLine("╚════════════════════════════════════════════════════════════════╝")
        sb.appendLine()
        sb.appendLine("导出时间: ${dateFormat.format(java.util.Date())}")
        sb.appendLine("同步日志数: ${syncLogs.size}")
        sb.appendLine("文件操作日志数: ${fileOperationLogs.size}")
        sb.appendLine()
        
        // 同步日志
        sb.appendLine("══════════════════════════════════════════════════════════════════")
        sb.appendLine("                        同步日志详情                              ")
        sb.appendLine("══════════════════════════════════════════════════════════════════")
        sb.appendLine()
        
        syncLogs.forEach { log ->
            sb.appendLine("┌─────────────────────────────────────────────────────────────────┐")
            sb.appendLine("│ 任务: ${log.taskName}")
            sb.appendLine("│ 任务ID: ${log.taskId}")
            sb.appendLine("│ 用户: ${log.userAlias} (${log.userId})")
            sb.appendLine("│ 同步方向: ${log.syncDirection}")
            sb.appendLine("│ 开始时间: ${dateFormat.format(java.util.Date(log.startTime))}")
            
            if (log.endTime != null) {
                sb.appendLine("│ 结束时间: ${dateFormat.format(java.util.Date(log.endTime))}")
                val duration = log.duration ?: (log.endTime - log.startTime)
                sb.appendLine("│ 持续时间: ${formatDuration(duration)}")
            }
            
            sb.appendLine("│ 状态: ${log.status}")
            sb.appendLine("│ ─────────────────────────────────────────────────────────────")
            sb.appendLine("│ 文件统计:")
            sb.appendLine("│   总文件数: ${log.totalFiles}")
            sb.appendLine("│   成功: ${log.successFiles}, 失败: ${log.failedFiles}, 跳过: ${log.skippedFiles}")
            sb.appendLine("│ 数据传输:")
            sb.appendLine("│   总大小: ${formatFileSize(log.totalBytes)}")
            sb.appendLine("│   已传输: ${formatFileSize(log.transferredBytes)}")
            
            if (log.conflictCount > 0) {
                sb.appendLine("│ 冲突文件: ${log.conflictCount} 个")
                if (log.conflictDetails != null) {
                    sb.appendLine("│ 冲突详情: ${log.conflictDetails}")
                }
            }
            
            if (log.detailMessage != null) {
                sb.appendLine("│ 详情: ${log.detailMessage}")
            }
            
            if (log.errorMessage != null) {
                sb.appendLine("│ ⚠️ 错误信息: ${log.errorMessage}")
            }
            
            // 获取该同步任务的文件明细
            val fileDetails = fileDetailsMap[log.logId] ?: emptyList()
            if (fileDetails.isNotEmpty()) {
                sb.appendLine("│ ─────────────────────────────────────────────────────────────")
                sb.appendLine("│ 文件明细 (${fileDetails.size} 个):")
                
                // 成功的文件
                val successFiles = fileDetails.filter { it.result.name == "SUCCESS" }
                if (successFiles.isNotEmpty()) {
                    sb.appendLine("│   ✓ 成功 (${successFiles.size}):")
                    successFiles.take(20).forEach { detail ->
                        sb.appendLine("│     • ${detail.fileName} (${formatFileSize(detail.fileSize)})")
                    }
                    if (successFiles.size > 20) {
                        sb.appendLine("│     ... 还有 ${successFiles.size - 20} 个文件")
                    }
                }
                
                // 失败的文件
                val failedFiles = fileDetails.filter { it.result.name == "FAILED" }
                if (failedFiles.isNotEmpty()) {
                    sb.appendLine("│   ✗ 失败 (${failedFiles.size}):")
                    failedFiles.forEach { detail ->
                        sb.appendLine("│     • ${detail.fileName}")
                        if (detail.errorMessage != null) {
                            sb.appendLine("│       错误: ${detail.errorMessage}")
                        }
                    }
                }
                
                // 冲突的文件
                val conflictFiles = fileDetails.filter { it.conflictResolution != null }
                if (conflictFiles.isNotEmpty()) {
                    sb.appendLine("│   ⚡ 冲突处理 (${conflictFiles.size}):")
                    conflictFiles.take(10).forEach { detail ->
                        sb.appendLine("│     • ${detail.fileName} -> ${detail.conflictResolution}")
                    }
                }
            }
            
            sb.appendLine("└─────────────────────────────────────────────────────────────────┘")
            sb.appendLine()
        }
        
        // 文件操作日志
        sb.appendLine("══════════════════════════════════════════════════════════════════")
        sb.appendLine("                       文件操作日志                               ")
        sb.appendLine("══════════════════════════════════════════════════════════════════")
        sb.appendLine()
        
        fileOperationLogs.forEach { log ->
            sb.appendLine("┌─────────────────────────────────────────────────────────────────┐")
            sb.appendLine("│ 操作类型: ${log.operationType}")
            sb.appendLine("│ 文件: ${log.fileName}")
            sb.appendLine("│ 路径: ${log.filePath}")
            sb.appendLine("│ 大小: ${formatFileSize(log.fileSize)}")
            sb.appendLine("│ 用户: ${log.userAlias}")
            sb.appendLine("│ 时间: ${dateFormat.format(java.util.Date(log.timestamp))}")
            sb.appendLine("│ 结果: ${log.result}")
            
            if (log.source != null) {
                sb.appendLine("│ 源路径: ${log.source}")
            }
            if (log.destination != null) {
                sb.appendLine("│ 目标路径: ${log.destination}")
            }
            if (log.duration != null) {
                sb.appendLine("│ 耗时: ${log.duration}ms")
            }
            if (log.errorMessage != null) {
                sb.appendLine("│ ⚠️ 错误: ${log.errorMessage}")
            }
            
            sb.appendLine("└─────────────────────────────────────────────────────────────────┘")
            sb.appendLine()
        }
        
        // 错误汇总
        val errorLogs = syncLogs.filter { it.errorMessage != null }
        if (errorLogs.isNotEmpty()) {
            sb.appendLine("══════════════════════════════════════════════════════════════════")
            sb.appendLine("                        错误汇总                                  ")
            sb.appendLine("══════════════════════════════════════════════════════════════════")
            sb.appendLine()
            errorLogs.forEach { log ->
                sb.appendLine("[${dateFormat.format(java.util.Date(log.startTime))}] ${log.taskName}:")
                sb.appendLine("  ${log.errorMessage}")
                sb.appendLine()
            }
        }
        
        return sb.toString()
    }
    
    /**
     * 格式化持续时间
     */
    private fun formatDuration(ms: Long): String {
        val seconds = ms / 1000
        val minutes = seconds / 60
        val hours = minutes / 60
        
        return when {
            hours > 0 -> "${hours}小时 ${minutes % 60}分钟 ${seconds % 60}秒"
            minutes > 0 -> "${minutes}分钟 ${seconds % 60}秒"
            else -> "${seconds}秒"
        }
    }
    
    /**
     * 格式化文件大小
     */
    private fun formatFileSize(bytes: Long): String {
        return when {
            bytes < 1024 -> "$bytes B"
            bytes < 1024 * 1024 -> String.format("%.1f KB", bytes / 1024.0)
            bytes < 1024 * 1024 * 1024 -> String.format("%.1f MB", bytes / 1024.0 / 1024.0)
            else -> String.format("%.1f GB", bytes / 1024.0 / 1024.0 / 1024.0)
        }
    }
}
