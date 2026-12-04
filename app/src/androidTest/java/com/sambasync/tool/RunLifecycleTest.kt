package com.sambasync.tool

import android.content.Context
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.gson.Gson
import com.sambasync.tool.core.storage.CopyProgress
import com.sambasync.tool.core.sync.*
import com.sambasync.tool.data.local.AppDatabase
import com.sambasync.tool.data.model.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException

@RunWith(AndroidJUnit4::class)
class RunLifecycleTest {
    private class Endpoints : SyncActions {
        val files = mutableListOf<PlannedFile>()
        val submitted = mutableListOf<String>()
        val failures = mutableSetOf<String>()
        var beforeApply: suspend (PlannedFile) -> Unit = {}
        override suspend fun scope(task: SyncTask) = "verified-test-scope"
        override suspend fun plan(task: SyncTask, baseline: Map<String,String>,expectedScope: String?) = files.toList()
        override suspend fun apply(task: SyncTask, item: PlannedFile,onProgress:CopyProgress,beforeCommit:suspend()->Unit) {
            beforeApply(item)
            if (item.relativePath in failures) throw IOException("测试连接中断")
            if (item.action == "SKIP") return
            if (item.action in setOf("UPLOAD", "DOWNLOAD", "KEEP_BOTH")) {
                onProgress.startingAt(0)
                onProgress.copied(item.size)
                onProgress.verifying()
            }
            beforeCommit()
            submitted += item.relativePath
        }
    }
    private class Fixture(val db: AppDatabase, context: Context) {
        val endpoints = Endpoints()
        val coordinator = RunCoordinator(context,db,endpoints,Gson())
        val worker = RunExecutor(db,endpoints,coordinator,Gson(),context)
        val task = SyncTask(taskName = "测试相册",associatedUserId="local-fixture",localFolderPath="test",
            remoteFolderPath="qa",syncDirection=SyncDirection.LOCAL_TO_REMOTE,conflictStrategy=ConflictStrategy.KEEP_BOTH,
            deleteSyncEnabled=true, retryConfig="""{"retryCount":0}""")
        suspend fun init() {
            db.sambaUserDao().insertUser(SambaUser(userId="local-fixture",userAlias="本地夹具",serverAddress="localhost"))
            db.syncTaskDao().insertTask(task)
        }
        fun add(path:String, action:String="UPLOAD") {
            endpoints.files += PlannedFile(path,action,if(action == "DELETE_REMOTE") null else "a".repeat(64),
                if(action == "DELETE_REMOTE") "a".repeat(64) else null,9L,localSize=9L,remoteSize=9L,planScope="verified-test-scope")
        }
        suspend fun run(id:String, progress: suspend (RunTransferFrame) -> Unit = {}):RunOutcome {
            val generation=db.runDao().byRun(id)!!.generation
            return worker.execute(id,generation,"test-worker-$generation", progress)
        }
    }
    private fun check(block:suspend Fixture.()->Unit)=runBlocking {
        val ctx=InstrumentationRegistry.getInstrumentation().targetContext
        val db=Room.inMemoryDatabaseBuilder(ctx,AppDatabase::class.java).build()
        try { val f=Fixture(db,ctx); f.init(); f.block() } finally { db.close() }
    }

    private suspend fun withSwitch(key: String, value: Boolean, block: suspend () -> Unit) {
        val prefs = InstrumentationRegistry.getInstrumentation().targetContext
            .getSharedPreferences("app_settings", Context.MODE_PRIVATE)
        val existed = prefs.contains(key)
        val previous = prefs.getBoolean(key, false)
        prefs.edit().putBoolean(key, value).commit()
        try {
            block()
        } finally {
            val edit = prefs.edit()
            if (existed) edit.putBoolean(key, previous) else edit.remove(key)
            edit.commit()
        }
    }

