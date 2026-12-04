package com.sambasync.tool.core.sync

import android.content.Context
import androidx.room.withTransaction
import com.google.gson.Gson
import com.sambasync.tool.core.storage.ReviewRequiredException
import com.sambasync.tool.data.local.AppDatabase
import com.sambasync.tool.data.model.*
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

enum class RunOutcome { SUCCESS, PARTIAL, FAILED, WAITING, RETRY, CANCELLED, SUPERSEDED }

/** File state is recorded before publication, so recovery can distinguish a new write from reconciliation. */
@Singleton
class RunExecutor @Inject constructor(
    private val db: AppDatabase, private val engine: SyncActions, private val coordinator: RunCoordinator,
    private val gson: Gson, @ApplicationContext context: Context
) {
    private val runs get() = db.runDao()
    private val settings = context.getSharedPreferences("app_settings", Context.MODE_PRIVATE)

    suspend fun execute(id: String, generation: Int, worker: String,
        progress: suspend (RunTransferFrame) -> Unit): RunOutcome = coordinator.whileExecuting(id, generation, worker) { cancelling ->
        // Register in this process before claiming Room; stay registered through publication, accounting and cleanup.
        try {
            executeAttempt(id, generation, worker) { frame ->
                currentCoroutineContext().ensureActive()
                if (!cancelling()) progress(frame)
            }
        } catch (stopped: CancellationException) {
            withContext(NonCancellable) {
                coordinator.deferAttempt(id, generation, worker, "后台工作已中断，等待系统继续")
            }
            throw stopped
        }
    }

    private suspend fun executeAttempt(id: String, generation: Int, worker: String,
        progress: suspend (RunTransferFrame) -> Unit): RunOutcome {
        val active = db.withTransaction {
            val row = runs.byRun(id) ?: return@withTransaction null
            if (row.generation != generation || row.phase == "WAITING" || (row.owner != null && row.owner != worker)) return@withTransaction null
            val claimed = row.copy(phase = if (row.phase == "CANCELLING") row.phase else "RUNNING", owner = worker)
            runs.update(claimed)
            if (row.prepared) runs.refreshTotals(id)
            claimed
        } ?: return RunOutcome.SUPERSEDED
        return try {
            val task = currentTask(active)
            val limit = task.retryConfig?.let { runCatching { gson.fromJson(it, RetryConfig::class.java).retryCount }.getOrNull() } ?: 3
            updateStage(active, "正在扫描和比较")
            var initial = if (active.prepared) restoredFrame(id) else RunTransferFrame()
            progress(initial)
            val scope = engine.scope(task)
            if (active.scope != null && scope != active.scope) throw Changed()
            if (!active.prepared) {
                val plan = engine.plan(task, coordinator.baseline(task.taskId, scope), scope)
                db.withTransaction {
                    checkOwner(active)
                    plan.chunked(256).forEach { group -> runs.insertFiles(group.map { coordinator.toRow(id, it) }) }
                    runs.update(active.copy(scope = scope, prepared = true))
                    runs.refreshTotals(id)
                }
                initial = restoredFrame(id)
                progress(initial)
            }
            if (runs.pendingReview(id) > 0) return finish(active, RunOutcome.WAITING, "请核对冲突和删除清单")
            if (settings.getBoolean("sync_preview_only", false)) return finish(active, RunOutcome.WAITING, "只扫描与预览已开启")
            updateStage(active, "正在传输与核验")
            val tracker = RunTransferTracker(initial, progress)
            val total = initial.totalFiles
            var offset = 0
            while (offset < total) {
                val files = runs.page(id, 128, offset)
                if (files.isEmpty()) break
                for (file in files) {
                    currentCoroutineContext().ensureActive()
                    if (file.state in setOf("PENDING", "APPLYING", "RETRY")) {
                        process(active, task, file, active.ioRetries < limit.coerceIn(0, 20), tracker)
                    }
                    offset++
                }
            }
            val totals = runs.totals(id)
            if (totals.review != 0) return finish(active, RunOutcome.WAITING, "文件已变化，请重新核对")
            if (runs.pendingRetry(id) > 0) {
                return coordinator.deferAttempt(id, generation, worker, "连接暂时中断，等待重试未完成文件", AttemptDeferral.IO_FAILURE)
            }
            val outcome = when {
                totals.failed == 0 -> RunOutcome.SUCCESS
                totals.succeeded > 0 -> RunOutcome.PARTIAL
                else -> RunOutcome.FAILED
            }
            finish(active, outcome, when (outcome) {
                RunOutcome.SUCCESS -> if (total == 0) "扫描完成，没有变更" else "同步完成"
                RunOutcome.PARTIAL -> "部分文件未完成，可只重试失败项"
                else -> "文件传输失败，请查看明细"
            })
        } catch (e: CancellationException) {
            throw e
        } catch (_: UserCancelled) {
            finish(active, RunOutcome.CANCELLED, "已取消")
        } catch (_: Changed) {
            finish(active, RunOutcome.FAILED, "任务配置或端点已改变，请重新预览")
        } catch (_: SecurityException) {
            finish(active, RunOutcome.WAITING, "需要恢复账号或目录授权")
        } catch (e: ReviewRequiredException) {
            finish(active, RunOutcome.WAITING, e.message ?: "需要核对文件或授权")
        } catch (e: IOException) {
            val retry = db.syncTaskDao().getTaskById(active.taskId)?.retryConfig?.let {
                runCatching { gson.fromJson(it, RetryConfig::class.java).retryCount }.getOrNull() } ?: 3
            if (active.ioRetries < retry.coerceIn(0, 20))
                coordinator.deferAttempt(id, generation, worker, "连接暂时中断，等待重试", AttemptDeferral.IO_FAILURE)
            else finish(active, RunOutcome.FAILED, "连接或扫描失败，重试次数已用尽")
        } catch (e: Exception) {
            finish(active, RunOutcome.FAILED, e.message ?: "无法完成同步")
        }
    }

    private suspend fun restoredFrame(id: String): RunTransferFrame {
        val log = requireNotNull(db.syncLogDao().getLogById(id))
        return RunTransferFrame(committedBytes = log.transferredBytes, totalBytes = log.totalBytes,
            finishedFiles = log.successFiles + log.failedFiles + log.skippedFiles, totalFiles = log.totalFiles)
    }

    private suspend fun process(active: ActiveRun, task: SyncTask, file: RunFile, retry: Boolean, tracker: RunTransferTracker) {
        val original = gson.fromJson(file.payload, PlannedFile::class.java)
        val item = original.copy(recovery = original.recovery || file.state == "APPLYING" || file.state == "RETRY")
        currentTask(active)
        if (file.action in RunCoordinator.deleteActions && !settings.getBoolean("sync_deletions_enabled", true)) {
            db.withTransaction {
                checkOwner(active)
                runs.update(file.copy(state = "REVIEW", error = "传播删除已暂停，可以跳过此项"))
                runs.refreshTotals(active.runId)
            }
            throw ReviewRequiredException("传播删除已暂停，可以跳过此项")
        }
        val applying = db.withTransaction { checkOwner(active); runs.beginFile(active.runId, file.relativePath) }
        if (applying == 0) return
        tracker.beginFile(file.relativePath, file.action, file.size)
        suspend fun settle(state: String, error: String? = null) {
            val recorded = record(active, task, file, state, error)
            tracker.endFile(state.takeIf { recorded })
        }
        try {
            engine.apply(task, item, tracker) {
                currentTask(active)
                if (settings.getBoolean("sync_preview_only", false) ||
                    (file.action in RunCoordinator.deleteActions && !settings.getBoolean("sync_deletions_enabled", true))) {
                    throw ReviewRequiredException("写入已暂停")
                }
            }
        } catch (e: CancellationException) { throw e }
          catch (e: UserCancelled) { throw e }
          catch (e: Changed) { throw e }
          catch (e: SecurityException) { throw e }
          catch (e: ReviewRequiredException) {
            // Refresh observations before offering a new decision. An approval for the old bytes cannot be reused.
            val refreshed = coordinator.preview(task).firstOrNull { it.relativePath == file.relativePath }
            val review = refreshed?.let { coordinator.toRow(active.runId, it) } ?: coordinator.toRow(active.runId, original.copy(action = "SKIP"))
            db.withTransaction {
                checkOwner(active)
                runs.update(review.copy(state = "REVIEW", error = e.message))
                runs.refreshTotals(active.runId)
            }
            throw e
        } catch (e: IOException) {
            if (retry) {
                db.withTransaction {
                    checkOwner(active)
                    runs.finishApplying(active.runId, file.relativePath, "RETRY", "连接中断，等待重试")
                }
                tracker.endFile(null)
            } else settle("FAILED", e.message ?: "重试后仍未能核验传输结果")
            return
        } catch (e: Exception) {
            settle("FAILED", e.message ?: "未能核验传输结果")
            return
        }
        settle(if (file.action == "SKIP") "SKIPPED" else "DONE")
    }

    private suspend fun record(active: ActiveRun, task: SyncTask, file: RunFile, state: String, error: String?): Boolean =
        db.withTransaction {
            val current = runs.byRun(active.runId)
            if (current == null || current.owner != active.owner || current.generation != active.generation) throw Changed()
            if (!runs.recordResult(file, state, error)) return@withTransaction false
            val operation = when (file.action) {
                "DELETE_LOCAL" -> SyncOperationType.DELETE_LOCAL
                "DELETE_REMOTE" -> SyncOperationType.DELETE_REMOTE
                "SKIP" -> SyncOperationType.SKIP
                "DOWNLOAD" -> SyncOperationType.DOWNLOAD
                "KEEP_BOTH" -> if (task.syncDirection == SyncDirection.REMOTE_TO_LOCAL || file.localHash == null) SyncOperationType.DOWNLOAD else SyncOperationType.UPLOAD
                else -> SyncOperationType.UPLOAD
            }
            val now = System.currentTimeMillis()
            db.syncFileDetailDao().insert(SyncFileDetail(
                detailId = "${active.runId}/${file.relativePath}", syncLogId = active.runId, taskId = task.taskId,
                fileName = file.relativePath.substringAfterLast('/'), relativePath = file.relativePath, fullPath = file.targetPath,
                fileSize = file.size, operationType = operation, syncDirection = task.syncDirection.name,
                result = when(state) { "DONE" -> SyncFileResult.SUCCESS; "SKIPPED" -> SyncFileResult.SKIPPED; else -> SyncFileResult.FAILED },
                startTime = now, endTime = now, errorMessage = error, conflictResolution = file.action.takeIf { file.originalAction != it }))
            true
        }

    private suspend fun currentTask(active: ActiveRun): SyncTask {
        checkOwner(active)
        val task = db.syncTaskDao().getTaskById(active.taskId) ?: throw UserCancelled()
        if (!task.isEnabled) throw UserCancelled()
        if (task.configRevision != active.revision) throw Changed()
        if ((!settings.getBoolean("scheduled_sync_enabled", true) || task.triggerMode != TriggerMode.SCHEDULED) &&
            db.syncLogDao().getLogById(active.runId)?.triggerSource == "SCHEDULED") throw UserCancelled()
        if (db.sambaUserDao().getUserById(task.associatedUserId)?.isEnabled != true) throw SecurityException()
        return task
    }

    private suspend fun checkOwner(active: ActiveRun) {
        val actual = runs.byRun(active.runId) ?: throw UserCancelled()
        if (actual.phase == "CANCELLING") throw UserCancelled()
        if (actual.generation != active.generation || actual.owner != active.owner) throw Changed()
    }

    private suspend fun updateStage(active: ActiveRun, message: String) = db.withTransaction {
        checkOwner(active)
        val log = requireNotNull(db.syncLogDao().getLogById(active.runId))
        db.syncLogDao().update(log.copy(status = SyncLogStatus.RUNNING, detailMessage = message))
        db.syncTaskDao().finishRun(active.taskId, SyncStatus.RUNNING.name, false, System.currentTimeMillis())
    }

    private suspend fun finish(active: ActiveRun, requested: RunOutcome, message: String): RunOutcome = db.withTransaction {
        val current = runs.byRun(active.runId) ?: return@withTransaction RunOutcome.SUPERSEDED
        if (current.owner != active.owner || current.generation != active.generation) return@withTransaction RunOutcome.SUPERSEDED
        val log = requireNotNull(db.syncLogDao().getLogById(active.runId))
        val totals = runs.totals(active.runId)
        val outcome = when {
            current.phase == "CANCELLING" -> RunOutcome.CANCELLED
            requested == RunOutcome.FAILED && totals.succeeded > 0 -> RunOutcome.PARTIAL
            else -> requested
        }
        val status = when(outcome) {
            RunOutcome.SUCCESS -> SyncLogStatus.SUCCESS
            RunOutcome.WAITING -> SyncLogStatus.WAITING
            RunOutcome.PARTIAL -> SyncLogStatus.PARTIAL_SUCCESS
            RunOutcome.CANCELLED -> SyncLogStatus.CANCELLED
            else -> SyncLogStatus.FAILED
        }
        val now = System.currentTimeMillis()
        val waiting = status == SyncLogStatus.WAITING
        val whole = status == SyncLogStatus.SUCCESS && log.parentRunId == null && current.prepared &&
            db.syncTaskDao().getTaskById(active.taskId)?.configRevision == current.revision
        if (whole) {
            val scope = requireNotNull(current.scope)
            runs.clearBaseline(active.taskId)
            var offset = 0
            while (offset < totals.total) {
                val rows = runs.page(active.runId, 256, offset)
                if (rows.isEmpty()) break
                runs.verify(rows.mapNotNull { f ->
                    val hash = when(f.action) {
                        "UPLOAD" -> f.localHash
                        "DOWNLOAD" -> f.remoteHash
                        "SKIP" -> f.localHash?.takeIf { it == f.remoteHash }
                        else -> null
                    }
                    hash?.takeIf { it.length == 64 }?.let { VerifiedFile(active.taskId, scope, f.relativePath, it) }
                })
                offset += rows.size
            }
        }
        db.syncLogDao().update(log.copy(status = status, endTime = now.takeUnless { waiting },
            duration = (now - log.startTime).takeUnless { waiting }, detailMessage = message,
            errorMessage = message.takeIf { status == SyncLogStatus.FAILED || status == SyncLogStatus.PARTIAL_SUCCESS },
            totalFiles = totals.total, successFiles = totals.succeeded, failedFiles = totals.failed,
            skippedFiles = totals.skipped, conflictCount = totals.review, totalBytes = totals.totalBytes, transferredBytes = totals.bytes))
        val taskStatus = if (waiting) SyncStatus.WAITING_FOR_CONFLICT_RESOLUTION.name else status.name
        db.syncTaskDao().finishRun(active.taskId, taskStatus, whole, now)
        if (waiting) runs.update(current.copy(phase = "WAITING", owner = null)) else runs.release(active.runId)
        outcome
    }

    private class UserCancelled : Exception()
    private class Changed : Exception()
}
