package com.sambasync.tool.core.sync

import com.sambasync.tool.core.storage.*
import com.sambasync.tool.data.model.SyncDirection
import com.sambasync.tool.data.model.SyncTask
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal object VerifiedOperation {
    private val locks = Array(128) { Mutex() }

    suspend fun apply(
        task: SyncTask, item: PlannedFile, local: SyncStore, remote: SyncStore,
        onProgress: CopyProgress = CopyProgress {}, beforeCommit: suspend () -> Unit = {}
    ) {
        checkPlan(task.isEnabled && item.localRoot == local.identity && item.remoteRoot == remote.identity &&
            item.planScope == syncScope(task, local, remote), "任务配置或目录身份已改变，请重新预览")
        checkedPath(item.relativePath)
        checkedPath(item.targetPath)
        val path = item.relativePath
        val phone = Side(local, item.localSize, item.localModifiedAt, item.localIdentity, item.localHash)
        val nas = Side(remote, item.remoteSize, item.remoteModifiedAt, item.remoteIdentity, item.remoteHash)
        if (item.action == "SKIP") {
            phone.verify(path)
            nas.verify(path)
            return
        }
        if (item.action == "CONFLICT") throw ReviewRequiredException("文件需要逐项选择处理方式")
        checkPlan(item.verification == "SHA-256", "未核验的文件需要重新预览")

        val keepBoth = item.action == "KEEP_BOTH"
        val remove = item.action == "DELETE_LOCAL" || item.action == "DELETE_REMOTE"
        val toNas = when (item.action) {
            "UPLOAD", "DELETE_REMOTE" -> true
            "DOWNLOAD", "DELETE_LOCAL" -> false
            "KEEP_BOTH" -> task.syncDirection != SyncDirection.REMOTE_TO_LOCAL && item.localHash != null
            else -> throw ReviewRequiredException("计划动作无效，请重新预览")
        }
        checkPlan(if (toNas) task.syncDirection != SyncDirection.REMOTE_TO_LOCAL
            else task.syncDirection != SyncDirection.LOCAL_TO_REMOTE, "该动作与任务同步方向不符")
        val source = if (toNas) phone else nas
        val dest = if (toNas) nas else phone
        val target = if (keepBoth) item.targetPath else path
        if (keepBoth) {
            checkPlan(path.substringBeforeLast('/', "") == target.substringBeforeLast('/', "") &&
                foldedPath(path) != foldedPath(target), "另存副本必须使用计划中相同目录的新文件名")
        }
        val key = (dest.store.identity + "/" + foldedPath(target)).hashCode() and Int.MAX_VALUE
        locks[key % locks.size].withLock {
            currentCoroutineContext().ensureActive()
            val guard: suspend (suspend () -> Unit) -> Unit = { change ->
                source.store.authorizeCommit {
                    currentCoroutineContext().ensureActive()
                    TaskPublicationFence.protect(task.taskId) {
                        beforeCommit()
                        change()
                    }
                }
            }
            source.verify(path)
            if (remove) {
                checkPlan(task.deleteSyncEnabled && item.deletionApproved && source.size == null &&
                    dest.hash != null, "此删除尚未获本次计划批准")
                if (dest.store.stat(target) == null) {
                    checkPlan(item.recovery && dest.store.committed(target, item.operationId, null),
                        "无法确认此前的删除结果，请核对当前文件")
                    return@withLock
                }
                val existing = dest.verify(target) ?: throw ReviewRequiredException("待删除文件已变化")
                checkPlan(dest.store.canDelete, "目标不支持安全删除，请保留原件或在目标设备核对")
                dest.store.remove(target, existing, dest.hash!!, { source.verify(path) }, item.operationId, guard)
                checkPlan(dest.store.stat(target) == null, "删除结果未能核验，请核对目标")
                return@withLock
            }
            val hash = source.hash ?: throw ReviewRequiredException("来源没有已核验的内容摘要")
            val size = source.size ?: throw ReviewRequiredException("来源缺失，请重新预览")
            if (keepBoth) dest.verify(path)
            if (item.recovery && dest.store.committed(target, item.operationId, hash)) {
                onProgress.startingAt(size)
                onProgress.verifying()
                val current = dest.store.stat(target)
                checkPlan(current != null && dest.store.verifiedContent(target, current, size).hash == hash,
                    "此前提交的目标文件已改变，请重新预览")
                return@withLock
            }
            val resumingNew = item.recovery && (keepBoth || dest.size == null) &&
                dest.store.canResumeNew(target, item.operationId, hash)
            val previous = if (keepBoth || resumingNew) {
                checkPlan(resumingNew || dest.store.stat(target) == null, "预留的副本名称已被使用，请重新预览")
                null
            } else dest.verify(target)
            checkPlan(previous == null || dest.store.canReplace, "目标无法安全覆盖，请另存新副本")
            dest.store.put(target, previous, if (keepBoth) null else dest.hash, hash, size, item.operationId,
                { source.store.read(path) }, {
                    source.verify(path)
                    if (keepBoth) dest.verify(path)
                }, onProgress, guard)
            onProgress.verifying()
            val written = dest.store.stat(target)
            checkPlan(written != null && dest.store.verifiedContent(target, written, size).hash == hash,
                "目标内容未能核验，请重新预览")
        }
    }

    private data class Side(
        val store: SyncStore, val size: Long?, val time: Long?, val id: String?, val hash: String?
    ) {
        suspend fun verify(path: String): StoreEntry? {
            val entry = store.stat(path)
            if (size == null) {
                checkPlan(entry == null, "预览时缺少的文件现在已经存在，请重新预览")
                return null
            }
            if (entry == null || entry.isDirectory || entry.size >= 0 && entry.size != size ||
                time != entry.modifiedAt || id != entry.identity) {
                throw ReviewRequiredException("文件身份、时间或大小与预览不符，请重新预览")
            }
            if (hash != null) {
                val actual = store.verifiedContent(path, entry, size)
                checkPlan(actual.hash == hash && actual.size == size, "文件内容与预览不符，请重新预览")
            }
            return entry
        }
    }

    private fun checkPlan(valid: Boolean, message: String) {
        if (!valid) throw ReviewRequiredException(message)
    }
}
