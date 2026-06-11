package com.sambasync.tool.core.sync

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class ScheduledSyncReceiver : BroadcastReceiver() {

    @Inject
    lateinit var scheduleManager: ScheduleManager

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ScheduleManager.ACTION_SCHEDULED_SYNC) {
            return
        }

        val taskId = intent.getStringExtra(ScheduleManager.EXTRA_TASK_ID)
        if (taskId.isNullOrBlank()) {
            Log.w(TAG, "Scheduled sync trigger is missing task id")
            return
        }

        Log.d(TAG, "Scheduled sync trigger received: $taskId")
        val pendingResult = goAsync()
        try {
            val serviceIntent = ScheduledSyncService.createIntent(context, taskId)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(serviceIntent)
            } else {
                context.startService(serviceIntent)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start scheduled sync service: $taskId", e)
        }
        scheduleManager.scheduleNext(taskId) {
            pendingResult.finish()
        }
    }

    companion object {
        private const val TAG = "ScheduledSyncReceiver"
    }
}
