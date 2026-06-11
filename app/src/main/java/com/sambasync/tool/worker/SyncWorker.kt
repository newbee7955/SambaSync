package com.sambasync.tool.worker

import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.sambasync.tool.core.network.NetworkHelper
import com.sambasync.tool.core.notification.NotificationHelper
import com.sambasync.tool.core.sync.SyncEngine
import com.sambasync.tool.data.model.*
import com.sambasync.tool.data.repository.SyncTaskRepository
import com.sambasync.tool.data.repository.SyncFileDetailRepository
import com.sambasync.tool.data.repository.SambaUserRepository
import com.sambasync.tool.data.local.dao.SyncLogDao
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collect
import java.util.UUID

/**
 * 同步Worker
 * 后台执行同步任务
 */
@HiltWorker
class SyncWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val syncTaskRepository: SyncTaskRepository,
    private val syncEngine: SyncEngine,
    private val syncFileDetailRepository: SyncFileDetailRepository,
    private val syncLogDao: SyncLogDao,
    private val sambaUserRepository: SambaUserRepository,
    private val notificationHelper: NotificationHelper,
    private val networkHelper: NetworkHelper
) : CoroutineWorker(context, params) {
    
    companion object {
        private const val TAG = "SyncWorker"
        const val KEY_TASK_ID = "task_id"
        const val KEY_PROGRESS = "progress"
        const val KEY_MESSAGE = "message"
        const val KEY_ERROR = "error"
        const val WORK_NAME_PREFIX = "sync_task_"
        
        // 设置相关常量
        private const val PREFS_NAME = "app_settings"
        private const val KEY_ONLY_WIFI_SYNC = "only_wifi_sync"
        private const val KEY_NOTIFY_ON_START = "notify_on_start"
        private const val KEY_NOTIFY_ON_COMPLETE = "notify_on_complete"
        private const val KEY_NOTIFY_ON_FAILED = "notify_on_failed"
        private const val KEY_NOTIFY_ON_CONFLICT = "notify_on_conflict"
    }
    
    private var syncLogId: String? = null
    private val fileDetails = mutableListOf<SyncFileDetail>()
    
    override suspend fun doWork(): Result {
        val taskId = inputData.getString(KEY_TASK_ID) ?: return Result.failure()
        
        // 读取设置
        val prefs = applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val onlyWifiSync = prefs.getBoolean(KEY_ONLY_WIFI_SYNC, true)
        val notifyOnStart = prefs.getBoolean(KEY_NOTIFY_ON_START, true)
        val notifyOnComplete = prefs.getBoolean(KEY_NOTIFY_ON_COMPLETE, true)
        val notifyOnFailed = prefs.getBoolean(KEY_NOTIFY_ON_FAILED, true)
        val notifyOnConflict = prefs.getBoolean(KEY_NOTIFY_ON_CONFLICT, true)
        
        // 检查网络状态
        val networkState = networkHelper.getCurrentNetworkState()
        
        // 如果设置了仅WiFi同步，但当前不是WiFi网络，则跳过同步
        if (onlyWifiSync && !networkState.isWifi) {
            Log.w(TAG, "设置了仅WiFi同步，但当前网络类型为: ${networkState.networkType}，跳过同步")
            return Result.failure(workDataOf(KEY_ERROR to "当前不是WiFi网络，已跳过同步（可在设置中关闭仅WiFi同步选项）"))
        }
        
        // 检查网络连接
        if (!networkState.isConnected) {
            Log.w(TAG, "无网络连接，跳过同步")
            return Result.failure(workDataOf(KEY_ERROR to "无网络连接"))
        }
        
        var startTime = 0L
        var syncLog: SyncLog? = null
        var totalFilesCount = 0
        var successCount = 0
        var failedCount = 0
        var totalBytes = 0L
        var transferredBytes = 0L
        var scanSummary: String? = null
        var waitingForConflictResolution = false
        var conflictMessage: String? = null

        return try {
            // 获取任务配置
            val task = syncTaskRepository.getTaskById(taskId)
                ?: return Result.failure(workDataOf(KEY_ERROR to "任务不存在"))
            
            // 获取用户信息
            val user = sambaUserRepository.getUserById(task.associatedUserId)
                ?: return Result.failure(workDataOf(KEY_ERROR to "用户不存在"))
            
            // 显示同步开始通知（根据设置）
            notificationHelper.showSyncStartNotificationIfNeeded(task.taskName, notifyOnStart)
            
            // 设置为前台服务，确保退出应用后任务继续执行
            setForeground(createForegroundInfo(task.taskName, 0, "正在准备同步..."))
            
            // 创建同步日志记录
            syncLogId = UUID.randomUUID().toString()
            startTime = System.currentTimeMillis()
            syncLog = SyncLog(
                logId = syncLogId!!,
                taskId = taskId,
                taskName = task.taskName,
                userId = user.userId,
                userAlias = user.userAlias,
                syncDirection = task.syncDirection.name,
                startTime = startTime,
                endTime = null,
                duration = null,
                status = SyncLogStatus.RUNNING,
                totalFiles = 0,
                successFiles = 0,
                failedFiles = 0,
                skippedFiles = 0,
                totalBytes = 0L,
                transferredBytes = 0L,
                detailMessage = null,
                errorMessage = null
            )
            syncLogDao.insert(syncLog!!)
            
            // 更新任务状态为运行中
            syncTaskRepository.updateTaskSyncStatus(
                taskId = taskId,
                status = SyncStatus.RUNNING
            )
            
            // 执行同步
            var lastProgress = 0
            
            syncEngine.executeSync(task)
                .catch { e ->
                    Log.e(TAG, "同步失败: ${e.message}", e)
                    // 更新同步日志为失败
                    val endTime = System.currentTimeMillis()
                    syncLogDao.update(
                        syncLog.copy(
                            endTime = endTime,
                            duration = endTime - startTime,
                            status = SyncLogStatus.FAILED,
                            totalFiles = totalFilesCount,
                            successFiles = successCount,
                            failedFiles = failedCount,
                            totalBytes = totalBytes,
                            transferredBytes = transferredBytes,
                            errorMessage = e.message
                        )
                    )
                    // 保存文件明细
                    saveFileDetails()
                    // 同步失败
                    syncTaskRepository.updateTaskSyncStatus(
                        taskId = taskId,
                        status = SyncStatus.FAILED
                    )
                    throw e
                }
                .collect { progress ->
                    // 更新进度
                    lastProgress = progress.progress
                    totalFilesCount = progress.totalFiles
                    totalBytes = progress.totalBytes
                    transferredBytes = progress.syncedBytes
                    if (progress.scanSummary != null) {
                        scanSummary = progress.scanSummary
                    }
                    
                    // 检查是否需要用户处理冲突
                    if (progress.needUserInput) {
                        waitingForConflictResolution = true
                        conflictMessage = progress.message
                        // 发送冲突通知
                        notificationHelper.showConflictNotificationIfNeeded(
                            task.taskName,
                            progress.message.filter { it.isDigit() }.toIntOrNull() ?: 1,
                            notifyOnConflict
                        )
                        // 更新任务状态为需要用户处理
                        syncTaskRepository.updateTaskSyncStatus(
                            taskId = taskId,
                            status = SyncStatus.WAITING_FOR_CONFLICT_RESOLUTION
                        )
                        return@collect
                    }
                    
                    setProgress(workDataOf(
                        KEY_PROGRESS to progress.progress,
                        KEY_MESSAGE to progress.message
                    ))
                    
                    // 只有在进度变化较大时才更新前台通知，避免过于频繁的更新
                    if (progress.progress % 5 == 0 || progress.progress == 100) { // 每5%更新一次，或在完成时
                        // 更新前台服务通知
                        setForeground(createForegroundInfo(task.taskName, progress.progress, progress.message))
                    }
                    
                    // 记录当前文件明细（仅在文件完成时记录）
                    if (progress.currentFile != null) {
                        val isSuccess = progress.message.contains("完成") || progress.message.contains("成功")
                        val isFailed = progress.message.contains("失败")
                        
                        if (isSuccess || isFailed) {
                            recordFileDetail(
                                taskId = taskId,
                                fileName = progress.currentFile,
                                phase = progress.phase,
                                syncDirection = task.syncDirection,
                                fileSize = progress.currentFileSize,
                                isSuccess = isSuccess && !isFailed  // 如果同时包含成功和失败，则视为失败
                            )
                        }
                    }
                    
                    // 统计成功和失败数
                    successCount = progress.syncedFiles
                    failedCount = progress.filesProcessed - progress.syncedFiles
                }

            if (waitingForConflictResolution) {
                val endTime = System.currentTimeMillis()
                syncLog?.let {
                    syncLogDao.update(
                        it.copy(
                            endTime = endTime,
                            duration = endTime - startTime,
                            status = SyncLogStatus.PARTIAL_SUCCESS,
                            totalFiles = totalFilesCount,
                            successFiles = successCount,
                            failedFiles = failedCount,
                            skippedFiles = 0,
                            totalBytes = totalBytes,
                            transferredBytes = transferredBytes,
                            detailMessage = conflictMessage ?: scanSummary,
                            errorMessage = conflictMessage
                        )
                    )
                }
                saveFileDetails()
                return Result.failure(workDataOf(
                    KEY_ERROR to (conflictMessage ?: "存在需要手动处理的冲突")
                ))
            }
            
            // 保存所有文件明细
            saveFileDetails()
            
            // 更新同步日志为成功
            val endTime = System.currentTimeMillis()
            syncLog?.let {
                syncLogDao.update(
                    it.copy(
                        endTime = endTime,
                        duration = endTime - startTime,
                        status = SyncLogStatus.SUCCESS,
                        totalFiles = totalFilesCount,
                        successFiles = successCount,
                        failedFiles = failedCount,
                        skippedFiles = 0,
                        totalBytes = totalBytes,
                        transferredBytes = transferredBytes,
                        detailMessage = scanSummary
                    )
                )
            }
            
            // 同步成功
            syncTaskRepository.updateTaskSyncStatus(
                taskId = taskId,
                status = SyncStatus.SUCCESS
            )
            
            // 显示完成通知（根据设置）
            notificationHelper.showSyncCompleteNotificationIfNeeded(task.taskName, successCount, notifyOnComplete)
            
            Result.success(workDataOf(
                KEY_PROGRESS to 100,
                KEY_MESSAGE to "同步完成"
            ))
            
        } catch (e: CancellationException) {
            Log.i(TAG, "同步任务被取消: $taskId")
            
            // 从文件明细计算实际统计数据（在保存之前计算）
            val actualSuccessCount = fileDetails.count { it.result == SyncFileResult.SUCCESS }
            val actualFailedCount = fileDetails.count { it.result == SyncFileResult.FAILED }
            val actualTransferredBytes = fileDetails.filter { it.result == SyncFileResult.SUCCESS }.sumOf { it.fileSize }
            
            // 保存已处理的文件明细
            saveFileDetails()
            
            // 更新同步日志为取消状态
            val endTime = System.currentTimeMillis()
            syncLog?.let {
                syncLogDao.update(
                    it.copy(
                        endTime = endTime,
                        duration = endTime - startTime,
                        status = SyncLogStatus.CANCELLED,
                        totalFiles = actualSuccessCount + actualFailedCount,
                        successFiles = actualSuccessCount,
                        failedFiles = actualFailedCount,
                        totalBytes = actualTransferredBytes,
                        transferredBytes = actualTransferredBytes,
                        detailMessage = "任务被用户手动取消，已同步 $actualSuccessCount 个文件"
                    )
                )
            }
            // 更新任务状态为 CANCELLED
            syncTaskRepository.updateTaskSyncStatus(taskId, SyncStatus.CANCELLED)
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "同步异常: ${e.message}", e)

            // 从文件明细计算实际统计数据
            val actualSuccessCount = fileDetails.count { it.result == SyncFileResult.SUCCESS }
            val actualFailedCount = fileDetails.count { it.result == SyncFileResult.FAILED }
            val actualTransferredBytes = fileDetails.filter { it.result == SyncFileResult.SUCCESS }.sumOf { it.fileSize }

            // 保存已处理的文件明细
            saveFileDetails()

            // 更新同步日志为失败状态
            val endTime = System.currentTimeMillis()
            syncLog?.let {
                syncLogDao.update(
                    it.copy(
                        endTime = endTime,
                        duration = endTime - startTime,
                        status = SyncLogStatus.FAILED,
                        totalFiles = actualSuccessCount + actualFailedCount,
                        successFiles = actualSuccessCount,
                        failedFiles = actualFailedCount,
                        totalBytes = actualTransferredBytes,
                        transferredBytes = actualTransferredBytes,
                        errorMessage = e.message
                    )
                )
            }

            // 更新任务状态为失败
            syncTaskRepository.updateTaskSyncStatus(taskId, SyncStatus.FAILED)

            // 显示失败通知（根据设置）
            syncLog?.let {
                notificationHelper.showSyncErrorNotificationIfNeeded(it.taskName, e.message ?: "未知错误", notifyOnFailed)
            }

            Result.failure(workDataOf(
                KEY_ERROR to (e.message ?: "未知错误")
            ))
        }
    }
    
    /**
     * 创建前台服务信息
     */
    private fun createForegroundInfo(taskName: String, progress: Int, message: String?): ForegroundInfo {
        val notification = notificationHelper.createSyncProgressNotification(
            taskName = taskName,
            progress = progress,
            currentFile = message
        )
        // Android 14+ 需要指定前台服务类型
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ForegroundInfo(
                NotificationHelper.NOTIFICATION_ID_SYNC,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            ForegroundInfo(NotificationHelper.NOTIFICATION_ID_SYNC, notification)
        }
    }

    /**
     * 记录文件同步明细
     */
    private fun recordFileDetail(
        taskId: String,
        fileName: String,
        phase: SyncPhase,
        syncDirection: SyncDirection,
        fileSize: Long = 0L,
        isSuccess: Boolean = true
    ) {
        try {
            // 根据阶段和方向决定操作类型
            val operationType = when {
                syncDirection == SyncDirection.LOCAL_TO_REMOTE -> SyncOperationType.UPLOAD
                syncDirection == SyncDirection.REMOTE_TO_LOCAL -> SyncOperationType.DOWNLOAD
                syncDirection == SyncDirection.BIDIRECTIONAL -> {
                    // 双向同步，根据文件名判断（简化处理）
                    SyncOperationType.UPLOAD
                }
                else -> return // 非同步阶段，不记录
            }
            
            val now = System.currentTimeMillis()
            val detail = SyncFileDetail(
                detailId = UUID.randomUUID().toString(),
                syncLogId = syncLogId ?: return,
                taskId = taskId,
                fileName = fileName,
                relativePath = fileName,
                fullPath = fileName,
                fileSize = fileSize,
                operationType = operationType,
                syncDirection = syncDirection.name,
                result = if (isSuccess) SyncFileResult.SUCCESS else SyncFileResult.FAILED,
                startTime = now,
                endTime = now
            )
            
            fileDetails.add(detail)
            Log.d(TAG, "记录文件明细: $fileName, 类型: $operationType, 结果: ${detail.result}")
        } catch (e: Exception) {
            Log.e(TAG, "记录文件明细失败: ${e.message}", e)
        }
    }
    
    /**
     * 保存文件明细到数据库
     */
    private suspend fun saveFileDetails() {
        if (fileDetails.isEmpty()) {
            Log.d(TAG, "没有文件明细需要保存")
            return
        }
        
        try {
            syncFileDetailRepository.insertDetails(fileDetails)
            Log.d(TAG, "保存 ${fileDetails.size} 条文件明细")
            fileDetails.clear()
        } catch (e: Exception) {
            Log.e(TAG, "保存文件明细失败: ${e.message}", e)
        }
    }
}
