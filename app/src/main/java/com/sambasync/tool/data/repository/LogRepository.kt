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
import androidx.room.withTransaction
import com.sambasync.tool.data.local.AppDatabase

/**
 * 日志Repository
 */
@Singleton
class LogRepository @Inject constructor(
    private val syncLogDao: SyncLogDao,
    private val fileOperationLogDao: FileOperationLogDao,
    private val db: AppDatabase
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
    fun observeSyncLog(runId: String): Flow<SyncLog?> = syncLogDao.observeLog(runId)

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
        val old = syncLogDao.getLogById(logId) ?: return
        val endTime = System.currentTimeMillis()
        val log = old.copy(
            endTime = endTime, duration = endTime - old.startTime, status = status,
            totalFiles = totalFiles, successFiles = successFiles, failedFiles = failedFiles,
            skippedFiles = skippedFiles, totalBytes = totalBytes, transferredBytes = transferredBytes,
            detailMessage = detailMessage, errorMessage = errorMessage, conflictCount = conflictCount,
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

    fun observeHistoryCounts() = syncLogDao.observeHistoryCounts()
    fun observeLatestTaskLogs() = syncLogDao.observeLatestTaskLogs()

    fun observeHistoryPage(attention: Boolean, limit: Int, offset: Int) =
        if (attention) syncLogDao.observeAttentionPage(limit, offset) else syncLogDao.observeHistoryPage(limit, offset)
    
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
        db.withTransaction {
            syncLogDao.deleteLogsBeforeTime(beforeTime)
            pruneDetails()
        }
    }
    
    /**
     * 删除任务的所有日志
     */
    suspend fun deleteSyncLogsByTaskId(taskId: String) {
        db.withTransaction { syncLogDao.deleteLogsByTaskId(taskId); pruneDetails() }
    }

    private suspend fun pruneDetails() {
        db.runDao().pruneOperations()
        db.runDao().pruneDetails()
        db.runDao().pruneTriggers()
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
        return buildString {
            appendLine("SambaSync 诊断摘要")
            syncLogs.forEachIndexed { index, log ->
                appendLine("运行 ${index + 1}  ${log.status}  成功 ${log.successFiles}  失败 ${log.failedFiles}  跳过 ${log.skippedFiles}  字节 ${log.transferredBytes}  耗时 ${log.duration ?: 0} ms")
                fileDetailsMap[log.logId].orEmpty().groupingBy { it.operationType to it.result }.eachCount().forEach { (group, count) ->
                    appendLine("  ${group.first}  ${group.second}  $count")
                }
            }
            fileOperationLogs.groupingBy { it.operationType to it.result }.eachCount().forEach { (group, count) ->
                appendLine("文件操作 ${group.first}  ${group.second}  $count")
            }
        }
    }
}
