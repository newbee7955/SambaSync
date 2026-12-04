package com.sambasync.tool.core.notification

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.sambasync.tool.R
import com.sambasync.tool.ui.MainActivity
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 通知管理器
 * 负责创建和管理应用内的各种通知
 */
@Singleton
class NotificationHelper @Inject constructor(
    @ApplicationContext private val context: Context
) {
    companion object {
        const val CHANNEL_ID_SYNC = "sync_progress_channel"
        const val CHANNEL_ID_COMPLETE = "sync_complete_channel"
        const val CHANNEL_ID_ERROR = "sync_error_channel"
        const val CHANNEL_ID_CONFLICT = "conflict_channel"
        const val CHANNEL_ID_UPLOAD = "upload_progress_channel"
        
        const val CHANNEL_NAME_SYNC = "同步进度"
        const val CHANNEL_NAME_COMPLETE = "同步完成"
        const val CHANNEL_NAME_ERROR = "同步错误"
        const val CHANNEL_NAME_CONFLICT = "文件冲突"
        const val CHANNEL_NAME_UPLOAD = "上传进度"
        
        const val NOTIFICATION_ID_SYNC = 1001
        const val NOTIFICATION_ID_UPLOAD = 2000
    }

    val notificationManager: NotificationManager =
        context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    init {
        createNotificationChannels()
    }

    /**
     * 创建通知渠道（Android 8.0+）
     */
    fun runNotification(runId: String, taskName: String, message: String, percent: Int?, channel: String = CHANNEL_ID_SYNC): Notification {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            data = android.net.Uri.Builder().scheme("sambasync").authority("run").appendPath(runId).build()
            putExtra("sync_log_id", runId)
        }
        val open = PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return NotificationCompat.Builder(context, channel).setSmallIcon(R.drawable.ic_tasks)
            .setContentTitle(taskName).setContentText(message).setContentIntent(open)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setOnlyAlertOnce(true).setOngoing(percent != null)
            .setAutoCancel(percent == null).apply { if (percent != null) setProgress(100, percent.coerceAtLeast(0), percent < 0) }.build()
    }

    fun showRunResult(log: com.sambasync.tool.data.model.SyncLog) {
        val channel = when (log.status) {
            com.sambasync.tool.data.model.SyncLogStatus.SUCCESS -> CHANNEL_ID_COMPLETE
            com.sambasync.tool.data.model.SyncLogStatus.WAITING -> CHANNEL_ID_CONFLICT
            else -> CHANNEL_ID_ERROR
        }
        val message = "${log.detailMessage.orEmpty()} · 成功 ${log.successFiles}，失败 ${log.failedFiles}，跳过 ${log.skippedFiles}"
        context.getSystemService(NotificationManager::class.java).notify(log.logId, 1,
            runNotification(log.logId, log.taskName, message, null, channel))
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            // 同步进度通知渠道
            val syncChannel = NotificationChannel(
                CHANNEL_ID_SYNC,
                CHANNEL_NAME_SYNC,
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "显示文件同步进度"
                setShowBadge(false)
            }

            // 同步完成通知渠道
            val completeChannel = NotificationChannel(
                CHANNEL_ID_COMPLETE,
                CHANNEL_NAME_COMPLETE,
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "同步任务完成后的通知"
                setShowBadge(true)
            }

            // 错误通知渠道
            val errorChannel = NotificationChannel(
                CHANNEL_ID_ERROR,
                CHANNEL_NAME_ERROR,
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "显示同步错误信息"
                setShowBadge(true)
            }

            // 冲突通知渠道
            val conflictChannel = NotificationChannel(
                CHANNEL_ID_CONFLICT,
                CHANNEL_NAME_CONFLICT,
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "文件冲突需要手动处理时的通知"
                setShowBadge(true)
            }

            // 上传进度通知渠道
            val uploadChannel = NotificationChannel(
                CHANNEL_ID_UPLOAD,
                CHANNEL_NAME_UPLOAD,
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "显示文件上传进度"
                setShowBadge(false)
            }

            notificationManager.createNotificationChannels(
                listOf(syncChannel, completeChannel, errorChannel, conflictChannel, uploadChannel)
            )
        }
    }

    /**
     * 显示同步进度通知
     * @param taskName 任务名称
     * @param progress 进度（0-100）
     * @param currentFile 当前处理的文件名
     */
    fun showSyncProgressNotification(
        taskName: String,
        progress: Int,
        currentFile: String? = null
    ) {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val contentText = if (currentFile != null) {
            "正在同步: $currentFile"
        } else {
            "同步进度: $progress%"
        }

        val notification = NotificationCompat.Builder(context, CHANNEL_ID_SYNC)
            .setContentTitle(taskName)
            .setContentText(contentText)
            .setSmallIcon(R.drawable.ic_tasks)
            .setProgress(100, progress, false)
            .setOngoing(true)
            .setContentIntent(pendingIntent)
            .setAutoCancel(false)
            .build()

        notificationManager.notify(NOTIFICATION_ID_SYNC, notification)
    }

    /**
     * 显示同步完成通知
     * @param taskName 任务名称
     * @param fileCount 同步文件数量
     */
    fun showSyncCompleteNotification(taskName: String, fileCount: Int) {
        val intent = Intent(context, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            context,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID_COMPLETE)
            .setContentTitle("同步完成")
            .setContentText("$taskName 已成功同步 $fileCount 个文件")
            .setSmallIcon(R.drawable.ic_tasks)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .build()

        notificationManager.notify(NOTIFICATION_ID_SYNC + 2, notification)
    }

    /**
     * 显示同步失败通知
     * @param taskName 任务名称
     * @param errorMessage 错误信息
     */
    fun showSyncErrorNotification(taskName: String, errorMessage: String) {
        val intent = Intent(context, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            context,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID_ERROR)
            .setContentTitle("同步失败")
            .setContentText("$taskName: $errorMessage")
            .setSmallIcon(R.drawable.ic_tasks)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()

        notificationManager.notify(NOTIFICATION_ID_SYNC + 1, notification)
    }

    /**
     * 取消同步通知
     */
    fun cancelSyncNotification() {
        notificationManager.cancel(NOTIFICATION_ID_SYNC)
    }

    /**
     * 创建同步进度通知（不显示）
     * @param taskName 任务名称
     * @param progress 进度（0-100）
     * @param currentFile 当前处理的文件名
     * @return Notification对象
     */
    fun createSyncProgressNotification(
        taskName: String,
        progress: Int,
        currentFile: String? = null
    ): Notification {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val contentText = if (currentFile != null) {
            "正在同步: $currentFile"
        } else {
            "同步进度: $progress%"
        }

        val builder = NotificationCompat.Builder(context, CHANNEL_ID_SYNC)
            .setContentTitle(taskName)
            .setContentText(contentText)
            .setSmallIcon(R.drawable.ic_tasks)
            .setProgress(100, progress, false)
            .setOngoing(true)
            .setContentIntent(pendingIntent)
            .setAutoCancel(false)
            .setPriority(NotificationCompat.PRIORITY_LOW)

        return builder.build()
    }

    /**
     * 创建上传进度通知（不显示）
     * @param fileName 文件名
     * @param progress 进度（0-100）
     * @param currentMessage 当前消息
     * @return Notification对象
     */
    fun createUploadProgressNotification(
        fileName: String,
        progress: Int,
        currentMessage: String? = null
    ): Notification {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val contentText = if (currentMessage != null) {
            currentMessage
        } else {
            "上传进度: $progress%"
        }

        val builder = NotificationCompat.Builder(context, CHANNEL_ID_UPLOAD)
            .setContentTitle("正在上传: $fileName")
            .setContentText(contentText)
            .setSmallIcon(R.drawable.ic_tasks)
            .setProgress(100, progress, false)
            .setOngoing(true)
            .setContentIntent(pendingIntent)
            .setAutoCancel(false)
            .setPriority(NotificationCompat.PRIORITY_LOW)

        return builder.build()
    }

    /**
     * 显示上传完成通知
     * @param fileName 文件名
     * @param fileSize 文件大小
     */
    fun showUploadCompleteNotification(fileName: String, fileSize: Long) {
        val intent = Intent(context, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            context,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val sizeText = formatFileSize(fileSize)
        val notification = NotificationCompat.Builder(context, CHANNEL_ID_COMPLETE)
            .setContentTitle("上传完成")
            .setContentText("$fileName ($sizeText) 已成功上传")
            .setSmallIcon(R.drawable.ic_tasks)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .build()

        notificationManager.notify(NOTIFICATION_ID_UPLOAD + 1, notification)
    }

    /**
     * 显示上传失败通知
     * @param fileName 文件名
     * @param errorMessage 错误信息
     */
    fun showUploadErrorNotification(fileName: String, errorMessage: String) {
        val intent = Intent(context, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            context,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID_ERROR)
            .setContentTitle("上传失败")
            .setContentText("$fileName: $errorMessage")
            .setSmallIcon(R.drawable.ic_tasks)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()

        notificationManager.notify(NOTIFICATION_ID_UPLOAD + 2, notification)
    }

    /**
     * 取消上传通知
     */
    fun cancelUploadNotification() {
        notificationManager.cancel(NOTIFICATION_ID_UPLOAD)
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

    /**
     * 显示冲突通知
     * @param taskName 任务名称
     * @param conflictCount 冲突文件数量
     */
    fun showConflictNotification(taskName: String, conflictCount: Int) {
        val intent = Intent(context, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            context,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID_CONFLICT)
            .setContentTitle("文件冲突")
            .setContentText("$taskName 发现 $conflictCount 个冲突文件需要处理")
            .setSmallIcon(R.drawable.ic_tasks)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()

        notificationManager.notify(NOTIFICATION_ID_SYNC + 3, notification)
    }

    /**
     * 显示同步开始通知（根据设置）
     * @param taskName 任务名称
     * @param notifyEnabled 是否启用通知
     */
    fun showSyncStartNotificationIfNeeded(taskName: String, notifyEnabled: Boolean) {
        if (!notifyEnabled) return
        
        val intent = Intent(context, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            context,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID_SYNC)
            .setContentTitle("同步开始")
            .setContentText("$taskName 开始同步")
            .setSmallIcon(R.drawable.ic_tasks)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

        notificationManager.notify(NOTIFICATION_ID_SYNC + 10, notification)
    }

    /**
     * 显示同步完成通知（根据设置）
     * @param taskName 任务名称
     * @param fileCount 同步文件数量
     * @param notifyEnabled 是否启用通知
     */
    fun showSyncCompleteNotificationIfNeeded(taskName: String, fileCount: Int, notifyEnabled: Boolean) {
        if (!notifyEnabled) return
        showSyncCompleteNotification(taskName, fileCount)
    }

    /**
     * 显示同步失败通知（根据设置）
     * @param taskName 任务名称
     * @param errorMessage 错误信息
     * @param notifyEnabled 是否启用通知
     */
    fun showSyncErrorNotificationIfNeeded(taskName: String, errorMessage: String, notifyEnabled: Boolean) {
        if (!notifyEnabled) return
        showSyncErrorNotification(taskName, errorMessage)
    }

    /**
     * 显示冲突通知（根据设置）
     * @param taskName 任务名称
     * @param conflictCount 冲突文件数量
     * @param notifyEnabled 是否启用通知
     */
    fun showConflictNotificationIfNeeded(taskName: String, conflictCount: Int, notifyEnabled: Boolean) {
        if (!notifyEnabled) return
        showConflictNotification(taskName, conflictCount)
    }

    /**
     * 取消所有通知
     */
    fun cancelAllNotifications() {
        notificationManager.cancelAll()
    }
}
