package com.sambasync.tool.core.sync

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import com.sambasync.tool.core.notification.NotificationHelper
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.*
import javax.inject.Inject

/** Upgraded installations can still receive previously stored foreground-service PendingIntents. */
@AndroidEntryPoint
class ScheduledSyncService : Service() {
    @Inject lateinit var schedule: ScheduleManager
    @Inject lateinit var notifications: NotificationHelper
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notification = notifications.createSyncProgressNotification("定时同步", 0, "正在登记后台任务")
        if (Build.VERSION.SDK_INT >= 29) startForeground(7129, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else startForeground(7129, notification)
        val taskId = intent?.getStringExtra(ScheduleManager.EXTRA_TASK_ID)
        scope.launch {
            try { if (taskId != null) schedule.onAlarm(taskId, -1, 0, null) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { taskId?.let(schedule::markRegistrationPending) }
            finally { stopSelfResult(startId) }
        }
        return START_NOT_STICKY
    }
    override fun onBind(intent: Intent): IBinder? = null
    override fun onDestroy() { scope.cancel(); super.onDestroy() }
    companion object {
        fun createIntent(context: Context, taskId: String) = Intent(context, ScheduledSyncService::class.java)
            .putExtra(ScheduleManager.EXTRA_TASK_ID, taskId)
    }
}
