package com.sambasync.tool.core.sync

import com.sambasync.tool.data.model.SyncDirection

enum class OneSidedFileLocation {
    LOCAL_ONLY,
    REMOTE_ONLY
}

enum class SyncFileAction {
    UPLOAD,
    DOWNLOAD,
    DELETE_LOCAL,
    DELETE_REMOTE,
    IGNORE
}

data class SyncDecisionInput(
    val direction: SyncDirection,
    val location: OneSidedFileLocation,
    val deleteSyncEnabled: Boolean,
    val previousLocalExists: Boolean,
    val previousRemoteExists: Boolean
)

object SyncDecisionClassifier {
    fun classify(input: SyncDecisionInput): SyncFileAction {
        return when (input.direction) {
            SyncDirection.LOCAL_TO_REMOTE -> classifyLocalToRemote(input)
            SyncDirection.REMOTE_TO_LOCAL -> classifyRemoteToLocal(input)
            SyncDirection.BIDIRECTIONAL -> classifyBidirectional(input)
        }
    }

    private fun classifyLocalToRemote(input: SyncDecisionInput): SyncFileAction {
        return when (input.location) {
            OneSidedFileLocation.LOCAL_ONLY -> SyncFileAction.UPLOAD
            OneSidedFileLocation.REMOTE_ONLY -> {
                if (input.deleteSyncEnabled && input.previousLocalExists) {
                    SyncFileAction.DELETE_REMOTE
                } else {
                    SyncFileAction.IGNORE
                }
            }
        }
    }

    private fun classifyRemoteToLocal(input: SyncDecisionInput): SyncFileAction {
        return when (input.location) {
            OneSidedFileLocation.LOCAL_ONLY -> {
                if (input.deleteSyncEnabled && input.previousRemoteExists) {
                    SyncFileAction.DELETE_LOCAL
                } else {
                    SyncFileAction.IGNORE
                }
            }
            OneSidedFileLocation.REMOTE_ONLY -> SyncFileAction.DOWNLOAD
        }
    }

    private fun classifyBidirectional(input: SyncDecisionInput): SyncFileAction {
        return when (input.location) {
            OneSidedFileLocation.LOCAL_ONLY -> {
                if (input.deleteSyncEnabled && input.previousRemoteExists) {
                    SyncFileAction.DELETE_LOCAL
                } else {
                    SyncFileAction.UPLOAD
                }
            }
            OneSidedFileLocation.REMOTE_ONLY -> {
                if (input.deleteSyncEnabled && input.previousLocalExists) {
                    SyncFileAction.DELETE_REMOTE
                } else {
                    SyncFileAction.DOWNLOAD
                }
            }
        }
    }
}
