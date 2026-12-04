package com.sambasync.tool.core.sync

import com.google.gson.Gson
import com.google.gson.JsonParseException
import com.sambasync.tool.core.storage.*
import com.sambasync.tool.data.model.*
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.IOException
import java.util.ArrayDeque
import java.util.Locale

internal object FileComparator {
    private const val SMALL_FILE = 10L * 1024 * 1024

    suspend fun plan(
        task: SyncTask, local: SyncStore, remote: SyncStore, baseline: Map<String, String>
    ): List<PlannedFile> {
        val rules = PathFilter(task.fileFilterRules)
        val left = inventory(local)
        val right = inventory(remote)
        val byFoldedName = mutableMapOf<String, String>()
        val paths = (left.keys + right.keys).sorted()
        for (path in paths) {
            val other = byFoldedName.put(foldedPath(path), path)
            val a = left[path]
            val b = right[path]
            if (other != null && other != path || a != null && b != null && a.isDirectory != b.isDirectory) {
                throw ReviewRequiredException("两端名称大小写或文件类型冲突，请核对目录")
            }
        }
        val reserved = byFoldedName.keys.toMutableSet()
        val scope = syncScope(task, local, remote)
        val result = mutableListOf<PlannedFile>()
        for (path in paths) {
            currentCoroutineContext().ensureActive()
            val a = left[path]
            val b = right[path]
            if (a?.isDirectory == true || b?.isDirectory == true) continue
            if (!rules.includes(path, a) || !rules.includes(path, b)) continue
            val prior = baseline[path]?.takeIf { it.matches(SyncDecisionClassifier.SHA256) }
            val metadataMatch = a != null && b != null && a.size >= 0 && a.size == b.size &&
                a.modifiedAt > 0 && a.modifiedAt == b.modifiedAt
            val shortcut = metadataMatch && when (task.compareStrategy) {
                FileCompareStrategy.FAST -> true
                FileCompareStrategy.STANDARD -> a!!.size >= SMALL_FILE && prior == null
                FileCompareStrategy.STRICT -> false
            }
            val localContent = if (shortcut) null else observe(local, path, a)
            val remoteContent = if (shortcut) null else observe(remote, path, b)
            val localHash = localContent?.hash
            val remoteHash = remoteContent?.hash
            val unreadable = !shortcut && (a != null && localContent == null || b != null && remoteContent == null)
            var action = when {
                shortcut -> "SKIP"
                unreadable -> "CONFLICT"
                a == null || b == null -> oneSided(task, a != null, prior, localHash ?: remoteHash)
                localHash == remoteHash -> "SKIP"
                prior == null -> "CONFLICT"
                prior == remoteHash && task.syncDirection != SyncDirection.REMOTE_TO_LOCAL -> "UPLOAD"
                prior == localHash && task.syncDirection != SyncDirection.LOCAL_TO_REMOTE -> "DOWNLOAD"
                else -> ConflictResolver.bothChanged(task, a, b)
            }
            val cannotReplace = action == "UPLOAD" && b != null && !remote.canReplace ||
                action == "DOWNLOAD" && a != null && !local.canReplace
            if (cannotReplace) action = "CONFLICT"
            val fromPhone = task.syncDirection != SyncDirection.REMOTE_TO_LOCAL && a != null
            val target = if (action == "CONFLICT" || action == "KEEP_BOTH") {
                ConflictResolver.alternate(path, fromPhone, reserved)
            } else path
            val sourceSize = when (action) {
                "DOWNLOAD", "DELETE_REMOTE" -> remoteContent?.size ?: b?.size
                "KEEP_BOTH" -> if (fromPhone) localContent?.size else remoteContent?.size
                else -> localContent?.size ?: remoteContent?.size ?: a?.size ?: b?.size
            }
            result += PlannedFile(
                path, action, localHash, remoteHash, sourceSize?.coerceAtLeast(0) ?: 0, target,
                localSize = localContent?.size ?: a?.size, remoteSize = remoteContent?.size ?: b?.size,
                localModifiedAt = a?.modifiedAt, remoteModifiedAt = b?.modifiedAt,
                localIdentity = a?.identity, remoteIdentity = b?.identity,
                localRoot = local.identity, remoteRoot = remote.identity, planScope = scope,
                localDisplayRoot = task.localFolderPath, remoteDisplayRoot = task.remoteFolderPath,
                verification = when { unreadable -> "UNVERIFIED"; shortcut -> "METADATA"; else -> "SHA-256" },
                reason = when {
                    unreadable -> "未能读取文件内容，请恢复可读状态后重新预览"
                    cannotReplace -> "目标不支持保护原件的覆盖，请另存副本或保留原件"
                    action == "DELETE_LOCAL" && !local.canDelete -> "手机提供方无法按文件版本删除，可保留原件"
                    action == "DELETE_REMOTE" && !remote.canDelete -> "共享无法按文件版本删除，可保留原件"
                    action == "CONFLICT" && prior == null -> "首次遇到同名且内容不同的文件"
                    action == "CONFLICT" && (a == null || b == null) -> "一端已删除，另一端内容已改变"
                    else -> ""
                },
                allowedActions = buildList {
                    add("SKIP")
                    when (action) {
                        "DELETE_LOCAL" -> if (local.canDelete) add(action)
                        "DELETE_REMOTE" -> if (remote.canDelete) add(action)
                        else -> if (!unreadable) {
                            if (localHash != null && task.syncDirection != SyncDirection.REMOTE_TO_LOCAL &&
                                (b == null || remote.canReplace)) add("UPLOAD")
                            if (remoteHash != null && task.syncDirection != SyncDirection.LOCAL_TO_REMOTE &&
                                (a == null || local.canReplace)) add("DOWNLOAD")
                            if (a != null && b != null && localHash != null && remoteHash != null && target != path) add("KEEP_BOTH")
                        }
                    }
                }
            )
        }
        local.authorizeCommit {}
        remote.authorizeCommit {}
        return result
    }

