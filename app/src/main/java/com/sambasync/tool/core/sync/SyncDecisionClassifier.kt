package com.sambasync.tool.core.sync

import com.sambasync.tool.data.model.SyncDirection

enum class OneSidedFileLocation { LOCAL_ONLY, REMOTE_ONLY }
enum class SyncFileAction { UPLOAD, DOWNLOAD, DELETE_LOCAL, DELETE_REMOTE, CONFLICT, IGNORE }

data class SyncDecisionInput(
    val direction: SyncDirection,
    val location: OneSidedFileLocation,
    val deleteSyncEnabled: Boolean,
    val previousLocalExists: Boolean,
    val previousRemoteExists: Boolean,
    val verifiedBaselineHash: String? = null,
    val observedHash: String? = null
)

object SyncDecisionClassifier {
    fun classify(input: SyncDecisionInput): SyncFileAction {
        val local = input.location == OneSidedFileLocation.LOCAL_ONLY
        val verifiedBefore = input.previousLocalExists && input.previousRemoteExists &&
            input.verifiedBaselineHash?.matches(SHA256) == true
        if (verifiedBefore && input.observedHash != input.verifiedBaselineHash) return SyncFileAction.CONFLICT

        val canCopy = if (local) input.direction != SyncDirection.REMOTE_TO_LOCAL
            else input.direction != SyncDirection.LOCAL_TO_REMOTE
        val canDelete = if (local) input.direction != SyncDirection.LOCAL_TO_REMOTE
            else input.direction != SyncDirection.REMOTE_TO_LOCAL
        return when {
            verifiedBefore && canDelete && input.deleteSyncEnabled ->
                if (local) SyncFileAction.DELETE_LOCAL else SyncFileAction.DELETE_REMOTE
            canCopy -> if (local) SyncFileAction.UPLOAD else SyncFileAction.DOWNLOAD
            else -> SyncFileAction.IGNORE
        }
    }

    internal val SHA256 = Regex("[0-9a-f]{64}")
}
