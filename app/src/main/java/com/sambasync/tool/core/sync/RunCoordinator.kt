package com.sambasync.tool.core.sync

import android.content.Context
import androidx.room.withTransaction
import androidx.work.*
import com.google.gson.Gson
import com.sambasync.tool.data.local.AppDatabase
import com.sambasync.tool.data.model.*
import com.sambasync.tool.data.repository.samePlanAs
import com.sambasync.tool.worker.SyncWorker
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

internal enum class AttemptDeferral { SYSTEM, IO_FAILURE, FOREGROUND_DENIED }

@Singleton
class RunCoordinator @Inject constructor(
    @ApplicationContext private val context: Context,
    private val db: AppDatabase,
    private val engine: SyncActions,
    private val gson: Gson
) {
    private val runs get() = db.runDao()
    private val work get() = WorkManager.getInstance(context)
    private val settings get() = context.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
    private data class Attempt(val runId: String, val generation: Int, val worker: String)
    // WorkManager and all publishers use the default app process. A killed process leaves only the Room claim.
    private val executing = ConcurrentHashMap<Attempt, AtomicBoolean>()

    internal suspend fun whileExecuting(id: String, generation: Int, worker: String,
        block: suspend (cancellationRequested: () -> Boolean) -> RunOutcome): RunOutcome {
        val key = Attempt(id, generation, worker)
        val cancelling = AtomicBoolean(false)
        if (executing.putIfAbsent(key, cancelling) != null) return RunOutcome.SUPERSEDED
        try { return block(cancelling::get) } finally { executing.remove(key, cancelling) }
    }

    private fun publisher(active: ActiveRun) = active.owner?.let { executing[Attempt(active.runId, active.generation, it)] }

    internal fun isCancelling(runId: String, generation: Int, worker: String): Boolean =
        executing[Attempt(runId, generation, worker)]?.get() == true

    suspend fun preview(task: SyncTask): List<PlannedFile> {
        val scope = engine.scope(task)
        return engine.plan(task, baseline(task.taskId, scope), scope)
    }

    internal suspend fun baseline(taskId: String, scope: String): Map<String, String> =
        runs.baseline(taskId, scope).associate { it.relativePath to it.sha256 }

    fun observePlan(runId: String): Flow<List<RunFile>> = runs.observe(runId)
    fun observeActiveRun(runId: String): Flow<ActiveRun?> = runs.observeRun(runId)
    fun observePlanPage(runId: String, limit: Int, offset: Int) = runs.observePage(runId, limit.coerceIn(1, 500), offset.coerceAtLeast(0))
    fun observeFileListPage(runId: String, limit: Int, offset: Int) = runs.observeListPage(runId, limit, offset)
    suspend fun file(runId: String, path: String) = runs.file(runId, path)
    suspend fun firstReview(runId: String) = runs.firstReviewWithPosition(runId)
    fun observePlanCount(runId: String) = runs.observeCount(runId)
    fun observeReviewCount(runId: String) = runs.observeReviewCount(runId)
    fun observeRuns(taskId: String): Flow<List<SyncLog>> = db.syncLogDao().getLogsByTaskId(taskId)
    suspend fun findActiveRun(taskId: String): String? = runs.active(taskId)?.runId

    suspend fun start(task: SyncTask, preview: List<PlannedFile>? = null, decisions: Map<String, String> = emptyMap(),
                      requestKey: String? = null): String =
        registerRun(task, preview, decisions, "MANUAL", requestKey, null)

    suspend fun scheduled(task: SyncTask, key: String): String? {
        if (!task.isEnabled || task.triggerMode != TriggerMode.SCHEDULED || !settings.getBoolean("scheduled_sync_enabled", true)) return null
        return registerRun(task, null, emptyMap(), "SCHEDULED", key, null)
    }

    internal suspend fun handoffLegacyWorker(task: SyncTask, workId: UUID, tags: Set<String>) {
        if (!task.isEnabled) return
        val key = "legacy-worker:$workId"
        if (ScheduleManager.WORK_TAG_PREFIX + task.taskId in tags) scheduled(task, key)
        else start(task, requestKey = key)
    }

    suspend fun retryFailed(runId: String): String {
        val log = requireNotNull(db.syncLogDao().getLogById(runId)) { "找不到运行记录" }
        val task = requireNotNull(db.syncTaskDao().getTaskById(log.taskId)) { "任务已移除" }
        val failed = runs.failed(runId)
        require(failed.isNotEmpty()) { "没有可重试的失败文件" }
        return registerRun(task, failed.map { gson.fromJson(it.payload, PlannedFile::class.java).copy(recovery = true) },
            emptyMap(), "RETRY", null, runId)
    }

    private suspend fun registerRun(
        requested: SyncTask, preview: List<PlannedFile>?, decisions: Map<String, String>,
        source: String, triggerKey: String?, parentId: String?
    ): String {
        if (triggerKey != null) runs.triggered(triggerKey)?.let { id ->
            runs.byRun(id)?.takeIf { it.phase == "QUEUED" }?.let { enqueue(it) }
            return id
        }
        val scope = if (preview != null) engine.scope(requested) else null
        if (preview != null) require(preview.all { it.planScope == scope }) { "连接或任务设置已改变，请重新预览" }
        if (preview != null && preview.isEmpty() && scope != null) {
            require(engine.plan(requested, baseline(requested.taskId, scope), scope).isEmpty()) { "目录内容已改变，请重新预览" }
        }
        val id = db.withTransaction {
            if (triggerKey != null) runs.triggered(triggerKey)?.let { return@withTransaction it }
            val task = requireNotNull(db.syncTaskDao().getTaskById(requested.taskId)) { "请先保存任务" }
            require(task.isEnabled && task.samePlanAs(requested)) { "任务已停用或修改，请重新预览" }
            runs.active(task.taskId)?.let { active ->
                if (active.revision == task.configRevision) {
                    if (triggerKey != null) runs.remember(ScheduledTrigger(triggerKey, active.runId))
                    return@withTransaction active.runId
                }
                require(active.phase != "RUNNING" && active.phase != "CANCELLING") { "旧运行正在结束，请稍后再执行" }
                cancelRecord(active, "任务设置已变更")
            }
            val now = System.currentTimeMillis()
            val runId = UUID.randomUUID().toString()
            db.syncLogDao().insert(SyncLog(runId, task.taskId, task.taskName, task.associatedUserId,
                db.sambaUserDao().getUserById(task.associatedUserId)?.userAlias.orEmpty(), task.syncDirection.name,
                now, null, null, SyncLogStatus.STARTED, 0, 0, 0, 0, 0, 0, "已排队", null,
                parentRunId = parentId, triggerKey = triggerKey, triggerSource = source))
            val active = ActiveRun(task.taskId, runId, task.configRevision, scope = scope, prepared = preview != null)
            runs.insert(active)
            if (triggerKey != null) runs.remember(ScheduledTrigger(triggerKey, runId))
            if (preview != null) {
                val rows = preview.map { item ->
                    val row = toRow(runId, item)
                    decisions[item.relativePath]?.let { choice -> choose(task, row, choice) } ?: row
                }
                rows.chunked(256).forEach { runs.insertFiles(it) }
                runs.refreshTotals(runId)
            }
            db.syncTaskDao().updateTaskStatus(task.taskId, SyncStatus.PENDING.name, now, now)
            runId
        }
        runs.byRun(id)?.takeIf { it.phase == "QUEUED" }?.let { enqueue(it) }
        return id
    }

    internal fun toRow(id: String, plan: PlannedFile): RunFile = RunFile(id, plan.relativePath, plan.action,
        plan.action, if (plan.action in reviewActions) "REVIEW" else "PENDING", plan.localHash, plan.remoteHash,
        plan.size, plan.targetPath, plan.localSize, plan.remoteSize, plan.localModifiedAt, plan.remoteModifiedAt, gson.toJson(plan))

    private fun choose(task: SyncTask, row: RunFile, action: String): RunFile {
        require(row.state == "REVIEW") { "此项无需决定，或已被处理" }
        val original = gson.fromJson(row.payload, PlannedFile::class.java)
        require(original.allowedActions?.contains(action) != false) { "该目录不支持此操作，请选择清单中的可用方式" }
        val allowed = when (action) {
            "SKIP" -> true
            "DELETE_LOCAL", "DELETE_REMOTE" -> row.originalAction == action && task.deleteSyncEnabled
            "UPLOAD" -> row.localHash != null && task.syncDirection != SyncDirection.REMOTE_TO_LOCAL && row.originalAction !in deleteActions
            "DOWNLOAD" -> row.remoteHash != null && task.syncDirection != SyncDirection.LOCAL_TO_REMOTE && row.originalAction !in deleteActions
            "KEEP_BOTH" -> row.originalAction !in deleteActions && (row.localHash != null || row.remoteHash != null)
            else -> false
        }
        require(allowed) { "此操作不符合任务方向或当前文件状态" }
        val target = if (action == "KEEP_BOTH") original.targetPath else original.relativePath
        val size = when (action) {
            "UPLOAD" -> original.localSize
            "DOWNLOAD" -> original.remoteSize
            "KEEP_BOTH" -> if (task.syncDirection == SyncDirection.REMOTE_TO_LOCAL || original.localHash == null) original.remoteSize else original.localSize
            else -> original.size
        } ?: original.size
        val plan = original.copy(action = action, targetPath = target, size = size, deletionApproved = action in deleteActions)
        return row.copy(action = action, targetPath = target, size = size, state = "PENDING", error = null, payload = gson.toJson(plan))
    }

    suspend fun decide(runId: String, relativePath: String, action: String) = db.withTransaction {
        val active = requireNotNull(runs.byRun(runId)) { "运行已经结束" }
        require(active.phase == "WAITING") { "请等待当前扫描完成" }
        val task = requireNotNull(db.syncTaskDao().getTaskById(active.taskId))
        require(task.isEnabled && task.configRevision == active.revision) { "请使用新配置重新预览" }
        val file = requireNotNull(runs.file(runId, relativePath)) { "文件已变化，请刷新" }
        val chosen = choose(task, file, action)
        runs.update(chosen)
        runs.countDecision(runId, file.action, file.size, chosen.action, chosen.size)
    }

    suspend fun resume(runId: String) {
        val active = db.withTransaction {
            val previous = requireNotNull(runs.byRun(runId)) { "运行已结束" }
            require(runs.pendingReview(runId) == 0) { "请先处理清单中的待确认文件" }
            if (previous.phase != "WAITING") return@withTransaction previous
            val next = previous.copy(generation = previous.generation + 1, owner = null, phase = "QUEUED",
                ioRetries = 0, foregroundDenials = 0)
            runs.update(next)
            val log = requireNotNull(db.syncLogDao().getLogById(runId))
            db.syncLogDao().update(log.copy(status = SyncLogStatus.STARTED, detailMessage = "已排队", errorMessage = null))
            next
        }
        if (active.phase == "QUEUED") enqueue(active)
    }

    suspend fun cancelTask(taskId: String) {
        requestCancellation(taskId, null)
    }

    suspend fun cancelRun(runId: String): Boolean {
        val active = runs.byRun(runId) ?: return false
        return requestCancellation(active.taskId, runId)
    }

    internal suspend fun closeStoppedRun(runId: String, generation: Int, workerId: String? = null): Boolean {
        val candidate = runs.byRun(runId) ?: return false
        return TaskPublicationFence.protect(candidate.taskId) {
            db.withTransaction {
                val row = runs.byRun(runId) ?: return@withTransaction false
                if (row.generation != generation || (row.owner != null && row.owner != workerId)) return@withTransaction false
                val task = db.syncTaskDao().getTaskById(row.taskId)
                val reason = when {
                    task == null -> "任务已移除"
                    !task.isEnabled -> "任务已停用"
                    row.phase == "CANCELLING" -> "已取消"
                    db.syncLogDao().getLogById(runId)?.triggerSource == "SCHEDULED" &&
                        (task.triggerMode != TriggerMode.SCHEDULED || !settings.getBoolean("scheduled_sync_enabled", true)) -> "定时执行已关闭"
                    else -> return@withTransaction false
                }
                cancelRecord(row, "$reason，已核实的提交详见文件明细")
                true
            }
        }
    }

    /** The attempt is no longer doing I/O. Leave the same generation cancellable during backoff. */
    internal suspend fun deferAttempt(runId: String, generation: Int, workerId: String, message: String,
        reason: AttemptDeferral = AttemptDeferral.SYSTEM): RunOutcome = db.withTransaction {
        val row = runs.byRun(runId) ?: return@withTransaction RunOutcome.SUPERSEDED
        if (row.generation != generation || row.phase == "WAITING" || (row.owner != null && row.owner != workerId) ||
            (reason == AttemptDeferral.IO_FAILURE && row.owner != workerId))
            return@withTransaction RunOutcome.SUPERSEDED
        if (row.phase == "CANCELLING") {
            cancelRecord(row, "已取消，已核实的提交详见文件明细")
            return@withTransaction RunOutcome.CANCELLED
        }
        val log = requireNotNull(db.syncLogDao().getLogById(runId))
        val denials = row.foregroundDenials + if (reason == AttemptDeferral.FOREGROUND_DENIED) 1 else 0
        val needsUser = reason == AttemptDeferral.FOREGROUND_DENIED && denials > MAX_FOREGROUND_RETRIES
        runs.update(row.copy(owner = null, phase = if (needsUser) "WAITING" else "QUEUED",
            ioRetries = row.ioRetries + if (reason == AttemptDeferral.IO_FAILURE) 1 else 0, foregroundDenials = denials))
        db.syncLogDao().update(log.copy(status = if (needsUser) SyncLogStatus.WAITING else SyncLogStatus.STARTED,
            detailMessage = if (needsUser) "系统持续限制后台运行，请返回应用后继续" else message))
        db.syncTaskDao().finishRun(row.taskId,
            (if (needsUser) SyncStatus.WAITING_FOR_CONFLICT_RESOLUTION else SyncStatus.PENDING).name, false, System.currentTimeMillis())
        if (needsUser) RunOutcome.WAITING else RunOutcome.RETRY
    }

    private suspend fun requestCancellation(taskId: String, expectedRunId: String?): Boolean {
        val cancelled = TaskPublicationFence.protect(taskId) {
            db.withTransaction {
                val active = runs.active(taskId) ?: return@withTransaction null
                if (expectedRunId != null && active.runId != expectedRunId) return@withTransaction null
                val publisher = publisher(active)
                val running = active.phase in setOf("RUNNING", "CANCELLING") && publisher != null
                if (running) {
                    if (active.phase != "CANCELLING") {
                        runs.update(active.copy(phase = "CANCELLING"))
                        db.syncLogDao().getLogById(active.runId)?.let { log ->
                            db.syncLogDao().update(log.copy(detailMessage = "正在取消，等待当前文件提交结束"))
                        }
                    }
                    // Silence new telemetry immediately. The publication fence still owns cancellation/receipts.
                    publisher?.set(true)
                } else cancelRecord(active, "已取消，已核实的提交详见文件明细")
                active.runId to !running
            }
        } ?: return false
        val (runId, closed) = cancelled
        if (closed) {
            work.cancelAllWorkByTag("sync-run-$runId").await()
        }
        return true
    }

    private suspend fun cancelRecord(active: ActiveRun, reason: String) {
        val totals = runs.totals(active.runId)
        db.syncLogDao().getLogById(active.runId)?.let { old ->
            val now = System.currentTimeMillis()
            db.syncLogDao().update(old.copy(status = SyncLogStatus.CANCELLED, endTime = now, duration = now-old.startTime,
                detailMessage = reason, successFiles = totals.succeeded, failedFiles = totals.failed, skippedFiles = totals.skipped,
                conflictCount = totals.review, totalFiles = totals.total, totalBytes = totals.totalBytes, transferredBytes = totals.bytes))
        }
        db.syncTaskDao().finishRun(active.taskId, SyncStatus.CANCELLED.name, false, System.currentTimeMillis())
        runs.release(active.runId)
    }

    suspend fun recover() {
        for (row in runs.activeRuns()) {
            if (row.phase == "WAITING") {
                closeStoppedRun(row.runId, row.generation)
                continue
            }
            val oldWork = withContext(Dispatchers.IO) {
                work.getWorkInfosForUniqueWork(workName(row)).get()
            }
            if (oldWork.any { !it.state.isFinished }) continue
            val active = db.withTransaction {
                val current = runs.byRun(row.runId) ?: return@withTransaction null
                if (current != row || publisher(current) != null) return@withTransaction null
                if (current.phase == "CANCELLING" || db.syncTaskDao().getTaskById(current.taskId) == null) {
                    cancelRecord(current, "已取消，已提交的文件详见明细")
                    return@withTransaction null
                }
                if (current.owner == null && oldWork.isEmpty()) return@withTransaction current
                current.copy(owner = null, phase = "QUEUED", generation = current.generation + 1,
                    ioRetries = 0, foregroundDenials = 0).also { runs.update(it) }
            }
            if (active != null) enqueue(active)
        }
    }

    private fun workName(active: ActiveRun) = "run-${active.runId}-${active.generation}"

    private suspend fun enqueue(active: ActiveRun) {
        val task = db.syncTaskDao().getTaskById(active.taskId) ?: return
        val log = db.syncLogDao().getLogById(active.runId) ?: return
        val calendar = if (log.triggerSource == "SCHEDULED") task.scheduleConfig?.let { gson.fromJson(it, ScheduleConfig::class.java) } else null
        // WorkManager maps CONNECTED to a validated Internet connection. A selected LAN share
        // can be reachable without that validation. SyncWorker checks the live link/Wi-Fi rule.
        val constraints = Constraints.Builder()
            .setRequiresCharging(calendar?.requireCharging == true).setRequiresDeviceIdle(calendar?.requireIdle == true).build()
        val retry = task.retryConfig?.let { runCatching { gson.fromJson(it, RetryConfig::class.java) }.getOrNull() }
        val request = OneTimeWorkRequestBuilder<SyncWorker>()
            .setInputData(workDataOf(SyncWorker.KEY_TASK_ID to task.taskId, SyncWorker.KEY_RUN_ID to active.runId,
                SyncWorker.KEY_GENERATION to active.generation))
            .setConstraints(constraints).apply {
                // JobScheduler rejects an explicit backoff policy on an idle-mode job.
                if (!constraints.requiresDeviceIdle()) setBackoffCriteria(BackoffPolicy.EXPONENTIAL,
                    (retry?.retryInterval ?: 30_000L).coerceIn(10_000L, 18_000_000L), TimeUnit.MILLISECONDS)
            }
            .addTag("sync-run-${active.runId}").addTag(SyncWorker.WORK_NAME_PREFIX + task.taskId).build()
        work.enqueueUniqueWork(workName(active), ExistingWorkPolicy.KEEP, request).await()
    }

    companion object {
        private const val MAX_FOREGROUND_RETRIES = 3
        internal val deleteActions = setOf("DELETE_REMOTE", "DELETE_LOCAL")
        private val reviewActions = deleteActions + "CONFLICT"
    }
}
