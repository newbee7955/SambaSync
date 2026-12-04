package com.sambasync.tool.core.sync

import com.sambasync.tool.core.storage.StoreEntry
import com.sambasync.tool.core.storage.foldedPath
import com.sambasync.tool.data.model.ConflictStrategy
import com.sambasync.tool.data.model.SyncDirection
import com.sambasync.tool.data.model.SyncTask

internal object ConflictResolver {
    fun bothChanged(task: SyncTask, local: StoreEntry, remote: StoreEntry): String {
        val choice = when (task.conflictStrategy) {
            ConflictStrategy.KEEP_BOTH -> "KEEP_BOTH"
            ConflictStrategy.MANUAL_CHOOSE -> "CONFLICT"
            ConflictStrategy.PREFER_LOCAL -> "UPLOAD"
            ConflictStrategy.PREFER_REMOTE -> "DOWNLOAD"
            ConflictStrategy.PREFER_NEWER -> newer(local, remote)
        }
        return when {
            choice == "UPLOAD" && task.syncDirection == SyncDirection.REMOTE_TO_LOCAL -> "CONFLICT"
            choice == "DOWNLOAD" && task.syncDirection == SyncDirection.LOCAL_TO_REMOTE -> "CONFLICT"
            else -> choice
        }
    }

    private fun newer(local: StoreEntry, remote: StoreEntry): String {
        val left = local.timeUncertaintyMs ?: return "CONFLICT"
        val right = remote.timeUncertaintyMs ?: return "CONFLICT"
        if (local.modifiedAt <= 0 || remote.modifiedAt <= 0 || left < 0 || right < 0) return "CONFLICT"
        val uncertainty = left.coerceAtMost(Long.MAX_VALUE - right) + right
        return when {
            local.modifiedAt - remote.modifiedAt > uncertainty -> "UPLOAD"
            remote.modifiedAt - local.modifiedAt > uncertainty -> "DOWNLOAD"
            else -> "CONFLICT"
        }
    }

    fun alternate(path: String, fromPhone: Boolean, reserved: MutableSet<String>): String {
        val directory = path.substringBeforeLast('/', "")
        val name = path.substringAfterLast('/')
        val dot = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
        val origin = if (fromPhone) "手机副本" else "NAS副本"
        var index = 1
        while (true) {
            val suffix = if (index == 1) origin else "$origin $index"
            val label = " ($suffix)"
            // Leave space for the suffix on both an SMB name and Android's UTF-8 filesystem.
            val extension = name.drop(dot).takeIf { it.toByteArray(Charsets.UTF_8).size <= 64 }.orEmpty()
            var stem = if (extension.isEmpty()) name else name.take(dot)
            while ((stem + label + extension).toByteArray(Charsets.UTF_8).size > 255) {
                stem = stem.dropLast(Character.charCount(stem.codePointBefore(stem.length)))
            }
            val sibling = stem + label + extension
            val candidate = if (directory.isEmpty()) sibling else "$directory/$sibling"
            if (reserved.add(foldedPath(candidate))) return candidate
            index++
        }
    }
}