    @Test fun progressStopsAfterUserCancellationAndTheCurrentFileIsNotCredited() = check {
        add("private/part.bin")
        val runId = coordinator.start(task)
        val seen = mutableListOf<RunTransferFrame>()
        var cancelling = false
        assertEquals(RunOutcome.CANCELLED, run(runId) { frame ->
            assertFalse("No later frame should reach the observer", cancelling)
            seen += frame
            if (frame.phase == SyncTransferPhase.TRANSFERRING) {
                assertTrue(coordinator.cancelRun(runId))
                assertTrue(coordinator.isCancelling(runId, 0, "test-worker-0"))
                cancelling = true
            }
        })
        assertTrue(cancelling)
        assertFalse(coordinator.isCancelling(runId, 0, "test-worker-0"))
        assertEquals(0L, db.syncLogDao().getLogById(runId)!!.transferredBytes)
        assertEquals("part.bin", seen.last().fileName)
    }

    @Test fun framesRestoreVerifiedRoomTotalsAndFreshBytesRestartAtZero() = check {
        add("album/a")
        add("album/b")
        val runId = coordinator.start(task)
        endpoints.beforeApply = { if (it.relativePath == "album/b") throw CancellationException("interruption") }
        assertTrue(runCatching { run(runId) }.exceptionOrNull() is CancellationException)
        endpoints.beforeApply = {}
        val frames = mutableListOf<RunTransferFrame>()
        assertEquals(RunOutcome.SUCCESS, run(runId) { frame ->
            if (frame.phase == SyncTransferPhase.VERIFYING) {
                assertEquals(1, db.syncLogDao().getLogById(runId)!!.successFiles)
                assertEquals(9L, frame.committedBytes)
            }
            frames += frame
        })
        assertEquals(0L, frames.first().copiedThisAttempt)
        assertEquals(9L, frames.first().committedBytes)
        assertEquals(1, frames.first().finishedFiles)
        assertTrue(frames.any { it.fileName == "b" && it.filePercent == 100 && it.overallPercent == 99 })
        assertEquals(9L, frames.last().copiedThisAttempt)
        assertEquals(18L, frames.last().committedBytes)
        assertEquals(2, frames.last().finishedFiles)
    }

    @Test fun liveSummaryCountsVerifiedFilesBeforeTheThirdFileFinishes() = check {
        repeat(164) { add(it.toString().padStart(3, '0')) }
        val id = coordinator.start(task)
        endpoints.beforeApply = { file ->
            if (file.relativePath == "002") throw CancellationException("interrupt third transfer")
        }
        assertTrue(runCatching { run(id) }.exceptionOrNull() is CancellationException)
        assertEquals("APPLYING", db.runDao().file(id, "002")!!.state)
        val interrupted = db.syncLogDao().getLogById(id)!!
        assertEquals(SyncLogStatus.STARTED, interrupted.status) // stopped, queued for the same generation
        assertEquals(2, interrupted.successFiles)
        assertEquals(18L, interrupted.transferredBytes)
        assertEquals(164, interrupted.totalFiles)
        assertEquals(164L * 9, interrupted.totalBytes)

        // Restart the same worker. The third file has to be reconciled, the first two stay counted once.
        var resumed = false
        endpoints.beforeApply = { file ->
            if (file.relativePath == "002") {
                resumed = file.recovery
                assertEquals(18L, db.syncLogDao().getLogById(id)!!.transferredBytes)
            }
        }
        assertEquals(RunOutcome.SUCCESS, run(id))
        assertTrue(resumed)
        assertEquals(164, endpoints.submitted.size)
        val finished = db.syncLogDao().getLogById(id)!!
        assertEquals(164, finished.successFiles)
        assertEquals(164L * 9, finished.transferredBytes)
    }

    @Test fun runningSummaryKeepsOutcomesSeparateAndCountsOnlyCommittedTransfers() = check {
        add("a-skipped", "SKIP")
        add("b-failed")
        add("c-delete", "DELETE_REMOTE")
        add("d-copy", "KEEP_BOTH")
        add("e-next")
        endpoints.failures += "b-failed"
        val id = coordinator.start(task, endpoints.files, mapOf("c-delete" to "DELETE_REMOTE"))
        var observed = false
        endpoints.beforeApply = { file ->
            if (file.relativePath == "e-next") {
                val log = db.syncLogDao().getLogById(id)!!
                assertEquals(SyncLogStatus.RUNNING, log.status)
                assertEquals(2, log.successFiles) // approved deletion and verified keep-both copy
                assertEquals(1, log.skippedFiles)
                assertEquals(1, log.failedFiles)
                assertEquals(0, log.conflictCount)
                assertEquals(27L, log.totalBytes)
                assertEquals(9L, log.transferredBytes)
                observed = true
            }
        }
        assertEquals(RunOutcome.PARTIAL, run(id))
        assertTrue(observed)
    }

