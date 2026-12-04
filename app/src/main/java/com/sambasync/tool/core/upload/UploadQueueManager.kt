package com.sambasync.tool.core.upload

import android.net.Uri
import androidx.work.*
import com.sambasync.tool.core.samba.SmbEndpoint
import com.sambasync.tool.core.samba.SyncRemoteStore
import com.sambasync.tool.core.storage.LocalSyncStore
import com.sambasync.tool.core.storage.ReviewRequiredException
import com.sambasync.tool.data.model.UploadStatus
import com.sambasync.tool.data.model.UploadTask
import com.sambasync.tool.data.repository.UploadTaskRepository
import com.sambasync.tool.worker.UploadWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/** Serialize cancellation against actual publication. A second Worker cannot resume beside the first. */
@Singleton
class QueueFence @Inject constructor() {
    private val writers = Array(64) { Mutex() }
    private val actions = Array(64) { Mutex() }
    private fun key(id: String) = (id.hashCode() and Int.MAX_VALUE) % writers.size
    suspend fun <T> run(id: String, block: suspend () -> T) = writers[key(id)].withLock { block() }
    suspend fun <T> action(id: String, block: suspend () -> T) = actions[key(id)].withLock { block() }
}

@Singleton
class UploadQueueManager @Inject constructor(
    private val workManager: WorkManager, private val tasks: UploadTaskRepository,
    private val inputs: QueueInputStore, private val remote: SyncRemoteStore,
    private val local: LocalSyncStore, private val fence: QueueFence
) {
    suspend fun addToQueue(localFilePath: String, remoteFilePath: String, userId: String): String = withContext(Dispatchers.IO) {
        val file = inputs.selectedFile(localFilePath)
        upload(remoteFilePath, file.name, userId, file.length()) { inputs.selectedFile(localFilePath).inputStream() }
    }

    suspend fun addUriToQueue(uri: Uri, displayName: String, remoteFilePath: String, userId: String): String =
        withContext(Dispatchers.IO) {
            require(uri.scheme == "content") { "请选择系统文档" }
            upload(remoteFilePath, displayName, userId, inputs.uriSize(uri)) { inputs.openUri(uri) }
        }

    private suspend fun upload(path: String, displayName: String, userId: String, size: Long?, open: () -> InputStream): String {
        SmbEndpoint.validateName(displayName)
        val a = remote.access(userId, path)
        if (a.path.isEmpty() || a.store.stat(a.path) != null) throw ReviewRequiredException("目标已存在，请修改名称后另存")
        val id = UUID.randomUUID().toString()
        val (file, proof) = inputs.stage(id, size, open)
        val task = UploadTask(taskId = id, localFilePath = file.absolutePath, remoteFilePath = a.session.endpoint.resolve(path),
            fileName = displayName, fileSize = proof.bytes, userId = userId, credentialVersion = a.session.user.credentialVersion,
            sourceSha256 = proof.sha256, endpointIdentity = a.store.identity)
        // A cancellation during the Room insert can be ambiguous. Startup collects unreferenced owned files.
        tasks.insertTask(task)
        schedule(id)
        return id
    }

    suspend fun addDownloadToQueue(remoteFilePath: String, displayName: String, treeUri: Uri, userId: String): String =
        withContext(Dispatchers.IO) {
            val a = remote.access(userId, remoteFilePath)
            val entry = a.store.stat(a.path) ?: throw ReviewRequiredException("远端文件已移除")
            if (entry.isDirectory || entry.identity == null || entry.size < 0) throw ReviewRequiredException("无法确认下载源")
            val tree = local.open(treeUri.toString(), requireWrite = true)
            val name = SmbEndpoint.validateName(displayName)
            if (tree.stat(name) != null) throw ReviewRequiredException("下载目录中有同名文件，请修改名称后另存")
            val task = UploadTask(userId = userId, localFilePath = "", remoteFilePath = a.session.endpoint.resolve(remoteFilePath),
                fileName = name, fileSize = entry.size, credentialVersion = a.session.user.credentialVersion,
                transferDirection = "DOWNLOAD", localTreeUri = treeUri.toString(), sourceVersion = entry.queueVersion(),
                endpointIdentity = a.store.identity + "|" + tree.identity)
            tasks.insertTask(task)
            schedule(task.taskId)
            task.taskId
        }

    suspend fun addMultipleToQueue(filePaths: List<Pair<String, String>>, userId: String): List<String> =
        filePaths.map { (localPath, remotePath) -> addToQueue(localPath, remotePath, userId) }

    private suspend fun schedule(id: String) {
        // Local-only Wi-Fi and adb loopback can reach SMB without Android's validated-Internet capability.
        val request = OneTimeWorkRequestBuilder<UploadWorker>().setInputData(workDataOf(UploadWorker.KEY_TASK_ID to id))
            .addTag("upload_task").build()
        workManager.enqueueUniqueWork(UploadWorker.WORK_NAME_PREFIX + id, ExistingWorkPolicy.KEEP, request).await()
    }

    suspend fun recover() = withContext(Dispatchers.IO) {
        val rows = tasks.getAllTasks().first()
        inputs.recover(rows.filter { it.status !in terminal }.mapTo(mutableSetOf()) { it.taskId })
        rows.filter { it.status in terminal }.forEach(inputs::release)
        for (task in tasks.unfinished()) {
            if (task.credentialVersion == null || task.endpointIdentity == null) {
                tasks.transition(task.taskId, task.status, UploadStatus.FAILED, "旧任务缺少来源凭据，请重新选择文件")
            } else schedule(task.taskId)
        }
        // Cancellation can arrive after the server acknowledged the submit but before Room recorded it.
        // Check receipts only. A stopped job must never publish a fresh file during reconciliation.
        for (task in rows.filter { it.commitIntent && it.status in setOf(UploadStatus.PAUSED, UploadStatus.CANCELLED) }) {
            val hash = task.sourceSha256 ?: continue
            val version = task.credentialVersion ?: continue
            try {
                val a = remote.access(task.userId, task.remoteFilePath, version)
                val download = task.transferDirection == "DOWNLOAD"
                val dest = if (download) local.open(task.localTreeUri, requireWrite = false) else a.store
                val identity = if (download) a.store.identity + "|" + dest.identity else dest.identity
                if (identity == task.endpointIdentity && dest.committed(if (download) task.fileName else a.path, task.taskId, hash))
                    tasks.finishVerified(task.taskId)
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { /* Keep the durable intent for a later network/permission recovery. */ }
        }
    }

    private suspend fun stop(id: String, status: UploadStatus) = fence.action(id) {
        val task = tasks.getTaskById(id) ?: return@action
        if (task.status in terminal || !tasks.transition(id, task.status, status)) return@action
        workManager.cancelUniqueWork(UploadWorker.WORK_NAME_PREFIX + id).await()
        if (status == UploadStatus.CANCELLED && !task.commitIntent) inputs.release(task)
    }

    suspend fun pauseUpload(taskId: String) = stop(taskId, UploadStatus.PAUSED)
    suspend fun cancelUpload(taskId: String) = stop(taskId, UploadStatus.CANCELLED)

    suspend fun resumeUpload(taskId: String) = fence.action(taskId) {
        val task = tasks.getTaskById(taskId) ?: return@action
        if (task.status !in setOf(UploadStatus.PAUSED, UploadStatus.FAILED)) return@action
        if (tasks.transition(taskId, task.status, UploadStatus.PENDING)) schedule(taskId)
    }
    suspend fun retryUpload(taskId: String) = resumeUpload(taskId)

    suspend fun deleteUploadTask(taskId: String) {
        cancelUpload(taskId)
        fence.run(taskId) {
            val task = tasks.getTaskById(taskId) ?: return@run
            inputs.release(task)
            tasks.deleteTask(task)
        }
    }

    suspend fun clearCompletedTasks() {
        for (task in tasks.getAllTasks().first().filter { it.status in terminal }) deleteUploadTask(task.taskId)
    }
    fun getAllUploadTasks() = tasks.getAllTasks()
    fun getUploadTasksByStatus(status: UploadStatus) = tasks.getTasksByStatus(status)
    fun getUploadTasksByUser(userId: String) = tasks.getTasksByUserId(userId)
    suspend fun getUploadTask(taskId: String) = tasks.getTaskById(taskId)
    fun getTaskStatistics() = tasks.getTaskStatistics()

    private val terminal = setOf(UploadStatus.SUCCESS, UploadStatus.CANCELLED)
}
