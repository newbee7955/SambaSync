package com.sambasync.tool.core.samba

import android.content.Context
import android.webkit.MimeTypeMap
import android.os.SystemClock
import com.sambasync.tool.core.storage.ReviewRequiredException
import com.sambasync.tool.data.model.SmbFileInfo
import dagger.hilt.android.qualifiers.ApplicationContext
import jcifs.smb.GuardedSmbHandle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.util.Locale
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class FileTransferService @Inject constructor(
    private val remote: SyncRemoteStore, private val pool: SambaConnectionPool,
    @ApplicationContext context: Context
) {
    private val privateRoots = listOf(context.cacheDir, context.filesDir, context.noBackupFilesDir)
    fun pages(userId: String, remotePath: String, pageSize: Int, credentialVersion: Long? = null): Flow<List<SmbFileInfo>> = flow {
        require(pageSize in 1..500)
        val (session, store, path) = remote.access(userId, remotePath, credentialVersion)
        val parent = session.endpoint.resolve(remotePath, directory = true)
        val page = ArrayList<SmbFileInfo>(pageSize)
        store.forEachChild(path) { child ->
            val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(
                child.name.substringAfterLast('.', "").lowercase(Locale.ROOT)) ?: "application/octet-stream"
            page += SmbFileInfo(child.name, SmbEndpoint.child(parent, child.name, child.isDirectory),
                child.size, child.modifiedAt, child.isDirectory, mimeType = mime,
                remoteIdentity = child.identity?.let { store.identity + "|" + it })
            if (page.size == pageSize) { emit(page.toList()); page.clear() }
        }
        if (page.isNotEmpty()) emit(page.toList())
    }.flowOn(Dispatchers.IO).buffer(0)

    fun uploadFile(userId: String, localFile: File, remotePath: String): Flow<Long> = flow {
        fun source() = requirePrivateSource(localFile, privateRoots)
        val selected = source()
        val access = remote.access(userId, remotePath)
        val size = selected.length()
        val hash = source().inputStream().use { copyChecked(it, null, size, size).sha256 }
        val ui = ProgressGate(250)
        access.store.put(access.path, null, null, hash, size, UUID.randomUUID().toString(),
            openSource = { source().inputStream() },
            checkSource = {
                if (source().inputStream().use { copyChecked(it, null, size, size).sha256 } != hash)
                    throw ReviewRequiredException("本地源已变化")
            }, onProgress = { if (ui.due(SystemClock.elapsedRealtime())) emit(it) })
        emit(size)
    }.flowOn(Dispatchers.IO)

    /** Compatibility for app-private/local destinations. A hard link atomically publishes without replacing. */
    fun downloadFile(userId: String, remotePath: String, localFile: File): Flow<Long> = flow {
        requirePrivateTarget(localFile, privateRoots)
        val parent = localFile.parentFile ?: throw SecurityException("请选择下载位置")
        if (!parent.isDirectory || localFile.exists()) throw ReviewRequiredException("目标已存在或目录不可用，请另存")
        val a = remote.access(userId, remotePath)
        val source = a.store.stat(a.path) ?: throw ReviewRequiredException("远端源已移除")
        if (source.isDirectory) throw ReviewRequiredException("请选择文件")
        if (parent.usableSpace in 1 until source.size) throw ReviewRequiredException("本地空间不足")
        val stage = Files.createTempFile(parent.toPath(), ".sambasync-", ".part").toFile()
        val ui = ProgressGate(250)
        try {
            val proof = FileOutputStream(stage).use { out ->
                a.store.read(a.path).use { input ->
                    copyChecked(input, out, source.size, source.size,
                        progress = { if (ui.due(SystemClock.elapsedRealtime())) emit(it) })
                }.also { out.fd.sync() }
            }
            if (stage.inputStream().use { copyChecked(it, null, source.size, source.size) } != proof ||
                a.store.stat(a.path) != source ||
                a.store.read(a.path).use { copyChecked(it, null, source.size, source.size) } != proof)
                throw ReviewRequiredException("传输期间文件已变化")
            a.store.authorizeCommit {
                requirePrivateTarget(localFile, privateRoots)
                requirePrivateTarget(stage, privateRoots)
                try { Files.createLink(localFile.toPath(), stage.toPath()) } catch (e: java.io.IOException) {
                    throw ReviewRequiredException("无法安全提交到此位置，请用系统目录选择器另存")
                }
            }
            emit(source.size)
        } finally { stage.delete() }
    }.flowOn(Dispatchers.IO)

    suspend fun createFolder(userId: String, remotePath: String) {
        val session = pool.open(userId)
        require(session.endpoint.belowRoot(remotePath)) { "请选择共享内的位置" }
        pool.submit(session) { session.file(remotePath).use { it.mkdir() } }
    }

    suspend fun editEntry(userId: String, path: String, expected: SmbFileInfo?, newPath: String?) {
        val a = remote.access(userId, path)
        if (a.path.isEmpty() || expected?.remoteIdentity == null ||
            a.session.endpoint.resolve(path).trimEnd('/') != a.session.endpoint.resolve(expected.filePath).trimEnd('/'))
            throw ReviewRequiredException("请刷新目录并重新选择文件")
        val target = newPath?.let { a.session.endpoint.resolve(it) }
        if (target != null && target.trimEnd('/').substringBeforeLast('/') !=
            a.session.endpoint.resolve(path).trimEnd('/').substringBeforeLast('/'))
            throw ReviewRequiredException("请选择同一目录中的新名称")
        a.session.file(path).use { source ->
            GuardedSmbHandle.existing(source, true, expected.isDirectory).use { handle ->
                if (a.store.identity + "|" + handle.index() != expected.remoteIdentity ||
                    (!expected.isDirectory && handle.initialSize() != expected.fileSize) ||
                    handle.modifiedAt() != expected.lastModified)
                    throw ReviewRequiredException("所选对象已变化，请刷新后重新核对")
                a.store.authorizeCommit {
                    if (target != null) {
                        a.session.file(target).use { handle.renameNew(it) }
                    } else {
                        // SMB refuses disposition for a non-empty directory. No recursive path-based delete.
                        handle.discardOnClose(true)
                        handle.close()
                    }
                }
            }
        }
    }
}
