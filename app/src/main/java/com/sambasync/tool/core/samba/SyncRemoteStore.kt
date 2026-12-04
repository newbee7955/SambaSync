package com.sambasync.tool.core.samba

import android.content.Context
import com.sambasync.tool.core.storage.CopyProgress
import com.sambasync.tool.core.storage.ReviewRequiredException
import com.sambasync.tool.core.storage.StoreEntry
import com.sambasync.tool.core.storage.SyncStore
import dagger.hilt.android.qualifiers.ApplicationContext
import jcifs.smb.GuardedSmbHandle
import jcifs.smb.NtStatus
import jcifs.smb.SmbFile
import jcifs.smb.SmbException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SyncRemoteStore @Inject constructor(
    private val pool: SambaConnectionPool, @ApplicationContext context: Context
) {
    private val receipts = context.getSharedPreferences("smb_operation_receipts", Context.MODE_PRIVATE)
    private val activeStages = ConcurrentHashMap.newKeySet<String>()

    internal data class Access(val session: BoundSmbSession, val store: SyncStore, val path: String)

    internal suspend fun access(userId: String, url: String, version: Long? = null): Access {
        val session = pool.open(userId, version)
        val relative = relative(session, url)
        return Access(session, open(session, session.endpoint.rootUrl), relative)
    }

    suspend fun open(userId: String, remoteRoot: String, credentialVersion: Long? = null): SyncStore {
        val session = pool.open(userId, credentialVersion)
        return open(session, remoteRoot)
    }

    private fun open(session: BoundSmbSession, remoteRoot: String): SyncStore {
        val root = session.endpoint.resolve(remoteRoot.ifBlank { session.endpoint.rootUrl }, directory = true)
        val identity = rootIdentity(session, root)
        return Remote(session, root, identity)
    }

    internal fun relative(session: BoundSmbSession, url: String): String = session.endpoint.resolve(url)
        .removeSuffix("/").removePrefix(session.endpoint.rootUrl.removeSuffix("/")).removePrefix("/")

    private fun rootIdentity(session: BoundSmbSession, root: String): String = session.file(root).use { file ->
        val server = GuardedSmbHandle.signedServerId(file)
        if (server == null || server.all { it.toInt() == 0 }) throw SecurityException("无法确认共享服务器身份")
        // Opening with FILE_DIRECTORY_FILE and reading the index proves this directory exists and
        // its attributes are readable. In this jcifs version canRead() repeats exists() by path.
        val index = GuardedSmbHandle.existing(file, false, true).use { it.index() }
        if (index == 0L) throw SecurityException("无法确认共享根的文件标识")
        fingerprint(listOf(session.user.userId, session.user.credentialVersion, root,
            server.joinToString("") { "%02x".format(it) }, index).joinToString("\u0000"))
    }

    private inner class Remote(
        val session: BoundSmbSession, val root: String, override val identity: String
    ) : SyncStore {
        override val canDelete = true

        private fun url(relative: String, directory: Boolean = false): String {
            if (relative.isEmpty()) return root
            val segments = relative.split('/').map(SmbEndpoint::validateName)
            return root + segments.joinToString("/") + if (directory) "/" else ""
        }

        private fun checkRoot() {
            if (identity != rootIdentity(session, root)) throw ReviewRequiredException("共享根已变化，请重新预览")
        }

        override suspend fun <T> authorizeCommit(action: suspend () -> T): T = pool.submit(session) {
            checkRoot()
            action()
        }

        override suspend fun children(parent: String): List<StoreEntry> = buildList {
            forEachChild(parent) { add(it) }
        }

        override suspend fun forEachChild(parent: String, visit: suspend (StoreEntry) -> Unit) {
            val job = currentCoroutineContext()
            val parentUrl = url(parent, true)
            session.file(parentUrl).use { dir ->
                GuardedSmbHandle.directory(dir).use { cursor ->
                    while (true) {
                        job.ensureActive()
                        session.check()
                        val batch = cursor.nextDirectoryBatch()
                        if (batch.isEmpty()) break
                        for (row in batch) {
                            job.ensureActive()
                            session.check()
                            if (row.name == "." || row.name == "..") continue
                            val name = SmbEndpoint.validateName(row.name)
                            if (SmbEndpoint.child(parentUrl, name) in activeStages) continue
                            if (row.isReparsePoint) throw ReviewRequiredException("共享中存在需要单独授权的链接")
                            val entry = if (row.fileId != 0L) {
                                StoreEntry(name, row.isDirectory, if (row.isDirectory) 0 else row.size,
                                    row.modifiedAt, row.fileId.toString())
                            } else {
                                // An older server can reject FileIdFull or return a zero ID. Take all
                                // metadata from one read-attributes handle so it describes the same object.
                                SmbFile(dir, name + if (row.isDirectory) "/" else "").use { child ->
                                    GuardedSmbHandle.metadata(child, row.isDirectory).use { handle ->
                                        StoreEntry(name, row.isDirectory, if (row.isDirectory) 0 else handle.initialSize(),
                                            handle.modifiedAt(), handle.index().takeIf { it != 0L }?.toString())
                                    }
                                }
                            }
                            val relative = if (parent.isEmpty()) name else "$parent/$name"
                            if (!ownsTemporary(relative, entry)) visit(entry)
                        }
                    }
                }
            }
        }

        override suspend fun stat(path: String): StoreEntry? {
            if (path.isEmpty()) return StoreEntry("", true, 0L, 0L, identity)
            session.check()
            val address = url(path)
            return try {
                session.file(address).use { file ->
                    if (!file.exists()) return null
                    if (GuardedSmbHandle.isLink(file)) throw ReviewRequiredException("共享中的链接需要单独授权")
                    val directory = file.isDirectory
                    StoreEntry(path.substringAfterLast('/'), directory, if (directory) 0L else file.length(),
                        file.lastModified(), file.fileIndex().takeIf { it != 0L }?.toString())
                }
            } catch (e: SmbException) {
                if (e.ntStatus == NtStatus.NT_STATUS_OBJECT_NAME_NOT_FOUND ||
                    e.ntStatus == NtStatus.NT_STATUS_OBJECT_PATH_NOT_FOUND) null else throw e
            }
        }

        override suspend fun read(path: String): InputStream {
            val resource = session.file(url(path))
            val handle = try { GuardedSmbHandle.existing(resource, false, false) }
                catch (e: Throwable) { resource.close(); throw e }
            val job = currentCoroutineContext()
            return object : FilterInputStream(handle.input()) {
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    job.ensureActive()
                    session.check()
                    return super.read(b, off, len)
                }
                override fun read(): Int {
                    job.ensureActive()
                    session.check()
                    return super.read()
                }
                override fun close() { try { handle.close() } finally { resource.close() } }
            }
        }

        private suspend fun ensureParents(path: String, commitGuard: suspend (suspend () -> Unit) -> Unit) {
            var parent = ""
            for (segment in path.split('/').dropLast(1)) {
                parent = if (parent.isEmpty()) segment else "$parent/$segment"
                val existing = stat(parent)
                if (existing == null) authorizeCommit {
                    commitGuard {
                        session.file(url(parent, true)).use { dir ->
                            try { dir.mkdir() } catch (e: SmbException) {
                                if (e.ntStatus != NtStatus.NT_STATUS_OBJECT_NAME_COLLISION) throw e
                            }
                            GuardedSmbHandle.existing(dir, false, true).close()
                        }
                    }
                } else if (!existing.isDirectory) throw ReviewRequiredException("父级已变为文件，请重新预览")
            }
        }

        private fun receipt(path: String, index: String, hash: String?) =
            "$identity|${fingerprint(path)}|$index|${hash ?: "deleted"}"

        override suspend fun committed(path: String, operationId: String, hash: String?): Boolean {
            val stored = receipts.getString(operationId, null) ?: return false
            checkRoot()
            val entry = stat(path)
            if (hash == null) return entry == null && stored.startsWith("$identity|${fingerprint(path)}|") &&
                stored.endsWith("|deleted")
            val index = entry?.identity ?: return false
            if (stored != receipt(path, index, hash)) return false
            return read(path).use { copyChecked(it, null, entry.size, entry.size).sha256 == hash }
        }

        override suspend fun put(
            path: String, expected: StoreEntry?, expectedHash: String?, sourceHash: String, size: Long,
            operationId: String, openSource: suspend () -> InputStream, checkSource: suspend () -> Unit,
            onProgress: CopyProgress, commitGuard: suspend (suspend () -> Unit) -> Unit
        ) {
            if (path.isEmpty()) throw SecurityException("不能写入共享根")
            if (expected != null || stat(path) != null) throw ReviewRequiredException("目标已存在，请选择另存名称")
            ensureParents(path, commitGuard)
            val destination = url(path)
            val stageName = ".sambasync-${UUID.nameUUIDFromBytes(operationId.toByteArray())}.part"
            val parent = path.substringBeforeLast('/', "")
            val stagePath = if (parent.isEmpty()) stageName else "$parent/$stageName"
            val stageUrl = url(stagePath)
            val key = stageKey(stagePath)
            val existing = stat(stagePath)
            if (existing != null && receipts.getString(key, null) != stageReceipt(existing.identity, size, sourceHash, operationId))
                throw ReviewRequiredException("暂存名称已被其他对象使用，请重新预览")

            session.file(destination).use { target ->
                session.file(stageUrl).use { stage ->
                    activeStages.add(stageUrl)
                    try {
                        val handle = pool.submit(session) {
                            if (existing == null) GuardedSmbHandle.stage(stage) else GuardedSmbHandle.existing(stage, true, false)
                        }
                        handle.use {
                            val index = handle.index().takeIf { it != 0L }?.toString()
                                ?: throw ReviewRequiredException("共享未返回可核验的文件标识")
                            if (existing == null) {
                                onProgress.startingAt(0)
                                val written = openSource().use { input ->
                                    copyChecked(input, handle.output(), size, size, session::check, onProgress::copied)
                                }
                                if (written.sha256 != sourceHash) throw ReviewRequiredException("源内容已改变")
                            } else if (index != existing.identity || existing.size != size) {
                                throw ReviewRequiredException("暂存文件身份或长度已变化")
                            }
                            onProgress.verifying()
                            if (copyChecked(handle.input(), null, size, size, session::check).sha256 != sourceHash)
                                throw ReviewRequiredException("暂存文件内容与源不符")
                            if (existing != null) onProgress.startingAt(size)
                            checkSource()
                            authorizeCommit {
                                commitGuard {
                                    // The server deletes interrupted stages on close. This journal also covers
                                    // the narrow crash window between clearing that flag and sending the rename.
                                    if (!receipts.edit().putString(operationId, receipt(path, index, sourceHash))
                                            .putString(key, stageReceipt(index, size, sourceHash, operationId)).commit())
                                        throw IOException("无法保存提交凭据")
                                    handle.discardOnClose(false)
                                    try { handle.renameNew(target) } catch (e: SmbException) {
                                        if (e.ntStatus == NtStatus.NT_STATUS_OBJECT_NAME_COLLISION) {
                                            handle.discardOnClose(true)
                                            throw ReviewRequiredException("同名目标已出现，请选择另存名称")
                                        }
                                        // A lost acknowledgement is reconciled using the target or stage's actual ID and hash.
                                        throw e
                                    }
                                    receipts.edit().remove(key).apply()
                                }
                            }
                        }
                    } finally { activeStages.remove(stageUrl) }
                }
            }
        }

        private fun stageKey(path: String) = "stage:" + fingerprint(identity + "\u0000" + path)
        private fun stageReceipt(index: String?, size: Long, hash: String, operationId: String) =
            "$index|$size|$hash|${fingerprint(operationId)}"

        override suspend fun ownsTemporary(path: String, entry: StoreEntry): Boolean {
            if (!entry.name.startsWith(".sambasync-") || entry.isDirectory || entry.identity == null) return false
            val record = receipts.getString(stageKey(path), null)?.split('|') ?: return false
            if (record.size != 4 || record[0] != entry.identity || record[1] != entry.size.toString()) return false
            return read(path).use { copyChecked(it, null, entry.size, entry.size, session::check).sha256 == record[2] }
        }

        override suspend fun remove(
            path: String, expected: StoreEntry, expectedHash: String, alsoCheck: suspend () -> Unit,
            operationId: String, commitGuard: suspend (suspend () -> Unit) -> Unit
        ) {
            if (path.isBlank() || expected.isDirectory || expected.identity == null) throw ReviewRequiredException("无法确认删除对象")
            session.file(url(path)).use { resource ->
                GuardedSmbHandle.existing(resource, true, false).use { handle ->
                    val index = handle.index().toString()
                    if (index != expected.identity || handle.initialSize() != expected.size || handle.modifiedAt() != expected.modifiedAt ||
                        copyChecked(handle.input(), null, expected.size, expected.size, session::check).sha256 != expectedHash)
                        throw ReviewRequiredException("删除对象已变化，请重新核对")
                    alsoCheck()
                    authorizeCommit {
                        commitGuard {
                            if (!receipts.edit().putString(operationId, receipt(path, index, null)).commit())
                                throw IOException("无法保存删除意图")
                            handle.discardOnClose(true)
                            handle.close()
                        }
                    }
                }
            }
        }
    }

    private fun fingerprint(value: String): String = MessageDigest.getInstance("SHA-256").digest(value.toByteArray())
        .joinToString("") { "%02x".format(it) }
}
