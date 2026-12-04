package com.sambasync.tool

import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.sambasync.tool.data.local.AppDatabase
import com.sambasync.tool.data.local.dao.RECONCILE_RECORDED_RUNS
import com.sambasync.tool.data.model.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RunStorageTest {
    private fun log(id: String, status: SyncLogStatus = SyncLogStatus.RUNNING) = SyncLog(
        id, "task", "test", "account", "", "LOCAL_TO_REMOTE", 1, null, null, status,
        0, 0, 0, 0, 0, 0, null, null
    )

    private fun file(id: String, path: String, action: String, state: String, size: Long) =
        RunFile(id, path, action, action, state, null, null, size, path, null, null, null, null, "{}")

    @Test fun reconcilingRetainedPlansIsIdempotentAndPreservesLegacyLogsWithoutPlans() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            val legacy = log("legacy", SyncLogStatus.CANCELLED).copy(totalFiles = 7, successFiles = 5,
                failedFiles = 1, skippedFiles = 1, transferredBytes = 42, conflictCount = 3)
            val cancelled = log("old-cancelled", SyncLogStatus.CANCELLED).copy(conflictCount = 8)
            val bytes = 3_000_000_000L
            listOf(log("running"), legacy, cancelled).forEach { db.syncLogDao().insert(it) }
            db.runDao().insertFiles(listOf(file("running", "one", "DOWNLOAD", "DONE", bytes),
                file("running", "two", "UPLOAD", "APPLYING", 17), file("running", "three", "SKIP", "SKIPPED", 100),
                file("old-cancelled", "decision", "CONFLICT", "REVIEW", 12)))
            repeat(2) { db.openHelper.writableDatabase.execSQL(RECONCILE_RECORDED_RUNS) }
            val active = db.syncLogDao().observeLog("running").first()!!
            assertEquals(3, active.totalFiles)
            assertEquals(1, active.successFiles)
            assertEquals(1, active.skippedFiles)
            assertEquals(bytes, active.transferredBytes)
            assertEquals(bytes + 17, active.totalBytes)
            assertEquals(1, db.syncLogDao().getLogById("old-cancelled")!!.conflictCount)
            assertEquals(legacy, db.syncLogDao().getLogById("legacy"))
        } finally { db.close() }
    }

    @Test fun rollingBackOrReplayingAFileResultNeverInflatesTheSummary() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            val row = file("run", "photo", "UPLOAD", "APPLYING", 8)
            db.syncLogDao().insert(log("run"))
            db.runDao().insertFiles(listOf(row))
            db.runDao().refreshTotals("run")
            val rollback = IllegalStateException("abort transaction")
            assertEquals(rollback.message, runCatching {
                db.withTransaction {
                    assertTrue(db.runDao().recordResult(row, "DONE", null))
                    throw rollback
                }
            }.exceptionOrNull()?.message)
            assertEquals("APPLYING", db.runDao().file("run", "photo")!!.state)
            assertEquals(0L, db.syncLogDao().getLogById("run")!!.transferredBytes)
            assertTrue(db.runDao().recordResult(row, "DONE", null))
            assertFalse(db.runDao().recordResult(row, "DONE", null))
            assertEquals(0, db.runDao().beginFile("run", "photo"))
            val result = db.syncLogDao().getLogById("run")!!
            assertEquals(1, result.successFiles)
            assertEquals(8L, result.transferredBytes)
        } finally { db.close() }
    }

    @Test fun queueingNeverChangesLastSuccessfulTime() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            val task = SyncTask(taskName = "相册", associatedUserId = "account",
                localFolderPath = "Pictures", remoteFolderPath = "photos",
                syncDirection = SyncDirection.LOCAL_TO_REMOTE, conflictStrategy = ConflictStrategy.KEEP_BOTH,
                lastSyncTime = 12L)
            db.syncTaskDao().insertTask(task)
            db.syncTaskDao().updateTaskStatus(task.taskId, "PENDING", 40L, 40L)
            assertEquals(12L, db.syncTaskDao().getTaskById(task.taskId)!!.lastSyncTime)
        } finally { db.close() }
    }
}
