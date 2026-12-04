package com.sambasync.tool.core.sync

import com.sambasync.tool.data.model.SyncDirection
import org.junit.Assert.assertEquals
import org.junit.Test

class SyncDecisionClassifierTest {

    @Test
    fun pathOnlySnapshotCannotAuthorizeDeletion() {
        val decision = SyncDecisionClassifier.classify(
            SyncDecisionInput(SyncDirection.BIDIRECTIONAL, OneSidedFileLocation.LOCAL_ONLY,
                deleteSyncEnabled = true, previousLocalExists = true, previousRemoteExists = true)
        )
        assertEquals(SyncFileAction.UPLOAD, decision)
    }

    @Test
    fun bidirectionalLocalOnlyWithoutRemoteSnapshotUploadsNewFile() {
        val action = classify(
            direction = SyncDirection.BIDIRECTIONAL,
            location = OneSidedFileLocation.LOCAL_ONLY,
            deleteSyncEnabled = true,
            previousLocalExists = false,
            previousRemoteExists = false
        )

        assertEquals(SyncFileAction.UPLOAD, action)
    }

    @Test
    fun bidirectionalLocalOnlyWithRemoteSnapshotDeletesLocalFile() {
        val action = classify(
            direction = SyncDirection.BIDIRECTIONAL,
            location = OneSidedFileLocation.LOCAL_ONLY,
            deleteSyncEnabled = true,
            previousLocalExists = true,
            previousRemoteExists = true
        )

        assertEquals(SyncFileAction.DELETE_LOCAL, action)
    }

    @Test
    fun bidirectionalRemoteOnlyWithoutLocalSnapshotDownloadsNewFile() {
        val action = classify(
            direction = SyncDirection.BIDIRECTIONAL,
            location = OneSidedFileLocation.REMOTE_ONLY,
            deleteSyncEnabled = true,
            previousLocalExists = false,
            previousRemoteExists = false
        )

        assertEquals(SyncFileAction.DOWNLOAD, action)
    }

    @Test
    fun bidirectionalRemoteOnlyWithLocalSnapshotDeletesRemoteFile() {
        val action = classify(
            direction = SyncDirection.BIDIRECTIONAL,
            location = OneSidedFileLocation.REMOTE_ONLY,
            deleteSyncEnabled = true,
            previousLocalExists = true,
            previousRemoteExists = true
        )

        assertEquals(SyncFileAction.DELETE_REMOTE, action)
    }

    @Test
    fun localToRemoteRemoteOnlyDeletesRemoteOnlyWithLocalSnapshot() {
        val action = classify(
            direction = SyncDirection.LOCAL_TO_REMOTE,
            location = OneSidedFileLocation.REMOTE_ONLY,
            deleteSyncEnabled = true,
            previousLocalExists = true,
            previousRemoteExists = true
        )

        assertEquals(SyncFileAction.DELETE_REMOTE, action)
    }

    @Test
    fun remoteToLocalLocalOnlyDeletesLocalOnlyWithRemoteSnapshot() {
        val action = classify(
            direction = SyncDirection.REMOTE_TO_LOCAL,
            location = OneSidedFileLocation.LOCAL_ONLY,
            deleteSyncEnabled = true,
            previousLocalExists = true,
            previousRemoteExists = true
        )

        assertEquals(SyncFileAction.DELETE_LOCAL, action)
    }

    @Test
    fun deleteDisabledPreservesTransferDirection() {
        assertEquals(
            SyncFileAction.UPLOAD,
            classify(
                direction = SyncDirection.LOCAL_TO_REMOTE,
                location = OneSidedFileLocation.LOCAL_ONLY,
                deleteSyncEnabled = false,
                previousLocalExists = true,
                previousRemoteExists = true
            )
        )
        assertEquals(
            SyncFileAction.DOWNLOAD,
            classify(
                direction = SyncDirection.REMOTE_TO_LOCAL,
                location = OneSidedFileLocation.REMOTE_ONLY,
                deleteSyncEnabled = false,
                previousLocalExists = true,
                previousRemoteExists = true
            )
        )
    }

    private fun classify(
        direction: SyncDirection,
        location: OneSidedFileLocation,
        deleteSyncEnabled: Boolean,
        previousLocalExists: Boolean,
        previousRemoteExists: Boolean
    ): SyncFileAction {
        return SyncDecisionClassifier.classify(
            SyncDecisionInput(
                direction = direction,
                location = location,
                deleteSyncEnabled = deleteSyncEnabled,
                previousLocalExists = previousLocalExists,
                previousRemoteExists = previousRemoteExists,
                verifiedBaselineHash = if (previousLocalExists && previousRemoteExists) "a".repeat(64) else null,
                observedHash = "a".repeat(64)
            )
        )
    }
}
