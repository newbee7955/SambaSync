package com.sambasync.tool.core.storage

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.system.Os
import android.system.OsConstants
import android.webkit.MimeTypeMap
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import java.io.InputStream
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class LocalSyncStore @Inject constructor(@ApplicationContext private val context: Context) {
    private val resolver = context.contentResolver
    private val journal = context.getSharedPreferences("saf_operation_receipts", Context.MODE_PRIVATE)
    private val locks = Array(128) { Mutex() }

    /** Opens exclusively through the persisted grant, including after restart. Call on an IO dispatcher. */
    fun open(treeUri: String?, requireWrite: Boolean): SyncStore {
        if (treeUri.isNullOrBlank()) throw SecurityException("请重新选择原手机目录以授予访问权限")
        val tree = Uri.parse(treeUri)
        if (tree.scheme != ContentResolver.SCHEME_CONTENT || tree.authority.isNullOrBlank() ||
            !DocumentsContract.isTreeUri(tree)) throw SecurityException("需要系统目录选择器授予的目录")
        checkGrant(tree, requireWrite)
        return Tree(tree, requireWrite)
    }

    /** Older tasks can reuse an existing grant only when its provider, volume and exact directory agree. */
    fun openTask(treeUri: String?, legacyPath: String, requireWrite: Boolean): SyncStore {
        if (!treeUri.isNullOrBlank()) return open(treeUri, requireWrite)
        if (legacyPath.startsWith("content://")) return open(legacyPath, requireWrite)
        if (Build.VERSION.SDK_INT >= 30) {
            val legacy = File(legacyPath)
            if (legacy.isAbsolute && legacy.absoluteFile == legacy.canonicalFile) {
                val volumes = context.getSystemService(StorageManager::class.java).storageVolumes
                val matches = resolver.persistedUriPermissions.mapNotNull { grant ->
                    val uri = grant.uri
                    if (uri.authority != "com.android.externalstorage.documents" || !DocumentsContract.isTreeUri(uri) ||
                        !grant.isReadPermission || requireWrite && !grant.isWritePermission) return@mapNotNull null
                    val id = DocumentsContract.getTreeDocumentId(uri)
                    if (':' !in id) return@mapNotNull null
                    val volumeName = id.substringBefore(':')
                    val volume = volumes.singleOrNull {
                        if (volumeName == "primary") it.isPrimary else it.uuid.equals(volumeName, true)
                    }?.directory ?: return@mapNotNull null
                    val suffix = id.substringAfter(':')
                    if (suffix.isNotEmpty()) checkedPath(suffix)
                    val directory = if (suffix.isEmpty()) volume else File(volume, suffix)
                    uri.takeIf {
                        directory.absoluteFile == legacy && directory.canonicalFile == legacy &&
                            legacy.toPath().startsWith(volume.canonicalFile.toPath())
                    }
                }
                if (matches.size == 1) return open(matches.single().toString(), requireWrite)
            }
        }
        throw SecurityException("旧任务缺少可以确认的目录授权，请重新选择原目录")
    }

    private fun checkGrant(tree: Uri, write: Boolean) {
        if (resolver.persistedUriPermissions.none { it.uri == tree && it.isReadPermission &&
                (!write || it.isWritePermission) }) {
            throw SecurityException("手机目录授权已失效，请重新选择原目录")
        }
    }

    private data class Node(val id: String, val uri: Uri, val entry: StoreEntry, val flags: Int)

    private inner class Tree(val tree: Uri, val writable: Boolean) : SyncStore {
        private val rootId = DocumentsContract.getTreeDocumentId(tree)
        private val root = document(rootId) ?: throw IOException("原目录或存储卷暂不可用，请接回原卷")
        override val identity = key("tree", tree.toString(), root.id)
        private val hints = mutableMapOf("" to root.id)

        init {
            if (root.id != rootId || !root.entry.isDirectory) throw SecurityException("原目录身份不符，请重新选择")
        }

        private fun uri(id: String): Uri = DocumentsContract.buildDocumentUriUsingTree(tree, id)

        private fun node(cursor: Cursor): Node {
            val id = cursor.getString(0) ?: throw IOException("目录返回了缺少身份的条目")
            val name = cursor.getString(1) ?: throw IOException("目录返回了缺少名称的条目")
            val type = cursor.getString(2) ?: throw IOException("目录返回了缺少类型的条目")
            val directory = type == Document.MIME_TYPE_DIR
            val flags = cursor.getInt(5)
            if (flags and Document.FLAG_PARTIAL != 0) throw IOException("提供方尚未下载完整内容，请稍后重试")
            return Node(id, uri(id), StoreEntry(name, directory,
                if (directory) 0 else if (cursor.isNull(3)) -1 else cursor.getLong(3),
                if (cursor.isNull(4)) 0 else cursor.getLong(4), id), flags)
        }

        private fun query(uri: Uri): Cursor = resolver.query(uri, columns, null, null, null)
            ?: throw IOException("目录查询未返回结果，无法确认文件是否存在")

        private fun complete(cursor: Cursor) {
            val extras = cursor.extras
            if (extras.getBoolean(DocumentsContract.EXTRA_LOADING) ||
                extras.getString(DocumentsContract.EXTRA_ERROR) != null ||
                extras.getInt(ContentResolver.EXTRA_TOTAL_COUNT, -1) > cursor.count) {
                throw IOException("目录尚未完整列出，请稍后重试")
            }
        }

        private fun document(id: String): Node? = query(uri(id)).use { cursor ->
            complete(cursor)
            if (!cursor.moveToFirst()) return@use null
            val result = node(cursor)
            if (result.id != id || cursor.moveToNext()) throw ReviewRequiredException("目录对象身份不唯一")
            result
        }

        private suspend fun visit(parent: Node, block: suspend (Node) -> Unit) {
            if (!parent.entry.isDirectory) throw ReviewRequiredException("路径中的目录已成为文件")
            val childUri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parent.id)
            query(childUri).use { cursor ->
                complete(cursor)
                val job = currentCoroutineContext()
                while (cursor.moveToNext()) {
                    job.ensureActive()
                    val child = node(cursor)
                    checkedSegment(child.entry.name)
                    block(child)
                }
                complete(cursor)
            }
        }

        private suspend fun child(parent: Node, name: String): Node? {
            var match: Node? = null
            val folded = foldedPath(name)
            visit(parent) { entry ->
                if (foldedPath(entry.entry.name) == folded) {
                    if (entry.entry.name != name || match != null) throw ReviewRequiredException("目录中存在重名或大小写冲突")
                    match = entry
                }
            }
            return match
        }

        private suspend fun resolve(path: String, create: Boolean = false): Node? {
            if (path.isEmpty()) return document(rootId) ?: throw IOException("手机目录已离线")
            val names = checkedPath(path).split('/')
            var parent = root
            for (name in names) {
                val found = child(parent, name)
                parent = found ?: if (create) create(parent, Document.MIME_TYPE_DIR, name) else return null
            }
            return parent
        }

        override suspend fun children(parent: String): List<StoreEntry> = buildList {
            forEachChild(parent) { add(it) }
        }

        override suspend fun forEachChild(parent: String, visit: suspend (StoreEntry) -> Unit) {
            val parentNode = resolve(parent) ?: throw IOException("扫描期间目录已缺失")
            this.visit(parentNode) {
                val path = if (parent.isEmpty()) it.entry.name else "$parent/" + it.entry.name
                hints[path] = it.id
                visit(it.entry)
            }
        }

        override suspend fun stat(path: String): StoreEntry? = resolve(path)?.entry

        override suspend fun <T> authorizeCommit(action: suspend () -> T): T {
            checkGrant(tree, writable)
            if (document(rootId)?.entry?.isDirectory != true) throw IOException("手机目录或存储卷已离线")
            return action()
        }

        // Where the provider supports document paths, check the complete ancestry by ID.
        // This avoids re-enumerating a 1,000-file parent for every hash operation.
        override suspend fun statObserved(path: String, entry: StoreEntry): StoreEntry? {
            val id = hints[path] ?: return stat(path)
            if (id != entry.identity) return stat(path)
            val chain = try {
                DocumentsContract.findDocumentPath(resolver, uri(id))?.path
            } catch (_: UnsupportedOperationException) { null }
            if (chain == null) return stat(path)
            val expected = mutableListOf(rootId)
            var current = ""
            for (part in checkedPath(path).split('/')) {
                current = if (current.isEmpty()) part else "$current/$part"
                expected += hints[current] ?: return stat(path)
            }
            if (chain.takeLast(expected.size) != expected) throw ReviewRequiredException("文件已移出预览时的目录")
            return document(id)?.entry
        }

        override suspend fun readObserved(path: String, entry: StoreEntry): InputStream {
            val id = entry.identity ?: return read(path)
            if (hints[path] != id) return read(path)
            return input(uri(id))
        }

        override suspend fun read(path: String): InputStream {
            val file = resolve(path) ?: throw ReviewRequiredException("手机文件已缺失")
            if (file.entry.isDirectory) throw ReviewRequiredException("目录不能作为普通文件读取")
            return input(file.uri)
        }

        private fun input(uri: Uri): InputStream = resolver.openInputStream(uri)
            ?: throw IOException("手机文件当前无法读取")

        private fun create(parent: Node, mime: String, name: String): Node {
            if (parent.flags and Document.FLAG_DIR_SUPPORTS_CREATE == 0) {
                throw ReviewRequiredException("所选目录不支持创建文件，请选择可写目录")
            }
            val allocated = DocumentsContract.createDocument(resolver, parent.uri, mime, checkedSegment(name))
                ?: throw IOException("提供方无法创建新文件")
            if (allocated.authority != tree.authority || !DocumentsContract.isTreeUri(allocated) ||
                DocumentsContract.getTreeDocumentId(allocated) != rootId) throw SecurityException("提供方返回了授权范围外的文件")
            val result = document(DocumentsContract.getDocumentId(allocated))
                ?: throw IOException("无法读取新建文件的身份")
            if (result.entry.name != name) {
                // createDocument allocated this object. Its returned ID is the only cleanup target.
                if (result.flags and Document.FLAG_SUPPORTS_DELETE != 0) DocumentsContract.deleteDocument(resolver, result.uri)
                throw ReviewRequiredException("提供方另行分配了文件名，请重新预览")
            }
            return result
        }

        private fun ownerKey(op: String, stage: Boolean) = key("operation", identity, op, stage.toString())
        private fun indexKey(id: String) = key("object", identity, id)
        private fun allocationKey(path: String) = key("allocating", identity, foldedPath(path))
        private fun receipt(json: String): SafOperationReceipt = SafOperationReceipt.decode(json)
            ?: throw ReviewRequiredException("手机文件的提交记录无法识别，请保留文件并重新核对")

        private fun load(op: String, stage: Boolean): SafOperationReceipt? {
            val stored = journal.getString(ownerKey(op, stage), null)?.let(::receipt) ?: return null
            if (stored.operation != op || stored.stage != stage || stored.root != identity)
                throw ReviewRequiredException("手机文件的提交记录与当前操作不符，请重新核对")
            return stored
        }

        private fun save(record: SafOperationReceipt, allocationPath: String) {
            val json = record.encode()
            if (!journal.edit().putString(ownerKey(record.operation, record.stage), json)
                    .putString(indexKey(record.id), json).remove(allocationKey(allocationPath)).commit()) {
                throw IOException("无法记录新建对象身份")
            }
        }

        private fun token(fd: ParcelFileDescriptor): String {
            val st = Os.fstat(fd.fileDescriptor)
            if (!OsConstants.S_ISREG(st.st_mode) || st.st_ino == 0L) {
                throw ReviewRequiredException("提供方不能核对新文件的身份，请另选可写目录")
            }
            return "${st.st_dev}:${st.st_ino}"
        }

        private fun descriptor(file: Node, mode: String): ParcelFileDescriptor =
            resolver.openFileDescriptor(file.uri, mode) ?: throw IOException("无法打开手机文件")

        private fun confirms(file: Node?, record: SafOperationReceipt): Boolean =
            file != null && record.root == identity && file.id == record.id && !file.entry.isDirectory &&
                descriptor(file, "rw").use { token(it) == record.token }

        // ExternalStorageProvider can serve "r" through a MediaStore proxy and "rw" through the
        // backing file. A receipt for an app-created file always uses the same non-truncating view.
        private fun ownedInput(file: Node, record: SafOperationReceipt): InputStream {
            val fd = descriptor(file, "rw")
            try {
                if (token(fd) != record.token) throw ReviewRequiredException("暂存对象身份已变更")
                return ParcelFileDescriptor.AutoCloseInputStream(fd)
            } catch (failure: Throwable) {
                fd.close()
                throw failure
            }
        }

        override suspend fun ownsTemporary(path: String, entry: StoreEntry): Boolean {
            val id = entry.identity ?: return false
            if (journal.contains(allocationKey(path))) {
                throw ReviewRequiredException("上次新建文件时中断，尚未确认对象身份，请核对目录中的新文件")
            }
            val record = journal.getString(indexKey(id), null)?.let(::receipt) ?: return false
            if (!confirms(document(id), record)) return false
            if (record.stage) return true
            // A partially published new document is neither absent nor a trustworthy input.
            if (!verifiedFinal(path, record, record.hash)) throw ReviewRequiredException("目录还有尚未核验的新副本，请先恢复该次运行")
            return false
        }

        private suspend fun verifiedFinal(path: String, record: SafOperationReceipt, hash: String?): Boolean {
            if (record.path != path || record.hash != hash || !confirms(resolve(path), record)) return false
            return ownedInput(document(record.id) ?: return false, record).use { contentDigest(it, record.size)?.hash } == record.hash
        }

        override suspend fun committed(path: String, operationId: String, hash: String?): Boolean {
            val record = load(operationId, false) ?: return false
            if (!verifiedFinal(path, record, hash)) return false
            journal.edit().remove(indexKey(record.id)).apply()
            val stage = load(operationId, true)
            if (stage != null) runCatching { document(stage.id)?.let { discardStage(it, stage) } }
            return true
        }

        override suspend fun canResumeNew(path: String, operationId: String, hash: String): Boolean {
            val record = load(operationId, false) ?: return false
            return journal.contains(indexKey(record.id)) && record.path == path && record.hash == hash &&
                confirms(resolve(path), record)
        }

        private suspend fun allocate(
            parent: Node, name: String, sourceHash: String, size: Long, operation: String,
            originalPath: String, stage: Boolean
        ): Pair<Node, SafOperationReceipt> {
            val old = load(operation, stage)
            if (old != null) {
                val previous = child(parent, name)
                if (previous != null && old.path == originalPath && old.hash == sourceHash &&
                    old.size == size && confirms(previous, old)) return previous to old
                throw ReviewRequiredException("此前创建的文件身份已改变，请重新预览")
            }
            if (child(parent, name) != null) throw ReviewRequiredException("目标名称已存在，请另存新副本")
            val directory = originalPath.substringBeforeLast('/', "")
            val allocating = if (directory.isEmpty()) name else "$directory/$name"
            // If the process dies inside createDocument there is no returned object identity yet.
            // A later scan must flag that candidate rather than treating it as an ordinary source.
            if (!journal.edit().putString(allocationKey(allocating), operation).commit()) throw IOException("无法登记新建意图")
            val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase(Locale.ROOT))
                ?: "application/octet-stream"
            val fresh = create(parent, mime, name)
            val record = descriptor(fresh, "rw").use { fd ->
                if (Os.fstat(fd.fileDescriptor).st_size != 0L) throw ReviewRequiredException("新建对象非空，原件已保留")
                SafOperationReceipt(identity, originalPath, fresh.id, token(fd), sourceHash, size, operation, stage)
            }
            save(record, allocating)
            return fresh to record
        }

        private suspend fun fill(
            destination: Node, record: SafOperationReceipt, source: suspend () -> InputStream,
            progress: CopyProgress
        ) {
            descriptor(destination, "rw").use { fd ->
                if (token(fd) != record.token) throw ReviewRequiredException("新文件已被替换，停止写入")
                val offset = Os.fstat(fd.fileDescriptor).st_size
                if (offset !in 0..record.size) throw ReviewRequiredException("新文件长度与记录不符")
                val space = Os.fstatvfs(fd.fileDescriptor)
                val remaining = record.size - offset
                if (space.f_frsize > 0 && space.f_bavail >= 0 &&
                    remaining / space.f_frsize + (if (remaining % space.f_frsize == 0L) 0 else 1) > space.f_bavail) {
                    throw IOException("手机目录可用空间不足")
                }
                val out = ParcelFileDescriptor.AutoCloseOutputStream(ParcelFileDescriptor.dup(fd.fileDescriptor))
                out.use {
                    val lock = out.channel.tryLock() ?: throw ReviewRequiredException("另一项写入正在使用新文件")
                    lock.use {
                        out.channel.position(offset)
                        ownedInput(destination, record).use { prefix ->
                            source().use { incoming ->
                                appendVerifiedContent(incoming, prefix, offset, out, record.size, record.hash, progress)
                            }
                        }
                        fd.fileDescriptor.sync()
                    }
                }
            }
            if (!confirms(document(record.id), record) || ownedInput(destination, record).use { contentDigest(it, record.size)?.hash } != record.hash) {
                throw ReviewRequiredException("写入结果未能核验，请保留文件并重新预览")
            }
        }

        override suspend fun put(
            path: String, expected: StoreEntry?, expectedHash: String?, sourceHash: String, size: Long,
            operationId: String, openSource: suspend () -> InputStream, checkSource: suspend () -> Unit,
            onProgress: CopyProgress, commitGuard: suspend (suspend () -> Unit) -> Unit
        ) {
            checkedPath(path)
            if (expected != null || expectedHash != null) throw ReviewRequiredException("手机目录不支持保护原件的覆盖，请另存新副本")
            checkGrant(tree, true)
            val index = (identity + foldedPath(path)).hashCode() and Int.MAX_VALUE
            locks[index % locks.size].withLock {
                if (committed(path, operationId, sourceHash)) return@withLock
                if (stat(path) != null && !canResumeNew(path, operationId, sourceHash)) {
                    throw ReviewRequiredException("目标已存在，请重新预览或另存新副本")
                }
                val parentPath = path.substringBeforeLast('/', "")
                val parent = resolve(parentPath) ?: run {
                    var created: Node? = null
                    commitGuard {
                        currentCoroutineContext().ensureActive()
                        checkGrant(tree, true)
                        created = resolve(parentPath, create = true)
                    }
                    created ?: throw IOException("无法创建目标子目录")
                }
                val stageName = ".sambasync-" + UUID.nameUUIDFromBytes(operationId.toByteArray(Charsets.UTF_8)) + ".part"
                val (staged, stageRecord) = allocate(parent, stageName, sourceHash, size, operationId, path, true)
                try {
                    fill(staged, stageRecord, openSource, onProgress)
                    checkSource()
                    commitGuard {
                        currentCoroutineContext().ensureActive()
                        checkGrant(tree, true)
                        if (resolve(parentPath)?.id != parent.id) throw ReviewRequiredException("目标目录身份已改变")
                        // Generic renameDocument has no no-replace guarantee. Use only the new object
                        // returned by createDocument, with its identity recorded before the first write.
                        val (target, receipt) = allocate(parent, path.substringAfterLast('/'), sourceHash, size, operationId, path, false)
                        fill(target, receipt, { ownedInput(staged, stageRecord) }, {})
                        if (!committed(path, operationId, sourceHash)) throw ReviewRequiredException("目标名称或内容未能核验")
                    }
                } catch (failure: Exception) {
                    withContext(NonCancellable) {
                        // Leave an uncertain final document and its receipt available for recovery.
                        // A successfully authenticated full target must never be removed on unwind.
                        val pending = load(operationId, false)
                        if (pending == null) runCatching { discardStage(staged, stageRecord) }
                    }
                    throw failure
                }
                runCatching { discardStage(staged, stageRecord) }
            }
        }

        private fun discardStage(file: Node, record: SafOperationReceipt) {
            if (file.flags and Document.FLAG_SUPPORTS_DELETE == 0 || !confirms(document(file.id), record)) return
            if (DocumentsContract.deleteDocument(resolver, file.uri)) {
                journal.edit().remove(ownerKey(record.operation, true)).remove(indexKey(file.id)).apply()
            }
        }

        override suspend fun remove(
            path: String, expected: StoreEntry, expectedHash: String, alsoCheck: suspend () -> Unit,
            operationId: String, commitGuard: suspend (suspend () -> Unit) -> Unit
        ): Unit = throw ReviewRequiredException("此手机目录缺少按对象版本删除的能力，请保留原件或在手机核对")
    }

    private companion object {
        val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE,
            Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED, Document.COLUMN_FLAGS)

        fun key(vararg fields: String): String {
            val digest = MessageDigest.getInstance("SHA-256")
            fields.forEach {
                val bytes = it.toByteArray(Charsets.UTF_8)
                digest.update(java.nio.ByteBuffer.allocate(4).putInt(bytes.size).array())
                digest.update(bytes)
            }
            return digest.digest().hex()
        }
    }
}
