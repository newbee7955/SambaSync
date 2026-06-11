package com.sambasync.tool.core.upload

import android.util.Log
import androidx.work.*
import com.sambasync.tool.data.model.UploadStatus
import com.sambasync.tool.data.model.UploadTask
import com.sambasync.tool.data.repository.UploadTaskRepository
import com.sambasync.tool.worker.UploadWorker
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 上传队列管理器
 * 负责管理上传任务的添加、暂停、恢复、取消等操作
 */
@Singleton
class UploadQueueManager @Inject constructor(
    private val workManager: WorkManager,
    private val uploadTaskRepository: UploadTaskRepository
) {
    companion object {
        private const val TAG = "UploadQueueManager"
        private const val WORK_TAG_UPLOAD = "upload_task"
    }

    /**
     * 添加上传任务到队列
     * @param localFilePath 本地文件路径
     * @param remoteFilePath 远程文件路径
     * @param userId 用户ID
     * @return 任务ID
     */
    suspend fun addToQueue(
        localFilePath: String,
        remoteFilePath: String,
        userId: String
    ): String {
        // 验证文件
        val localFile = File(localFilePath)
        if (!localFile.exists()) {
            throw IllegalArgumentException("本地文件不存在: $localFilePath")
        }
        if (!localFile.canRead()) {
            throw IllegalArgumentException("无法读取本地文件: $localFilePath")
        }

        // 创建上传任务记录
        val taskId = UUID.randomUUID().toString()
        val uploadTask = UploadTask(
            taskId = taskId,
            localFilePath = localFilePath,
            remoteFilePath = remoteFilePath,
            userId = userId,
            fileName = localFile.name,
            fileSize = localFile.length(),
            status = UploadStatus.PENDING,
            createTime = System.currentTimeMillis()
        )

        // 保存到数据库
        uploadTaskRepository.insertTask(uploadTask)

        // 创建WorkManager任务
        val workRequest = OneTimeWorkRequestBuilder<UploadWorker>()
            .setInputData(
                workDataOf(UploadWorker.KEY_TASK_ID to taskId)
            )
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            )
            .addTag(WORK_TAG_UPLOAD)
            .addTag("${WORK_TAG_UPLOAD}_$taskId")
            .build()

        // 使用 enqueueUniqueWork 确保可以通过 cancelUniqueWork 正确取消
        workManager.enqueueUniqueWork(
            getUniqueWorkName(taskId),
            ExistingWorkPolicy.KEEP,
            workRequest
        )

        Log.i(TAG, "已添加上传任务: ${uploadTask.fileName}, 任务ID: $taskId")
        return taskId
    }

    /**
     * 批量添加上传任务
     * @param filePaths 文件路径列表（本地路径 -> 远程路径）
     * @param userId 用户ID
     * @return 任务ID列表
     */
    suspend fun addMultipleToQueue(
        filePaths: List<Pair<String, String>>,
        userId: String
    ): List<String> {
        val taskIds = mutableListOf<String>()
        filePaths.forEach { (localPath, remotePath) ->
            try {
                val taskId = addToQueue(localPath, remotePath, userId)
                taskIds.add(taskId)
            } catch (e: Exception) {
                Log.e(TAG, "添加上传任务失败: $localPath", e)
            }
        }
        return taskIds
    }

    /**
     * 暂停上传
     * @param taskId 任务ID
     */
    suspend fun pauseUpload(taskId: String) {
        try {
            val task = uploadTaskRepository.getTaskById(taskId)
            if (task == null) {
                Log.w(TAG, "任务不存在: $taskId")
                return
            }

            // 先更新状态为暂停，这样 Worker 收到取消信号时能正确判断
            uploadTaskRepository.updateTaskStatus(taskId, UploadStatus.PAUSED)

            // 再取消WorkManager任务
            workManager.cancelUniqueWork(getUniqueWorkName(taskId))

            Log.i(TAG, "已暂停上传: ${task.fileName}")
        } catch (e: Exception) {
            Log.e(TAG, "暂停上传失败: $taskId", e)
            throw e
        }
    }

    /**
     * 恢复上传（断点续传）
     * @param taskId 任务ID
     */
    suspend fun resumeUpload(taskId: String) {
        try {
            val task = uploadTaskRepository.getTaskById(taskId)
            if (task == null) {
                Log.w(TAG, "任务不存在: $taskId")
                return
            }

            if (task.status != UploadStatus.PAUSED && task.status != UploadStatus.FAILED) {
                Log.w(TAG, "任务状态不允许恢复: ${task.status}")
                return
            }

            // 更新状态为待执行
            uploadTaskRepository.updateTaskStatus(taskId, UploadStatus.PENDING)

            // 重新创建WorkManager任务
            val workRequest = OneTimeWorkRequestBuilder<UploadWorker>()
                .setInputData(
                    workDataOf(UploadWorker.KEY_TASK_ID to taskId)
                )
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build()
                )
                .addTag(WORK_TAG_UPLOAD)
                .addTag("${WORK_TAG_UPLOAD}_$taskId")
                .build()

            // 使用 enqueueUniqueWork 确保可以通过 cancelUniqueWork 正确取消
            workManager.enqueueUniqueWork(
                getUniqueWorkName(taskId),
                ExistingWorkPolicy.REPLACE,
                workRequest
            )

            Log.i(TAG, "已恢复上传: ${task.fileName}, 从 ${task.transferredBytes} 字节续传")
        } catch (e: Exception) {
            Log.e(TAG, "恢复上传失败: $taskId", e)
            throw e
        }
    }

    /**
     * 取消上传
     * @param taskId 任务ID
     */
    suspend fun cancelUpload(taskId: String) {
        try {
            val task = uploadTaskRepository.getTaskById(taskId)
            if (task == null) {
                Log.w(TAG, "任务不存在: $taskId")
                return
            }

            // 取消WorkManager任务
            workManager.cancelUniqueWork(getUniqueWorkName(taskId))
            
            // 更新状态为已取消
            uploadTaskRepository.updateTaskStatus(taskId, UploadStatus.CANCELLED)
            
            Log.i(TAG, "已取消上传: ${task.fileName}")
        } catch (e: Exception) {
            Log.e(TAG, "取消上传失败: $taskId", e)
            throw e
        }
    }

    /**
     * 重试上传
     * @param taskId 任务ID
     */
    suspend fun retryUpload(taskId: String) {
        try {
            val task = uploadTaskRepository.getTaskById(taskId)
            if (task == null) {
                Log.w(TAG, "任务不存在: $taskId")
                return
            }

            if (task.status != UploadStatus.FAILED) {
                Log.w(TAG, "任务状态不允许重试: ${task.status}")
                return
            }

            // 重置重试次数和传输字节数
            uploadTaskRepository.updateTaskStatus(taskId, UploadStatus.PENDING)
            uploadTaskRepository.updateTaskProgress(taskId, 0)

            // 创建新的WorkManager任务
            val workRequest = OneTimeWorkRequestBuilder<UploadWorker>()
                .setInputData(
                    workDataOf(UploadWorker.KEY_TASK_ID to taskId)
                )
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build()
                )
                .addTag(WORK_TAG_UPLOAD)
                .addTag("${WORK_TAG_UPLOAD}_$taskId")
                .build()

            // 使用 enqueueUniqueWork 确保可以通过 cancelUniqueWork 正确取消
            workManager.enqueueUniqueWork(
                getUniqueWorkName(taskId),
                ExistingWorkPolicy.REPLACE,
                workRequest
            )

            Log.i(TAG, "已重试上传: ${task.fileName}")
        } catch (e: Exception) {
            Log.e(TAG, "重试上传失败: $taskId", e)
            throw e
        }
    }

    /**
     * 删除上传任务
     * @param taskId 任务ID
     */
    suspend fun deleteUploadTask(taskId: String) {
        try {
            // 先取消任务
            workManager.cancelUniqueWork(getUniqueWorkName(taskId))
            
            // 从数据库删除
            val task = uploadTaskRepository.getTaskById(taskId)
            if (task != null) {
                uploadTaskRepository.deleteTask(task)
            }
            
            Log.i(TAG, "已删除上传任务: $taskId")
        } catch (e: Exception) {
            Log.e(TAG, "删除上传任务失败: $taskId", e)
            throw e
        }
    }

    /**
     * 清除已完成的上传任务
     */
    suspend fun clearCompletedTasks() {
        try {
            uploadTaskRepository.clearCompletedTasks()
            Log.i(TAG, "已清除完成的上传任务")
        } catch (e: Exception) {
            Log.e(TAG, "清除完成的上传任务失败", e)
            throw e
        }
    }

    /**
     * 获取所有上传任务
     */
    fun getAllUploadTasks() = uploadTaskRepository.getAllTasks()

    /**
     * 获取指定状态的上传任务
     */
    fun getUploadTasksByStatus(status: UploadStatus) = 
        uploadTaskRepository.getTasksByStatus(status)

    /**
     * 获取用户的上传任务
     */
    fun getUploadTasksByUser(userId: String) = 
        uploadTaskRepository.getTasksByUserId(userId)

    /**
     * 获取上传任务详情
     */
    suspend fun getUploadTask(taskId: String) = 
        uploadTaskRepository.getTaskById(taskId)

    /**
     * 获取任务统计信息
     */
    fun getTaskStatistics() = uploadTaskRepository.getTaskStatistics()

    /**
     * 获取唯一工作名称
     */
    private fun getUniqueWorkName(taskId: String) = 
        "${UploadWorker.WORK_NAME_PREFIX}$taskId"
}