    private suspend fun inventory(store: SyncStore): Map<String, StoreEntry> {
        val result = mutableMapOf<String, StoreEntry>()
        val names = mutableSetOf<String>()
        val directories = mutableSetOf<String>()
        val queue = ArrayDeque<String>()
        queue.add("")
        while (queue.isNotEmpty()) {
            val parent = queue.removeFirst()
            currentCoroutineContext().ensureActive()
            store.forEachChild(parent) { entry ->
                currentCoroutineContext().ensureActive()
                val name = checkedSegment(entry.name)
                val path = if (parent.isEmpty()) name else "$parent/$name"
                if (!names.add(foldedPath(path))) throw ReviewRequiredException("目录含有重名文件，请核对目录")
                if (!store.ownsTemporary(path, entry)) {
                    result[path] = entry
                    if (entry.isDirectory) {
                        if (entry.identity != null && !directories.add(entry.identity)) {
                            throw ReviewRequiredException("目录指向重复的存储对象，请重新核对范围")
                        }
                        queue.add(path)
                    }
                }
            }
        }
        return result
    }

    private suspend fun observe(store: SyncStore, path: String, entry: StoreEntry?): ContentDigest? =
        if (entry == null) null else try {
            store.verifiedContent(path, entry)
        } catch (e: ReviewRequiredException) {
            throw e
        } catch (_: IOException) {
            null
        }

    private fun oneSided(task: SyncTask, local: Boolean, prior: String?, actual: String?): String {
        val choice = SyncDecisionClassifier.classify(SyncDecisionInput(
            task.syncDirection, if (local) OneSidedFileLocation.LOCAL_ONLY else OneSidedFileLocation.REMOTE_ONLY,
            task.deleteSyncEnabled, prior != null, prior != null, prior, actual
        ))
        return if (choice == SyncFileAction.IGNORE) "SKIP" else choice.name
    }

    private class PathFilter(json: String?) {
        private val rules = try {
            if (json.isNullOrBlank()) FileFilterRules()
            else Gson().fromJson(json, FileFilterRules::class.java) ?: throw JsonParseException("null")
        } catch (_: JsonParseException) {
            throw ReviewRequiredException("过滤规则无法读取，请核对任务配置")
        }
        private val include = extensions(rules.includeExtensions)
        private val exclude = extensions(rules.excludeExtensions)
        private val patterns = try {
            rules.excludePathPatterns.orEmpty().map { Regex(it) }
        } catch (_: IllegalArgumentException) {
            throw ReviewRequiredException("过滤规则中的路径表达式无效")
        }

        fun includes(path: String, entry: StoreEntry?): Boolean {
            if (entry == null) return true
            val ext = entry.name.substringAfterLast('.', "").lowercase(Locale.ROOT)
            if (include.isNotEmpty() && ext !in include || ext in exclude || patterns.any { it.containsMatchIn(path) }) return false
            if (entry.size < 0 && (rules.minFileSize != null || rules.maxFileSize != null) ||
                entry.modifiedAt <= 0 && rules.modifiedAfter != null) {
                throw ReviewRequiredException("提供方缺少过滤规则所需的文件大小或修改时间")
            }
            return (rules.minFileSize?.let { entry.size >= it } ?: true) &&
                (rules.maxFileSize?.let { entry.size <= it } ?: true) &&
                (rules.modifiedAfter?.let { entry.modifiedAt >= it } ?: true)
        }

        private fun extensions(values: List<String>?) =
            values.orEmpty().map { it.trim().removePrefix(".").lowercase(Locale.ROOT) }.toSet()
    }

}