    @Test fun queuedAndWaitingDecisionsReportTheCurrentReviewCountThroughCancellation() = check {
        add("a", "DELETE_REMOTE")
        add("b", "DELETE_REMOTE")
        val id = coordinator.start(task, endpoints.files)
        assertEquals(2, db.syncLogDao().getLogById(id)!!.conflictCount)
        assertEquals(RunOutcome.WAITING, run(id))
        coordinator.decide(id, "a", "SKIP")
        assertEquals(1, db.syncLogDao().getLogById(id)!!.conflictCount)
        assertTrue(coordinator.cancelRun(id))
        val cancelled = db.syncLogDao().getLogById(id)!!
        assertEquals(SyncLogStatus.CANCELLED, cancelled.status)
        assertEquals(1, cancelled.conflictCount)
        assertEquals(0, cancelled.skippedFiles) // selected, never executed
        assertEquals(0L, cancelled.transferredBytes)
    }

    @Test fun releaseControlsPauseWritesAndResumeTheSameRun() = check {
        add("photo")
        val runId = coordinator.start(task)
        withSwitch("sync_preview_only", true) {
            assertEquals(RunOutcome.WAITING, run(runId))
            assertTrue(endpoints.submitted.isEmpty())
            assertNull(db.syncTaskDao().getTaskById(task.taskId)!!.lastSuccessfulSyncAt)
        }
        withSwitch("sync_preview_only", false) {
            coordinator.resume(runId)
            assertEquals(RunOutcome.SUCCESS, run(runId))
        }
        assertEquals(listOf("photo"), endpoints.submitted)
        withSwitch("scheduled_sync_enabled", false) {
            assertNull(coordinator.scheduled(task.copy(triggerMode = TriggerMode.SCHEDULED), "disabled-schedule"))
            assertNull(db.runDao().triggered("disabled-schedule"))
        }
    }

    @Test fun pausedDeletionCanBeSkippedAndAnOldRunCannotCancelItsSuccessor() = check {
        add("old", "DELETE_REMOTE")
        val first = coordinator.start(task)
        assertEquals(RunOutcome.WAITING, run(first))
        coordinator.decide(first, "old", "DELETE_REMOTE")
        coordinator.resume(first)
        withSwitch("sync_deletions_enabled", false) {
            assertEquals(RunOutcome.WAITING, run(first))
            assertEquals("REVIEW", db.runDao().file(first, "old")!!.state)
            coordinator.decide(first, "old", "SKIP")
            coordinator.resume(first)
            assertEquals(RunOutcome.SUCCESS, run(first))
        }
        val second = coordinator.start(task)
        assertFalse(coordinator.cancelRun(first))
        assertEquals(second, coordinator.findActiveRun(task.taskId))
        assertTrue(coordinator.cancelRun(second))
        assertNull(coordinator.findActiveRun(task.taskId))
        assertEquals(SyncLogStatus.CANCELLED, db.syncLogDao().getLogById(second)!!.status)
        assertTrue(endpoints.submitted.isEmpty())
    }

    @Test fun partialRetryKeepsHistoryAndWritesOnlyFailedFiles() = check {
        repeat(10){ add("p$it") }
        endpoints.failures.addAll(listOf("p4","p8"))
        val id=coordinator.start(task)
        assertEquals(RunOutcome.PARTIAL,run(id))
        val first=db.syncLogDao().getLogById(id)!!
        assertEquals(8,first.successFiles); assertEquals(2,first.failedFiles)
        assertNull(db.syncTaskDao().getTaskById(task.taskId)!!.lastSuccessfulSyncAt)
        endpoints.failures.clear()
        val child=coordinator.retryFailed(id)
        assertEquals(RunOutcome.SUCCESS,run(child))
        val next=db.syncLogDao().getLogById(child)!!
        assertEquals(id,next.parentRunId); assertEquals(2,next.successFiles)
        assertEquals(10,endpoints.submitted.distinct().size); assertEquals(10,endpoints.submitted.size)
        assertEquals(SyncLogStatus.PARTIAL_SUCCESS,db.syncLogDao().getLogById(id)!!.status)
    }

