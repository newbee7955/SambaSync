package com.sambasync.tool.core.samba

import android.content.Context
import androidx.core.content.FileProvider
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.gson.Gson
import com.sambasync.tool.core.storage.sha256
import com.sambasync.tool.core.upload.QueueInputStore
import com.sambasync.tool.data.local.AppDatabase
import com.sambasync.tool.data.model.*
import com.sambasync.tool.data.repository.UploadTaskRepository
import com.sambasync.tool.qa.QaAccess
import com.sambasync.tool.qa.QaTransferServices
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class QueueRecoveryTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test fun reopenedQueueReadsItsOwnInputAndDiscardsUnverifiedByteProgress() = runBlocking(Dispatchers.IO) {
        val source = File.createTempFile("qa-picked-", ".txt", context.cacheDir)
        val dbName = "qa-queue-" + UUID.randomUUID()
        fun db() = Room.databaseBuilder(context, AppDatabase::class.java, dbName).build()
        suspend fun inDatabase(block: suspend (AppDatabase) -> Unit) {
            val opened = db()
            try { block(opened) } finally { opened.close() }
        }
        val id = UUID.randomUUID().toString()
        val inputs = QueueInputStore(context)
        source.writeText("first captured bytes")
        val (file, version) = inputs.stage(id, source.length(), source::inputStream)
        val task = UploadTask(taskId = id, userId = "qa", localFilePath = file.absolutePath, fileName = "same.txt",
            fileSize = version.bytes, sourceSha256 = version.sha256, remoteFilePath = "/qa/same.txt", credentialVersion = 1)
        try {
            inDatabase { opened ->
                val rows = UploadTaskRepository(opened.uploadTaskDao())
                rows.insertTask(task)
                assertTrue(rows.claim(id))
                rows.updateTaskProgress(id, 7)
                assertTrue(rows.transition(id, UploadStatus.UPLOADING, UploadStatus.PAUSED))
                assertFalse(rows.submitIntent(id, version.sha256))
            }
            source.writeText("different bytes")
            assertTrue(source.delete())
            inDatabase { reopened ->
                val rows = UploadTaskRepository(reopened.uploadTaskDao())
                val recovered = requireNotNull(rows.getTaskById(id))
                assertEquals(7L, recovered.transferredBytes)
                assertFalse(rows.claim(id))
                val staged = QueueInputStore(context).owned(recovered)
                assertEquals(version.sha256, staged.inputStream().use { sha256(it) })
                val alias = File(context.noBackupFilesDir, "transfer-inputs")
                assertEquals(alias.canonicalFile, staged.parentFile)
                assertEquals(staged, inputs.owned(recovered.copy(localFilePath = File(alias, "$id.bin").absolutePath)))
                assertTrue(rows.transition(id, UploadStatus.PAUSED, UploadStatus.PENDING))
                assertTrue(rows.claim(id))
                assertEquals(0L, rows.getTaskById(id)?.transferredBytes)
                assertTrue(rows.requeue(id, "网络中断"))
                assertEquals(1, rows.getTaskById(id)?.retryCount)
                assertTrue(rows.claim(id))
                assertTrue(rows.transition(id, UploadStatus.UPLOADING, UploadStatus.CANCELLED))
                assertFalse(rows.claim(id))
                assertFalse(rows.submitIntent(id, version.sha256))
            }
            assertTrue(runCatching { inputs.owned(task.copy(localFilePath = source.absolutePath)) }.isFailure)
        } finally {
            inputs.release(task)
            source.delete()
            context.deleteDatabase(dbName)
        }
    }

    private data class Endpoint(val host: String, val port: Int, val share: String, val user: String, val password: String)

    @Test fun signedQueueHonorsPauseCancelRetryAndPersistedContentUriHandoff() = runBlocking(Dispatchers.IO) {
        val config = File(context.filesDir, "qa-local-share.json")
        assumeTrue("Enable with the private local Samba fixture", config.isFile)
        val cfg = Gson().fromJson(config.readText(), Endpoint::class.java)
        require(cfg.host in setOf("10.0.2.2", "localhost", "127.0.0.1") && cfg.share == "qa")
        val app = EntryPointAccessors.fromApplication(context, QaAccess::class.java)
        val transfers = EntryPointAccessors.fromApplication(context, QaTransferServices::class.java)
        val account = SambaUser(userAlias = "队列 QA", serverAddress = cfg.host, serverPort = cfg.port,
            defaultSharePath = cfg.share, loginAccount = cfg.user)
        val jobs = mutableListOf<UploadTask>()
        app.accounts().addUser(account, cfg.password).getOrThrow()
        val bytes = ("immutable SMB queue " + UUID.randomUUID()).encodeToByteArray()
        val digest = sha256(bytes.inputStream())
        val base = SmbEndpoint.from(account).rootUrl
        val dao = app.database().uploadTaskDao()
        val queue = transfers.queue()
        try {
            val saved = requireNotNull(app.accounts().getUserById(account.userId))
            val target = app.remote().open(account.userId, base)
            assertTrue(app.accounts().testWriteAccess(saved) is ConnectionTestResult.Success)
            val deniedDirectory = "qa-declined-" + UUID.randomUUID()
            val declined = runCatching {
                target.put("$deniedDirectory/nested.bin", null, null, digest, bytes.size.toLong(), UUID.randomUUID().toString(),
                    { bytes.inputStream() }, {}, {}, { throw SecurityException("任务已撤销") })
            }
            assertTrue(declined.exceptionOrNull() is SecurityException)
            assertNull("已撤销的任务不能创建目录", target.stat(deniedDirectory))
            suspend fun seed(status: UploadStatus): UploadTask {
                val id = UUID.randomUUID().toString()
                val (source, proof) = transfers.inputs().stage(id, bytes.size.toLong()) { bytes.inputStream() }
                return UploadTask(taskId = id, userId = account.userId, localFilePath = source.absolutePath,
                    remoteFilePath = base + "$id.bin", fileName = "$id.bin", fileSize = proof.bytes,
                    sourceSha256 = proof.sha256, credentialVersion = saved.credentialVersion, endpointIdentity = target.identity,
                    status = status).also { dao.insert(it); jobs.add(it) }
            }
            val cancelled = seed(UploadStatus.PAUSED)
            // Hold the real Worker execution gate to reproduce a pending handoff without timing races.
            transfers.fence().run(cancelled.taskId) {
                queue.resumeUpload(cancelled.taskId)
                queue.pauseUpload(cancelled.taskId)
                assertEquals(UploadStatus.PAUSED, dao.getById(cancelled.taskId)?.status)
                queue.resumeUpload(cancelled.taskId)
                queue.cancelUpload(cancelled.taskId)
            }
            assertEquals(UploadStatus.CANCELLED, dao.getById(cancelled.taskId)?.status)
            assertNull(target.stat(cancelled.fileName))
            assertFalse(File(cancelled.localFilePath).exists())
            val retry = seed(UploadStatus.FAILED)
            queue.retryUpload(retry.taskId)

            val previewRoot = File(context.cacheDir, "smb-previews").apply { mkdirs() }
            val selected = File.createTempFile("qa-picked-", ".view", previewRoot)
            try {
                selected.writeBytes(bytes)
                val uri = FileProvider.getUriForFile(context, context.packageName + ".preview", selected)
                val remoteName = "queue-" + UUID.randomUUID() + ".bin"
                val taskId = queue.addUriToQueue(uri, "用户选择.bin", base + remoteName, account.userId)
                val normal = requireNotNull(dao.getById(taskId))
                jobs.add(normal)
                assertTrue(selected.delete())
                for (job in listOf(retry, normal)) {
                    val finished = withTimeout(120_000) { dao.getByIdFlow(job.taskId).filterNotNull().first {
                        it.status in setOf(UploadStatus.SUCCESS, UploadStatus.FAILED, UploadStatus.CANCELLED)
                    } }
                    assertEquals(finished.errorMessage, UploadStatus.SUCCESS, finished.status)
                    val path = job.remoteFilePath.substringAfterLast('/')
                    assertTrue(target.committed(path, job.taskId, digest))
                    assertArrayEquals(bytes, target.read(path).use { it.readBytes() })
                    assertFalse(File(job.localFilePath).exists())
                }
                dao.updateStatus(normal.taskId, UploadStatus.CANCELLED, "重启前已发送提交")
                queue.recover()
                assertEquals(UploadStatus.SUCCESS, dao.getById(normal.taskId)?.status)
            } finally { selected.delete() }
        } finally {
            try {
                val target = app.remote().open(account.userId, base)
                for (job in jobs) {
                    queue.deleteUploadTask(job.taskId)
                    val path = job.remoteFilePath.substringAfterLast('/')
                    if (target.committed(path, job.taskId, digest))
                        target.remove(path, requireNotNull(target.stat(path)), digest, {}, UUID.randomUUID().toString())
                }
            } finally { app.accounts().deleteUser(account).getOrThrow() }
        }
    }
}
