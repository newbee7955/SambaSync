package com.sambasync.tool.core.sync

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.sambasync.tool.core.notification.NotificationHelper
import com.sambasync.tool.data.repository.SyncTaskRepository
import com.sambasync.tool.data.model.SyncStatus
import com.sambasync.tool.data.model.SyncPhase
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.flow.catch

/**
 * 前台同步Service
 * 在前台运行同步任务，显示持久通知
 */
class ForegroundSyncWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val syncTaskRepository: SyncTaskRepository,
    private val syncEngine: SyncEngine,
    private val notificationHelper: NotificationHelper
) : CoroutineWorker(context, params) {

    companion object {
        const val KEY_TASK_ID = "task_id"
        const val KEY_PROGRESS = "progress"
        const val KEY_MESSAGE = "message"
        const val KEY_ERROR = "error"
    }

    override suspend fun doWork(): Result {
        val taskId = inputData.getString(KEY_TASK_ID) ?: return Result.failure()

        return try {
            val task = syncTaskRepository.getTaskById(taskId)
                ?: return Result.failure(workDataOf(KEY_ERROR to "任务不存在"))

            // 设置为前台服务
            setForeground(createForegroundInfo(task.taskName, 0))

            // 更新任务状态
            syncTaskRepository.updateTaskSyncStatus(taskId = taskId, status = SyncStatus.RUNNING)

            var processedFiles = 0

            // 执行同步
            syncEngine.executeSync(task)
                .catch { e ->
                    syncTaskRepository.updateTaskSyncStatus(taskId = taskId, status = SyncStatus.FAILED)
                    notificationHelper.showSyncErrorNotification(task.taskName, e.message ?: "未知错误")
                    throw e
                }
                .collect { progress ->
                    // 更新前台通知
                    setForeground(
                        createForegroundInfo(
                            task.taskName,
                            progress.progress,
                            progress.message
                        )
                    )

                    // 上报进度
                    setProgress(
                        workDataOf(
                            KEY_PROGRESS to progress.progress,
                            KEY_MESSAGE to progress.message
                        )
                    )

                    if (progress.phase == SyncPhase.COMPLETED) {
                        processedFiles = progress.filesProcessed
                    }
                }

            // 同步成功
            syncTaskRepository.updateTaskSyncStatus(taskId = taskId, status = SyncStatus.SUCCESS)
            notificationHelper.showSyncCompleteNotification(task.taskName, processedFiles)

            Result.success(
                workDataOf(
                    KEY_PROGRESS to 100,
                    KEY_MESSAGE to "同步完成"
                )
            )
        } catch (e: Exception) {
            Result.failure(workDataOf(KEY_ERROR to (e.message ?: "未知错误")))
        }
    }

    private fun createForegroundInfo(
        taskName: String,
        progress: Int,
        currentFile: String? = null
    ): ForegroundInfo {
        // 创建同步通知
        val notification = notificationHelper.createSyncProgressNotification(taskName, progress, currentFile)

        return ForegroundInfo(
            NotificationHelper.NOTIFICATION_ID_SYNC,
            notification
        )
    }
}