    @Test fun idleScheduledWorkEnqueuesWithItsChargingAndIdleRequirements() = check {
        val scheduled = task.copy(triggerMode = TriggerMode.SCHEDULED,
            scheduleConfig = Gson().toJson(ScheduleConfig(ScheduleFrequency.DAILY, "03:00",
                requireCharging = true, requireIdle = true)))
        db.syncTaskDao().updateTask(scheduled)
        withSwitch("scheduled_sync_enabled", true) {
            val id = requireNotNull(coordinator.scheduled(scheduled, "alarm-" + task.taskId))
            try {
                val manager = androidx.work.WorkManager.getInstance(InstrumentationRegistry.getInstrumentation().targetContext)
                val info = manager.getWorkInfosByTag("sync-run-$id").get().single()
                assertTrue(info.constraints.requiresDeviceIdle())
                assertTrue(info.constraints.requiresCharging())
            } finally {
                coordinator.cancelRun(id)
            }
        }
    }

    @Test fun cancellationDuringRetryBackoffImmediatelyReleasesTheRunAndKeepsVerifiedFiles() = check {
        val retryTask = task.copy(retryConfig = Gson().toJson(RetryConfig(retryCount = 3)))
        db.syncTaskDao().updateTask(retryTask)
        add("a-done")
        add("b-interrupted")
        endpoints.failures += "b-interrupted"
        val id = coordinator.start(retryTask)
        assertEquals(RunOutcome.RETRY, run(id))
        assertEquals("RETRY", db.runDao().file(id, "b-interrupted")!!.state)
        assertTrue(coordinator.cancelRun(id))
        assertNull("A backed-off Worker has already exited", coordinator.findActiveRun(task.taskId))
        val cancelled = requireNotNull(db.syncLogDao().getLogById(id))
        assertEquals(SyncLogStatus.CANCELLED, cancelled.status)
        assertEquals(1, cancelled.successFiles)
        assertEquals(9L, cancelled.transferredBytes)
        assertEquals(RunOutcome.SUPERSEDED, worker.execute(id, 0, "late") {})
    }

    @Test fun cancellationAfterASystemStopDoesNotNeedTheWorkerToStartAgain() = check {
        add("interrupted")
        val id = coordinator.start(task)
        endpoints.beforeApply = { throw CancellationException("system stopped the Worker") }
        assertTrue(runCatching { run(id) }.exceptionOrNull() is CancellationException)
        assertEquals("APPLYING", requireNotNull(db.runDao().file(id, "interrupted")).state)
        assertTrue(coordinator.cancelRun(id))
        assertNull("A stopped Worker cannot acknowledge a subsequent cancel", coordinator.findActiveRun(task.taskId))
        assertEquals(SyncLogStatus.CANCELLED, requireNotNull(db.syncLogDao().getLogById(id)).status)
        assertTrue(endpoints.submitted.isEmpty())
    }

    @Test fun cancellationOfADeadProcessClaimDoesNotWaitForTheIdleJobToRunAgain() = check {
        val scheduled = task.copy(triggerMode = TriggerMode.SCHEDULED,
            scheduleConfig = Gson().toJson(ScheduleConfig(ScheduleFrequency.DAILY, "03:00", requireIdle = true)))
        db.syncTaskDao().updateTask(scheduled)
        withSwitch("scheduled_sync_enabled", true) {
            val id = requireNotNull(coordinator.scheduled(scheduled, "old-process-" + task.taskId))
            val manager = androidx.work.WorkManager.getInstance(InstrumentationRegistry.getInstrumentation().targetContext)
            val queued = manager.getWorkInfosByTag("sync-run-$id").get().single()
            assertTrue(queued.constraints.requiresDeviceIdle())
            // A dead process could not release its claim. JobScheduler still owns the same durable work request.
            db.runDao().update(requireNotNull(db.runDao().byRun(id)).copy(phase = "RUNNING", owner = queued.id.toString()))
            assertTrue(coordinator.cancelRun(id))
            assertNull("No publisher survived the process", coordinator.findActiveRun(task.taskId))
            assertEquals(SyncLogStatus.CANCELLED, requireNotNull(db.syncLogDao().getLogById(id)).status)
            assertEquals(androidx.work.WorkInfo.State.CANCELLED, requireNotNull(manager.getWorkInfoById(queued.id).get()).state)
        }
    }

