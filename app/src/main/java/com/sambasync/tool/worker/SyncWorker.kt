package com.sambasync.tool.worker

import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.SystemClock
import androidx.hilt.work.HiltWorker
import androidx.work.*
import com.google.gson.Gson
import com.sambasync.tool.core.network.NetworkHelper
import com.sambasync.tool.core.notification.NotificationHelper
import com.sambasync.tool.core.sync.*
import com.sambasync.tool.data.local.AppDatabase
import com.sambasync.tool.data.model.*
import com.sambasync.tool.ui.common.notificationText
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import java.util.concurrent.atomic.AtomicReference

@HiltWorker
class SyncWorker @AssistedInject constructor(
    @Assisted context: Context, @Assisted params: WorkerParameters,
    private val db: AppDatabase, private val coordinator: RunCoordinator, private val executor: RunExecutor,
    private val notifications: NotificationHelper, private val network: NetworkHelper, private val gson: Gson
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val taskId = inputData.getString(KEY_TASK_ID) ?: return Result.failure()
        val runId = inputData.getString(KEY_RUN_ID)
        val generation = inputData.getInt(KEY_GENERATION, 0)
        val task = db.syncTaskDao().getTaskById(taskId)
        if (task == null) {
            if (runId != null) coordinator.closeStoppedRun(runId, generation, id.toString())
            return Result.success()
        }
        if (runId == null) {
            // A request queued by v7 has no approved plan or trustworthy progress.
            coordinator.handoffLegacyWorker(task, id, tags)
            return Result.success()
        }
        val active = db.runDao().byRun(runId) ?: return Result.success()
        val owner = id.toString()
        if (active.generation != generation || active.phase == "WAITING" || (active.owner != null && active.owner != owner))
            return Result.success()
        val log = db.syncLogDao().getLogById(runId) ?: return Result.failure()
        val prefs = applicationContext.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
        if ((active.phase == "CANCELLING" || !task.isEnabled || log.triggerSource == "SCHEDULED") &&
            coordinator.closeStoppedRun(runId, generation, owner)) return Result.success()
        val calendar = if (log.triggerSource == "SCHEDULED") task.scheduleConfig?.let { gson.fromJson(it, ScheduleConfig::class.java) } else null
        val wifi = prefs.getBoolean("only_wifi_sync", true) || calendar?.requireWiFi == true
        val link = network.getCurrentNetworkState()
        if (!link.isConnected || (wifi && !link.isWifi)) {
            val pending = coordinator.deferAttempt(runId, generation, owner, if (wifi) "等待 Wi-Fi" else "等待网络")
            return if (pending == RunOutcome.RETRY) Result.retry() else Result.success()
        }
        suspend fun foreground(percent: Int, message: String) {
            val notification = notifications.runNotification(runId, task.taskName, message, percent)
            val nid = runId.hashCode()
            try {
                setForeground(if (Build.VERSION.SDK_INT >= 29) ForegroundInfo(nid, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
                    else ForegroundInfo(nid, notification))
            } catch (denied: IllegalStateException) {
                if (Build.VERSION.SDK_INT >= 31 && denied is android.app.ForegroundServiceStartNotAllowedException)
                    throw ForegroundDenied().apply { initCause(denied) }
                throw denied
            }
        }
        val result = try {
            foreground(-1, "正在准备同步")
            if (active.foregroundDenials > 0) db.runDao().foregroundAcquired(runId, generation, owner)
            coroutineScope {
                // The copy loop only swaps an in-memory reference. UI and notification writes are sampled
                // independently, so a blocked SMB write can still decay to 0 B/s.
                val latest = AtomicReference(RunTransferFrame())
                val meter = TransferSpeedMeter()
                var lastPublished = LiveSyncProgress(latest.get(), null)
                var lastAt = SystemClock.elapsedRealtime()
                var lastMessage = lastPublished.notificationText(applicationContext)
                var lastPercent = -1
                meter.sample(lastAt, 0, false)
                setProgress(lastPublished.toWorkData(runId, generation, runAttemptCount, lastAt, lastMessage))
                val execution = async {
                    executor.execute(runId, generation, owner) { frame: RunTransferFrame -> latest.set(frame) }
                }
                val watcher = launch {
                    network.networkState.first { state ->
                        (!state.isConnected || (wifi && !state.isWifi)) && network.getCurrentNetworkState().let { !it.isConnected || (wifi && !it.isWifi) }
                    }
                    execution.cancel(NetworkChanged())
                }
                try {
                    while (!execution.isCompleted) {
                        withTimeoutOrNull(1_000L) { execution.join() }
                        if (execution.isCompleted) break
                        if (coordinator.isCancelling(runId, generation, owner)) {
                            setProgress(Data.EMPTY)
                            foreground(-1, applicationContext.getString(com.sambasync.tool.R.string.transfer_cancelling))
                            break
                        }
                        val sample = latest.get()
                        val now = SystemClock.elapsedRealtime()
                        val rate = meter.sample(now, sample.copiedThisAttempt, sample.phase == SyncTransferPhase.TRANSFERRING)
                        val live = LiveSyncProgress(sample, rate)
                        if (live != lastPublished || now - lastAt >= 3_000L) {
                            val message = live.notificationText(applicationContext)
                            val percent = sample.overallPercent ?: -1
                            setProgress(live.toWorkData(runId, generation, runAttemptCount, now, message))
                            if (message != lastMessage || percent != lastPercent) foreground(percent, message)
                            lastMessage = message
                            lastPercent = percent
                            lastPublished = live
                            lastAt = now
                        }
                    }
                    execution.await()
                } finally {
                    watcher.cancel()
                    execution.cancel()
                }
            }
        } catch (_: NetworkChanged) {
            coordinator.deferAttempt(runId, generation, owner, if (wifi) "等待 Wi-Fi，已保留传输记录" else "等待网络")
        } catch (_: ForegroundDenied) {
            coordinator.deferAttempt(runId, generation, owner, "系统暂时限制后台运行，等待重试", AttemptDeferral.FOREGROUND_DENIED)
        }
        if (result == RunOutcome.RETRY) return Result.retry()
        if (result == RunOutcome.SUPERSEDED) return Result.success()
        val final = requireNotNull(db.syncLogDao().getLogById(runId))
        val pref = when(result) {
            RunOutcome.SUCCESS -> "notify_on_complete"
            RunOutcome.WAITING -> "notify_on_conflict"
            else -> "notify_on_failed"
        }
        if (prefs.getBoolean(pref, true)) {
            try { notifications.showRunResult(final) }
            catch (_: SecurityException) { /* The completed result remains in the run history. */ }
        }
        val data = workDataOf(KEY_RUN_ID to runId, KEY_MESSAGE to final.detailMessage,
            KEY_PROGRESS to if (result == RunOutcome.SUCCESS) 100 else -1)
        return if (result in setOf(RunOutcome.FAILED, RunOutcome.PARTIAL)) Result.failure(data) else Result.success(data)
    }

    private class NetworkChanged : CancellationException("网络条件改变")
    private class ForegroundDenied : CancellationException("系统限制后台运行")

    companion object {
        const val KEY_TASK_ID = "task_id"
        const val KEY_RUN_ID = "run_id"
        const val KEY_GENERATION = "generation"
        const val KEY_PROGRESS = "progress"
        const val KEY_MESSAGE = "message"
        const val KEY_ERROR = "error"
        const val WORK_NAME_PREFIX = "sync_task_"
    }
}
