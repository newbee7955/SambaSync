package com.sambasync.tool.core.sync

import com.sambasync.tool.core.storage.*
import com.sambasync.tool.data.model.SyncTask
import java.security.MessageDigest
import java.util.UUID

/** The entire value is persisted before execution. Null hashes never establish equality. */
data class PlannedFile(
    val relativePath: String,
    val action: String,
    val localHash: String?,
    val remoteHash: String?,
    val size: Long,
    val targetPath: String = relativePath,
    val operationId: String = UUID.randomUUID().toString(),
    val localSize: Long? = null,
    val remoteSize: Long? = null,
    val localModifiedAt: Long? = null,
    val remoteModifiedAt: Long? = null,
    val localIdentity: String? = null,
    val remoteIdentity: String? = null,
    val localRoot: String = "",
    val remoteRoot: String = "",
    val planScope: String = "",
    val verification: String = "SHA-256",
    val reason: String = "",
    val recovery: Boolean = false,
    val deletionApproved: Boolean = false,
    val allowedActions: List<String>? = null,
    val localDisplayRoot: String? = null,
    val remoteDisplayRoot: String? = null
)

internal fun syncScope(task: SyncTask, local: SyncStore, remote: SyncStore): String {
    val fields = listOf("sync-scope-v1", local.identity, remote.identity, task.associatedUserId,
        task.syncDirection.name, task.compareStrategy.name, task.conflictStrategy.name,
        task.deleteSyncEnabled.toString(), task.incrementalSyncEnabled.toString(), task.fileFilterRules.orEmpty())
    val digest = MessageDigest.getInstance("SHA-256")
    // Length-prefix values so separators within a URI, filter or account label are unambiguous.
    fields.forEach { field ->
        val bytes = field.toByteArray(Charsets.UTF_8)
        digest.update(java.nio.ByteBuffer.allocate(4).putInt(bytes.size).array())
        digest.update(bytes)
    }
    return digest.digest().hex()
}

internal suspend fun SyncStore.verifiedContent(path: String, entry: StoreEntry, plannedSize: Long? = null): ContentDigest {
    if (statObserved(path, entry) != entry || entry.isDirectory) throw ReviewRequiredException("文件在读取前发生变化，请重新预览")
    val reportedSize = entry.size.takeIf { it >= 0 }
    if (plannedSize != null && reportedSize != null && plannedSize != reportedSize)
        throw ReviewRequiredException("文件大小与预览不符，请重新预览")
    val content = readObserved(path, entry).use { contentDigest(it, plannedSize ?: reportedSize) }
    if (content == null || statObserved(path, entry) != entry) {
        throw ReviewRequiredException("文件在读取期间发生变化，请重新预览")
    }
    return content
}