    @Test fun liveWorkerAcknowledgesCancellationAtItsCommitBoundary() = check {
        add("pending")
        val id = coordinator.start(task, endpoints.files)
        val inFile = CompletableDeferred<Unit>()
        val continueFile = CompletableDeferred<Unit>()
        endpoints.beforeApply = { inFile.complete(Unit); continueFile.await() }
        coroutineScope {
            val execution = async { run(id) }
            inFile.await()
            try {
                assertTrue(coordinator.cancelRun(id))
                assertEquals("CANCELLING", requireNotNull(db.runDao().byRun(id)).phase)
            } finally {
                continueFile.complete(Unit)
            }
            assertEquals(RunOutcome.CANCELLED, execution.await())
        }
        assertNull(coordinator.findActiveRun(task.taskId))
        assertTrue(endpoints.submitted.isEmpty())
    }

    @Test fun ioRetryBudgetIsBoundedEvenWhenTheSameRunIsExecutedAgainAfterInterruption() = check {
        val retryTask = task.copy(retryConfig = Gson().toJson(RetryConfig(retryCount = 1)))
        db.syncTaskDao().updateTask(retryTask)
        add("pending")
        endpoints.failures += "pending"
        val id = coordinator.start(retryTask)
        assertEquals(RunOutcome.RETRY, run(id))
        assertEquals(RunOutcome.FAILED, run(id))
        assertEquals(1, requireNotNull(db.syncLogDao().getLogById(id)).failedFiles)
        assertNull(coordinator.findActiveRun(task.taskId))
    }

    @androidx.test.filters.SdkSuppress(minSdkVersion = 31)
    @Test fun systemRefusalToStartForegroundWorkKeepsTheRunRetryableWithoutTransferring() = check {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val network = com.sambasync.tool.core.network.NetworkHelper(context)
        try {
            org.junit.Assume.assumeTrue("A default link is needed to reach foreground promotion", network.isNetworkConnected())
            withSwitch("only_wifi_sync", false) {
                add("pending")
                val retryTask = task.copy(retryConfig = Gson().toJson(RetryConfig(retryCount = 2)))
                db.syncTaskDao().updateTask(retryTask)
                val runId = coordinator.start(retryTask, endpoints.files)
                try {
                    val direct = java.util.concurrent.Executor { it.run() }
                    val workId = java.util.UUID.randomUUID()
                    suspend fun attempt(denied: Boolean, workAttempt: Int): androidx.work.ListenableWorker.Result {
                        val params = androidx.work.WorkerParameters(workId,
                            androidx.work.workDataOf("task_id" to task.taskId, "run_id" to runId, "generation" to 0),
                            emptyList(), androidx.work.WorkerParameters.RuntimeExtras(), workAttempt, 0, direct,
                            androidx.work.impl.utils.taskexecutor.WorkManagerTaskExecutor(direct),
                            androidx.work.WorkerFactory.getDefaultWorkerFactory(),
                            { _, _, _ -> androidx.work.impl.utils.futures.SettableFuture.create<Void>().apply { set(null) } },
                            { _, _, _ -> androidx.work.impl.utils.futures.SettableFuture.create<Void>().apply {
                                if (denied) setException(android.app.ForegroundServiceStartNotAllowedException("test background restriction"))
                                else set(null)
                            } })
                        return com.sambasync.tool.worker.SyncWorker(context, params, db, coordinator, worker,
                            com.sambasync.tool.core.notification.NotificationHelper(context), network, Gson()).doWork()
                    }
                    val retry = androidx.work.ListenableWorker.Result.retry()
                    assertEquals("Previous system waits must not count as foreground refusals", retry, attempt(true, 25))
                    assertNull(requireNotNull(db.runDao().byRun(runId)).owner)
                    assertEquals("PENDING", requireNotNull(db.runDao().file(runId, "pending")).state)
                    assertTrue(requireNotNull(db.syncLogDao().getLogById(runId)).detailMessage.orEmpty().contains("后台"))
                    assertTrue(endpoints.submitted.isEmpty())
                    endpoints.failures += "pending"
                    // Successful promotion starts a fresh refusal budget; just this actual I/O failure costs an I/O retry.
                    assertEquals(retry, attempt(false, 26))
                    assertEquals(1, requireNotNull(db.runDao().byRun(runId)).ioRetries)
                    repeat(3) { assertEquals(retry, attempt(true, 27 + it)) }
                    assertTrue(attempt(true, 30) is androidx.work.ListenableWorker.Result.Success)
                    val waiting = requireNotNull(db.runDao().byRun(runId))
                    assertEquals("WAITING", waiting.phase)
                    assertEquals(1, waiting.ioRetries)
                    assertEquals(SyncLogStatus.WAITING, requireNotNull(db.syncLogDao().getLogById(runId)).status)
                    coordinator.resume(runId)
                    val resumed = requireNotNull(db.runDao().byRun(runId))
                    assertEquals(1, resumed.generation)
                    assertEquals(0, resumed.ioRetries)
                    assertEquals(0, resumed.foregroundDenials)
                    assertEquals(RunOutcome.SUPERSEDED, worker.execute(runId, 0, workId.toString()) {})
                    assertTrue(endpoints.submitted.isEmpty())
                } finally {
                    coordinator.cancelRun(runId)
                }
            }
        } finally {
            network.unregisterNetworkCallback()
        }
    }

