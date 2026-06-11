package com.sambasync.tool.core.sync

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import com.google.gson.Gson
import com.sambasync.tool.core.network.NetworkHelper
import com.sambasync.tool.core.notification.NotificationHelper
import com.sambasync.tool.data.model.ScheduleConfig
import com.sambasync.tool.data.model.SyncPhase
import com.sambasync.tool.data.model.SyncStatus
import com.sambasync.tool.data.model.TriggerMode
import com.sambasync.tool.data.repository.SyncTaskRepository
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class ScheduledSyncService : Service() {

    @Inject lateinit var syncTaskRepository: SyncTaskRepository
    @Inject lateinit var syncEngine: SyncEngine
    @Inject lateinit var notificationHelper: NotificationHelper
    @Inject lateinit var networkHelper: NetworkHelper
    @Inject lateinit var scheduleManager: ScheduleManager
    @Inject lateinit var gson: Gson

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val taskId = intent?.getStringExtra(EXTRA_TASK_ID)
        if (taskId.isNullOrBlank()) {
            stopSelf(startId)
            return START_NOT_STICKY
        }

        startForegroundCompat("定时同步", 0, "正在准备同步...")
        scheduleManager.scheduleNext(taskId)
        scope.launch {
            runScheduledSync(taskId)
            stopSelf(startId)
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        super.onDestroy()
        scope.cancel()
    }

    private suspend fun runScheduledSync(taskId: String) {
        val task = syncTaskRepository.getTaskById(taskId)
        if (task == null || task.triggerMode != TriggerMode.SCHEDULED || !task.isEnabled) {
            Log.w(TAG, "Scheduled task is not runnable: $taskId")
            return
        }

        val config = parseScheduleConfig(task.scheduleConfig)
        if (config == null) {
            syncTaskRepository.updateTaskSyncStatus(taskId, SyncStatus.FAILED)
            Log.e(TAG, "Invalid schedule config: $taskId")
            return
        }

        val skipReason = getSkipReason(config)
        if (skipReason != null) {
            Log.w(TAG, "Skip scheduled sync $taskId: $skipReason")
            return
        }

        var successCount = 0
        var waitingForConflict = false
        var conflictMessage: String? = null

        try {
            syncTaskRepository.updateTaskSyncStatus(taskId, SyncStatus.RUNNING)
            notificationHelper.showSyncStartNotificationIfNeeded(task.taskName, notifyOnStart())
            startForegroundCompat(task.taskName, 0, "正在准备同步...")

            syncEngine.executeSync(task)
                .catch { error ->
                    syncTaskRepository.updateTaskSyncStatus(taskId, SyncStatus.FAILED)
                    notificationHelper.showSyncErrorNotificationIfNeeded(
                        task.taskName,
                        error.message ?: "未知错误",
                        notifyOnFailed()
                    )
                    throw error
                }
                .collect { progress ->
                    if (progress.needUserInput) {
                        waitingForConflict = true
                        conflictMessage = progress.message
                        syncTaskRepository.updateTaskSyncStatus(
                            taskId,
                            SyncStatus.WAITING_FOR_CONFLICT_RESOLUTION
                        )
                        notificationHelper.showConflictNotificationIfNeeded(
                            task.taskName,
                            progress.message.filter { it.isDigit() }.toIntOrNull() ?: 1,
                            notifyOnConflict()
                        )
                        return@collect
                    }

                    successCount = progress.syncedFiles
                    if (progress.progress % 5 == 0 || progress.phase == SyncPhase.COMPLETED) {
                        startForegroundCompat(task.taskName, progress.progress, progress.message)
                    }
                }

            if (waitingForConflict) {
                Log.w(TAG, "Scheduled sync is waiting for conflict resolution: $conflictMessage")
                return
            }

            syncTaskRepository.updateTaskSyncStatus(taskId, SyncStatus.SUCCESS)
            notificationHelper.showSyncCompleteNotificationIfNeeded(
                task.taskName,
                successCount,
                notifyOnComplete()
            )
        } catch (e: Exception) {
            Log.e(TAG, "Scheduled foreground sync failed: $taskId", e)
        } finally {
            notificationHelper.cancelSyncNotification()
        }
    }

    private fun getSkipReason(config: ScheduleConfig): String? {
        val networkState = networkHelper.getCurrentNetworkState()
        if (!networkState.isConnected) {
            return "network disconnected"
        }
        if ((config.requireWiFi || onlyWifiSync()) && !networkState.isWifi) {
            return "Wi-Fi is required"
        }
        if (config.requireCharging && !isCharging()) {
            return "charging is required"
        }
        return null
    }

    private fun parseScheduleConfig(configJson: String?): ScheduleConfig? {
        return try {
            if (configJson.isNullOrBlank()) null else gson.fromJson(configJson, ScheduleConfig::class.java)
        } catch (e: Exception) {
            null
        }
    }

    private fun isCharging(): Boolean {
        val intent = registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val status = intent?.getIntExtra(android.os.BatteryManager.EXTRA_STATUS, -1) ?: -1
        return status == android.os.BatteryManager.BATTERY_STATUS_CHARGING ||
            status == android.os.BatteryManager.BATTERY_STATUS_FULL
    }

    private fun startForegroundCompat(taskName: String, progress: Int, message: String?) {
        val notification = notificationHelper.createSyncProgressNotification(taskName, progress, message)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NotificationHelper.NOTIFICATION_ID_SYNC,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NotificationHelper.NOTIFICATION_ID_SYNC, notification)
        }
    }

    private fun prefs() = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private fun onlyWifiSync() = prefs().getBoolean(KEY_ONLY_WIFI_SYNC, true)
    private fun notifyOnStart() = prefs().getBoolean(KEY_NOTIFY_ON_START, true)
    private fun notifyOnComplete() = prefs().getBoolean(KEY_NOTIFY_ON_COMPLETE, true)
    private fun notifyOnFailed() = prefs().getBoolean(KEY_NOTIFY_ON_FAILED, true)
    private fun notifyOnConflict() = prefs().getBoolean(KEY_NOTIFY_ON_CONFLICT, true)

    companion object {
        private const val TAG = "ScheduledSyncService"
        const val EXTRA_TASK_ID = "task_id"

        private const val PREFS_NAME = "app_settings"
        private const val KEY_ONLY_WIFI_SYNC = "only_wifi_sync"
        private const val KEY_NOTIFY_ON_START = "notify_on_start"
        private const val KEY_NOTIFY_ON_COMPLETE = "notify_on_complete"
        private const val KEY_NOTIFY_ON_FAILED = "notify_on_failed"
        private const val KEY_NOTIFY_ON_CONFLICT = "notify_on_conflict"

        fun createIntent(context: Context, taskId: String): Intent {
            return Intent(context, ScheduledSyncService::class.java).apply {
                putExtra(EXTRA_TASK_ID, taskId)
            }
        }
    }
}
