package com.sambasync.tool.worker

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.net.ConnectivityManager
import android.os.Build
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.sambasync.tool.R
import com.sambasync.tool.core.notification.NotificationHelper
import com.sambasync.tool.core.samba.ProgressGate
import com.sambasync.tool.core.samba.SyncRemoteStore
import com.sambasync.tool.core.samba.copyChecked
import com.sambasync.tool.core.storage.LocalSyncStore
import com.sambasync.tool.core.storage.ReviewRequiredException
import com.sambasync.tool.core.upload.QueueFence
import com.sambasync.tool.core.upload.QueueInputStore
import com.sambasync.tool.core.upload.queueVersion
import com.sambasync.tool.data.model.UploadStatus
import com.sambasync.tool.data.model.UploadTask
import com.sambasync.tool.data.repository.UploadTaskRepository
import com.sambasync.tool.ui.MainActivity
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.io.InputStream

@HiltWorker
class UploadWorker @AssistedInject constructor(
    @Assisted context: Context, @Assisted params: WorkerParameters,
    private val remote: SyncRemoteStore, private val local: LocalSyncStore, private val tasks: UploadTaskRepository,
    private val inputs: QueueInputStore, private val fence: QueueFence, private val notices: NotificationHelper
) : CoroutineWorker(context, params) {
    companion object {
        const val KEY_TASK_ID = "task_id"
        const val KEY_PROGRESS = "progress"
        const val KEY_MESSAGE = "message"
        const val KEY_ERROR = "error"
        const val WORK_NAME_PREFIX = "upload_task_"
    }

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val id = inputData.getString(KEY_TASK_ID) ?: return@withContext Result.failure()
        fence.run(id) {
            val task = tasks.getTaskById(id) ?: return@run Result.success()
            if (!tasks.claim(id)) return@run Result.success()
            try {
                val host = Uri.parse(task.remoteFilePath).host
                val network = applicationContext.getSystemService(ConnectivityManager::class.java)
                if (host !in setOf("localhost", "127.0.0.1", "[::1]", "::1") && network.allNetworks.isEmpty()) {
                    tasks.transition(id, UploadStatus.UPLOADING, UploadStatus.PENDING, "等待本地网络")
                    return@run Result.retry()
                }
                setForeground(foreground(task, 0))
                transfer(task)
                val notification = notification(task, null)
                try { notices.notificationManager.notify(notificationId(task) xor 0x40000000, notification) }
                catch (_: SecurityException) { /* transfer history records completion when notifications are disabled */ }
                Result.success(workDataOf(KEY_PROGRESS to 100))
            } catch (e: CancellationException) {
                // The sender persists explicit pause/cancel. WorkManager reschedules a constraint stop.
                throw e
            } catch (e: Exception) {
                val transient = generateSequence<Throwable>(e) { it.cause }.take(10).any {
                    it is java.net.SocketException || it is java.net.SocketTimeoutException ||
                        it is java.net.UnknownHostException || it is jcifs.util.transport.TransportException ||
                        it is jcifs.smb.SmbException && it.ntStatus in setOf(jcifs.smb.NtStatus.NT_STATUS_NETWORK_NAME_DELETED,
                            jcifs.smb.NtStatus.NT_STATUS_CONNECTION_REFUSED)
                }
                val message = when (e) {
                    is ReviewRequiredException -> e.message ?: "需要重新核对文件"
                    is SecurityException -> "连接或目录授权已变化，请重新选择"
                    else -> if (transient) "网络中断" else "传输失败，请检查权限、文件和可用空间"
                }
                if (transient && tasks.requeue(id, "网络中断，将延迟重试")) Result.retry() else {
                    tasks.transition(id, UploadStatus.UPLOADING, UploadStatus.FAILED, message)
                    Result.failure(workDataOf(KEY_ERROR to message))
                }
            }
        }
    }

    private suspend fun transfer(task: UploadTask) {
        val version = task.credentialVersion ?: throw ReviewRequiredException("旧任务缺少连接版本，请重新选择文件")
        val a = remote.access(task.userId, task.remoteFilePath, version)
        val downloading = task.transferDirection == "DOWNLOAD"
        val destination = if (downloading) local.open(task.localTreeUri, requireWrite = true) else a.store
        val targetPath = if (downloading) task.fileName else a.path
        val bound = if (downloading) a.store.identity + "|" + destination.identity else a.store.identity
        if (task.endpointIdentity != bound) throw ReviewRequiredException("共享或目标目录已变化，请重新选择")
        if (task.commitIntent && task.sourceSha256 != null && destination.committed(targetPath, task.taskId, task.sourceSha256)) {
            tasks.finishVerified(task.taskId)
            inputs.release(task)
            return
        }
        if (destination.stat(targetPath) != null && !(task.commitIntent && task.sourceSha256 != null &&
            destination.canResumeNew(targetPath, task.taskId, task.sourceSha256))) {
            throw ReviewRequiredException("目标已存在，请选择新名称后重新加入队列")
        }

        val openSource: suspend () -> InputStream = if (downloading) {
            { a.store.read(a.path) }
        } else {
            { inputs.owned(task).inputStream() }
        }
        suspend fun verifiedHash(): String = openSource().use { copyChecked(it, null, task.fileSize, task.fileSize).sha256 }
        suspend fun checkVersion() {
            if (downloading && a.store.stat(a.path)?.queueVersion() != task.sourceVersion)
                throw ReviewRequiredException("远端源已变化，请重新选择")
        }
        checkVersion()
        val hash = verifiedHash()
        if (task.sourceSha256 != null && task.sourceSha256 != hash) throw ReviewRequiredException("源文件已变化，请重新选择")
        val gate = ProgressGate()
        var submitted = false
        try {
            destination.put(targetPath, null, null, hash, task.fileSize, task.taskId, openSource,
                checkSource = {
                    checkVersion()
                    if (verifiedHash() != hash) throw ReviewRequiredException("传输期间源文件已变化")
                },
                onProgress = { bytes ->
                    if (gate.due(SystemClock.elapsedRealtime())) {
                        tasks.updateTaskProgress(task.taskId, bytes)
                        val percent = if (task.fileSize == 0L) 0 else (bytes.toDouble() / task.fileSize * 100).toInt().coerceIn(0, 99)
                        setProgress(workDataOf(KEY_PROGRESS to percent))
                        setForeground(foreground(task, percent))
                    }
                },
                commitGuard = { submit ->
                    suspend fun publish() {
                        fence.action(task.taskId) {
                            if (!tasks.submitIntent(task.taskId, hash)) throw CancellationException("任务已取消或暂停")
                            submit()
                            submitted = true
                        }
                    }
                    if (downloading) a.store.authorizeCommit { publish() } else publish()
                })
            withContext(NonCancellable) {
                check(tasks.finishVerified(task.taskId)) { "无法保存提交记录" }
                inputs.release(task)
            }
        } catch (cancelled: CancellationException) {
            if (submitted) withContext(NonCancellable) {
                try {
                    if (destination.committed(targetPath, task.taskId, hash)) {
                        tasks.finishVerified(task.taskId)
                        inputs.release(task)
                    }
                } catch (_: Exception) { /* Durable intent can be checked after the account or network returns. */ }
            }
            throw cancelled
        }
    }

    private fun notificationId(task: UploadTask) = (task.taskId.hashCode() and 0x3fffffff) + 2001

    private fun notification(task: UploadTask, percent: Int?): Notification {
        val verb = if (task.transferDirection == "DOWNLOAD") "下载" else "上传"
        val intent = Intent(applicationContext, MainActivity::class.java).apply {
            data = Uri.Builder().scheme("sambasync").authority("transfer").appendPath(task.taskId).build()
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra("open_transfer_queue", true)
        }
        val open = PendingIntent.getActivity(applicationContext, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return NotificationCompat.Builder(applicationContext, NotificationHelper.CHANNEL_ID_UPLOAD)
            .setSmallIcon(R.drawable.ic_tasks).setContentTitle(if (percent == null) "${verb}完成" else "正在$verb")
            .setContentText(task.fileName).setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(open).setOnlyAlertOnce(true).setOngoing(percent != null).setAutoCancel(percent == null)
            .apply { if (percent != null) setProgress(100, percent, false) }.build()
    }

    private fun foreground(task: UploadTask, percent: Int): ForegroundInfo =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ForegroundInfo(notificationId(task), notification(task, percent),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else ForegroundInfo(notificationId(task), notification(task, percent))
}