    @Test fun competingTriggersHaveOneOwnerAndWaitingNeverDeletes() = check {
        add("old","DELETE_REMOTE")
        val ids = coroutineScope { listOf(async { coordinator.start(task) },async { coordinator.start(task) }).awaitAll() }
        assertEquals(ids[0],ids[1])
        assertEquals(RunOutcome.WAITING,run(ids[0]))
        assertTrue(endpoints.submitted.isEmpty())
        val log=db.syncLogDao().getLogById(ids[0])!!
        assertEquals(SyncLogStatus.WAITING,log.status); assertNull(log.endTime)
        coordinator.decide(log.logId,"old","SKIP")
        coordinator.resume(log.logId)
        assertEquals(RunOutcome.SUCCESS,run(log.logId))
        assertTrue(endpoints.submitted.isEmpty())
        assertEquals(1,db.syncLogDao().getLogById(log.logId)!!.skippedFiles)
        assertEquals(0L,db.syncLogDao().getLogById(log.logId)!!.totalBytes)
    }

    @Test fun emptyRunHasZeroCountsAndOnlySuccessfulCompleteRunsAdvanceBaseline() = check {
        val id=coordinator.start(task)
        assertEquals(RunOutcome.SUCCESS,run(id))
        assertEquals(0,db.syncLogDao().getLogById(id)!!.totalFiles)
        assertNotNull(db.syncTaskDao().getTaskById(task.taskId)!!.lastSuccessfulSyncAt)
        assertEquals(RunOutcome.SUPERSEDED,worker.execute(id,0,"late"){})
    }

    @Test fun removingTaskWhileWorkerIsRestartingReleasesOnlyItsCurrentRun() = check {
        val id = coordinator.start(task)
        val row = db.runDao().byRun(id)!!
        db.runDao().update(row.copy(phase = "CANCELLING", owner = "owner"))
        db.syncTaskDao().deleteTaskById(task.taskId)
        coordinator.closeStoppedRun(id, row.generation, "old-worker")
        assertNotNull(db.runDao().byRun(id))
        coordinator.closeStoppedRun(id, row.generation, "owner")
        assertNull(db.runDao().byRun(id))
        assertEquals(SyncLogStatus.CANCELLED, db.syncLogDao().getLogById(id)!!.status)
    }
}
