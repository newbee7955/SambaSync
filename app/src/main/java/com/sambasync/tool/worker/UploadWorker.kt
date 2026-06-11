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
import com.sambasync.tool.core.notification.NotificationHelper
import com.sambasync.tool.core.samba.FileTransferService
import com.sambasync.tool.core.samba.SambaConnectionPool
import com.sambasync.tool.core.security.EncryptionService
import com.sambasync.tool.data.model.UploadProgress
import com.sambasync.tool.data.model.UploadStatus
import com.sambasync.tool.data.repository.SambaUserRepository
import com.sambasync.tool.data.repository.UploadTaskRepository
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collect
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * 上传Worker
 * 后台执行文件上传任务，支持前台服务、断点续传
 */
@HiltWorker
class UploadWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val fileTransferService: FileTransferService,
    private val uploadTaskRepository: UploadTaskRepository,
    private val sambaUserRepository: SambaUserRepository,
    private val sambaConnectionPool: SambaConnectionPool,
    private val notificationHelper: NotificationHelper,
    private val encryptionService: EncryptionService
) : CoroutineWorker(context, params) {

    companion object {
        private const val TAG = "UploadWorker"
        const val KEY_TASK_ID = "task_id"
        const val KEY_PROGRESS = "progress"
        const val KEY_MESSAGE = "message"
        const val KEY_ERROR = "error"
        const val WORK_NAME_PREFIX = "upload_task_"
    }

    override suspend fun doWork(): Result {
        val taskId = inputData.getString(KEY_TASK_ID) ?: return Result.failure()

        return try {
            // 获取上传任务
            val uploadTask = uploadTaskRepository.getTaskById(taskId)
                ?: return Result.failure(workDataOf(KEY_ERROR to "任务不存在"))

            // 获取用户信息
            val user = sambaUserRepository.getUserById(uploadTask.userId)
                ?: return Result.failure(workDataOf(KEY_ERROR to "用户不存在"))

            // 设置为前台服务，确保退出应用后任务继续执行
            setForeground(createForegroundInfo(uploadTask.fileName, 0, "准备上传..."))

            // 更新任务状态为上传中
            uploadTaskRepository.updateTaskStatus(taskId, UploadStatus.UPLOADING)
            uploadTaskRepository.markTaskStarted(taskId)

            // 获取密码并建立Samba连接
            val password = user.passwordKey?.let { encryptionService.decryptPassword(it) }
            val context = sambaConnectionPool.getConnection(user, password)

            val localFile = File(uploadTask.localFilePath)
            var lastSpeed: Long? = null

            // 执行上传（支持断点续传）
            fileTransferService.uploadFile(
                context = context,
                localFile = localFile,
                remotePath = uploadTask.remoteFilePath,
                resumeFromByte = uploadTask.transferredBytes
            )
                .catch { e ->
                    Log.e(TAG, "上传失败: ${e.message}", e)
                    // 更新任务状态为失败
                    uploadTaskRepository.updateTaskStatus(
                        taskId, 
                        UploadStatus.FAILED, 
                        e.message
                    )
                    throw e
                }
                .collect { transferredBytes ->
                    // 计算进度
                    val progress = if (uploadTask.fileSize > 0) {
                        ((transferredBytes * 100) / uploadTask.fileSize).toInt()
                    } else {
                        0
                    }

                    // 更新进度到数据库
                    uploadTaskRepository.updateTaskProgress(taskId, transferredBytes, lastSpeed)

                    // 上报进度
                    setProgress(workDataOf(
                        KEY_PROGRESS to progress,
                        KEY_MESSAGE to "已上传 ${UploadProgress.formatFileSize(transferredBytes)} / ${UploadProgress.formatFileSize(uploadTask.fileSize)}"
                    ))

                    // 更新前台通知（每5%更新一次，避免过于频繁）
                    if (progress % 5 == 0 || progress == 100) {
                        setForeground(createForegroundInfo(
                            uploadTask.fileName,
                            progress,
                            "已上传 ${UploadProgress.formatFileSize(transferredBytes)}"
                        ))
                    }
                }

            // 上传成功
            uploadTaskRepository.updateTaskStatus(taskId, UploadStatus.SUCCESS)
            uploadTaskRepository.markTaskCompleted(taskId)

            // 显示完成通知
            notificationHelper.showUploadCompleteNotification(
                uploadTask.fileName,
                uploadTask.fileSize
            )

            Log.i(TAG, "上传成功: ${uploadTask.fileName}")
            Result.success(workDataOf(
                KEY_PROGRESS to 100,
                KEY_MESSAGE to "上传完成"
            ))

        } catch (e: CancellationException) {
            Log.i(TAG, "上传任务被取消: $taskId")
            // 检查数据库状态决定如何处理
            val currentTask = uploadTaskRepository.getTaskById(taskId)
            if (currentTask != null && currentTask.status == UploadStatus.UPLOADING) {
                // 只有在仍然处于上传状态时才更新为暂停（说明是被外部取消的）
                uploadTaskRepository.updateTaskStatus(taskId, UploadStatus.PAUSED)
            }
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "上传异常: ${e.message}", e)

            // 获取任务信息
            val uploadTask = uploadTaskRepository.getTaskById(taskId)
            if (uploadTask != null) {
                // 检查是否可以重试
                if (uploadTask.retryCount < uploadTask.maxRetries) {
                    val newRetryCount = uploadTask.retryCount + 1
                    // 先更新状态信息，再递增计数（避免显示错误）
                    uploadTaskRepository.updateTaskStatus(
                        taskId,
                        UploadStatus.PENDING,
                        "上传失败，准备重试 ($newRetryCount/${uploadTask.maxRetries})"
                    )
                    uploadTaskRepository.incrementRetryCount(taskId)
                    // 返回重试
                    Result.retry()
                } else {
                    // 超过最大重试次数，标记为失败
                    uploadTaskRepository.updateTaskStatus(
                        taskId,
                        UploadStatus.FAILED,
                        e.message ?: "未知错误"
                    )
                    Result.failure(workDataOf(KEY_ERROR to (e.message ?: "未知错误")))
                }
            } else {
                Result.failure(workDataOf(KEY_ERROR to (e.message ?: "未知错误")))
            }
        }
    }

    /**
     * 创建前台服务信息
     */
    private fun createForegroundInfo(
        fileName: String,
        progress: Int,
        message: String? = null
    ): ForegroundInfo {
        // 创建上传通知
        val notification = notificationHelper.createUploadProgressNotification(
            fileName = fileName,
            progress = progress,
            currentMessage = message
        )

        // Android 14+ 需要指定前台服务类型
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ForegroundInfo(
                NotificationHelper.NOTIFICATION_ID_UPLOAD,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            ForegroundInfo(NotificationHelper.NOTIFICATION_ID_UPLOAD, notification)
        }
    }
}
