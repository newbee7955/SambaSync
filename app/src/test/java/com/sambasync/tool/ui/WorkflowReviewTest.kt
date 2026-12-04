package com.sambasync.tool.ui

import com.sambasync.tool.data.model.SyncDirection
import com.sambasync.tool.data.model.SyncLog
import com.sambasync.tool.data.model.SyncLogStatus
import com.sambasync.tool.ui.common.PlanLine
import com.sambasync.tool.ui.settings.diagnosticRow
import org.junit.Assert.*
import org.junit.Test

class WorkflowReviewTest {
    private val conflict = PlanLine("photo.jpg", "CONFLICT", "CONFLICT", "photo (手机副本).jpg",
        11, 12, 100, 200, "local-hash", "nas-hash")

    @Test fun availableChoicesRespectDirectionAndMissingEvidence() {
        assertEquals(listOf("SKIP", "UPLOAD", "KEEP_BOTH"), conflict.choices(SyncDirection.LOCAL_TO_REMOTE))
        assertEquals(listOf("SKIP", "DOWNLOAD", "KEEP_BOTH"), conflict.choices(SyncDirection.REMOTE_TO_LOCAL))
        val changedSurvivor = conflict.copy(localSize = null, localHash = null)
        assertEquals(listOf("SKIP"), changedSurvivor.choices(SyncDirection.LOCAL_TO_REMOTE))
        assertEquals(listOf("SKIP", "DOWNLOAD"), changedSurvivor.choices(SyncDirection.BIDIRECTIONAL))
        assertEquals(listOf("SKIP"), conflict.copy(localHash = null, remoteHash = null).choices(SyncDirection.BIDIRECTIONAL))
        assertEquals(listOf("SKIP", "KEEP_BOTH"), conflict.copy(allowed = listOf("SKIP", "KEEP_BOTH")).choices(SyncDirection.BIDIRECTIONAL))
        assertEquals(listOf("SKIP"), conflict.copy(original = "SKIP", state = "REVIEW").choices(SyncDirection.BIDIRECTIONAL))
    }

    @Test fun destructiveChoicesNameOnlyTheOriginallyProposedDevice() {
        for (action in listOf("DELETE_LOCAL", "DELETE_REMOTE")) {
            val row = conflict.copy(original = action, action = action)
            assertEquals(listOf("SKIP", action), row.choices(SyncDirection.BIDIRECTIONAL))
            assertEquals("保留此文件", row.choiceLabel("SKIP", SyncDirection.BIDIRECTIONAL))
        }
        assertTrue(conflict.choiceLabel("KEEP_BOTH", SyncDirection.LOCAL_TO_REMOTE).contains("photo (手机副本).jpg"))
    }

    @Test fun exportedDiagnosticIsIdenticalRegardlessOfSecretsOrPathsInHistoricalRecords() {
        val log = SyncLog("run", "task", "private-task", "user", "private-host", "/private/path", 20, 50,
            30L, SyncLogStatus.PARTIAL_SUCCESS, 10, 8, 2, 0, 2048, 1024, "private-name", "smb://user:password@nas/file")
        val clean = "1,PARTIAL_SUCCESS,30,8,2,0,0,1024"
        assertEquals(clean, diagnosticRow(1, log))
        assertEquals(clean, diagnosticRow(1, log.copy(taskName = "a,b\nsecret", conflictDetails = "credentials")))
    }
}
