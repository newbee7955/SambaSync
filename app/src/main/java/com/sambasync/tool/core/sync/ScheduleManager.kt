package com.sambasync.tool.core.sync

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.work.WorkManager
import com.google.gson.Gson
import com.sambasync.tool.data.model.ScheduleConfig
import com.sambasync.tool.data.model.ScheduleFrequency
import com.sambasync.tool.data.model.SyncStatus
import com.sambasync.tool.data.model.SyncTask
import com.sambasync.tool.data.model.TriggerMode
import com.sambasync.tool.data.repository.SyncTaskRepository
import com.sambasync.tool.worker.SyncWorker
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ScheduleManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val syncTaskRepository: SyncTaskRepository,
    private val gson: Gson
) {
    private val workManager = WorkManager.getInstance(context)
    private val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
    private val scope = CoroutineScope(Dispatchers.IO)
    private val timeFormatter = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())

    fun initialize() {
        scope.launch {
            try {
                repairStaleRunningTasks()
                syncTaskRepository.getEnabledScheduledTasks().forEach { task ->
                    scheduleTask(task)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to initialize scheduled sync", e)
            }
        }
    }

    fun scheduleTask(task: SyncTask) {
        if (task.triggerMode != TriggerMode.SCHEDULED) {
            return
        }

        if (!task.isEnabled) {
            cancelScheduledTask(task.taskId)
            return
        }

        val scheduleConfig = parseScheduleConfig(task.scheduleConfig)
        if (scheduleConfig == null) {
            Log.e(TAG, "Invalid schedule config for task: ${task.taskName}")
            return
        }

        try {
            cancelScheduleAlarm(task.taskId)
            workManager.cancelUniqueWork(WORK_TAG_PREFIX + task.taskId)
            workManager.cancelAllWorkByTag(WORK_TAG_PREFIX + task.taskId)
            scheduleNextAlarm(task.taskId, scheduleConfig)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to schedule task: ${task.taskName}", e)
        }
    }

    fun scheduleNext(taskId: String, onComplete: () -> Unit = {}) {
        scope.launch {
            try {
                val task = syncTaskRepository.getTaskById(taskId)
                if (task == null || task.triggerMode != TriggerMode.SCHEDULED || !task.isEnabled) {
                    cancelScheduledTask(taskId)
                    return@launch
                }

                val scheduleConfig = parseScheduleConfig(task.scheduleConfig)
                if (scheduleConfig == null) {
                    Log.e(TAG, "Invalid schedule config for triggered task: ${task.taskName}")
                    return@launch
                }

                scheduleNextAlarm(taskId, scheduleConfig)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to schedule next sync: $taskId", e)
            } finally {
                onComplete()
            }
        }
    }

    fun cancelScheduledTask(taskId: String) {
        try {
            cancelScheduleAlarm(taskId)
            workManager.cancelUniqueWork(WORK_TAG_PREFIX + taskId)
            workManager.cancelAllWorkByTag(WORK_TAG_PREFIX + taskId)
            workManager.cancelUniqueWork("${SyncWorker.WORK_NAME_PREFIX}$taskId")
            Log.d(TAG, "Cancelled scheduled task: $taskId")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to cancel scheduled task: $taskId", e)
        }
    }

    fun rescheduleAllTasks() {
        scope.launch {
            try {
                syncTaskRepository.getEnabledScheduledTasks().forEach { task ->
                    scheduleTask(task)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to reschedule tasks", e)
            }
        }
    }

    fun canScheduleExactAlarms(): Boolean {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarmManager.canScheduleExactAlarms()
    }

    private fun parseScheduleConfig(configJson: String?): ScheduleConfig? {
        return try {
            if (configJson.isNullOrBlank()) {
                null
            } else {
                gson.fromJson(configJson, ScheduleConfig::class.java)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to parse schedule config", e)
            null
        }
    }

    private fun scheduleNextAlarm(taskId: String, config: ScheduleConfig) {
        val triggerAtMillis = calculateNextTriggerTime(config)
        scheduleAlarm(taskId, triggerAtMillis)
        Log.d(TAG, "Scheduled $taskId at ${timeFormatter.format(Date(triggerAtMillis))}")
    }

    private fun scheduleAlarm(taskId: String, triggerAtMillis: Long) {
        val pendingIntent = createPendingIntent(taskId)
        alarmManager.setAlarmClock(
            AlarmManager.AlarmClockInfo(triggerAtMillis, null),
            pendingIntent
        )
    }

    private fun cancelScheduleAlarm(taskId: String) {
        alarmManager.cancel(createPendingIntent(taskId))
        alarmManager.cancel(createLegacyBroadcastPendingIntent(taskId))
    }

    private fun createPendingIntent(taskId: String): PendingIntent {
        val intent = ScheduledSyncService.createIntent(context, taskId).apply {
            action = ACTION_SCHEDULED_SYNC
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0)

        return PendingIntent.getForegroundService(
            context,
            taskId.hashCode(),
            intent,
            flags
        )
    }

    private fun createLegacyBroadcastPendingIntent(taskId: String): PendingIntent {
        val intent = Intent(context, ScheduledSyncReceiver::class.java).apply {
            action = ACTION_SCHEDULED_SYNC
            putExtra(EXTRA_TASK_ID, taskId)
        }
        val flags = PendingIntent.FLAG_NO_CREATE or
            (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0)

        return PendingIntent.getBroadcast(
            context,
            taskId.hashCode(),
            intent,
            flags
        )
    }

    private suspend fun repairStaleRunningTasks() {
        syncTaskRepository.getAllTasksList()
            .filter {
                it.triggerMode == TriggerMode.SCHEDULED &&
                    (it.lastSyncStatus == SyncStatus.RUNNING || it.lastSyncStatus == null)
            }
            .forEach { task ->
                Log.w(TAG, "Repairing stale scheduled task status: ${task.taskName}")
                syncTaskRepository.updateTaskSyncStatus(task.taskId, SyncStatus.PENDING)
            }
    }

    private fun calculateNextTriggerTime(config: ScheduleConfig): Long {
        return try {
            val now = System.currentTimeMillis()
            val calendar = Calendar.getInstance()

            val timeParts = config.scheduleTime.split(":")
            if (timeParts.size != 2) {
                return now
            }

            val hour = timeParts[0].toIntOrNull() ?: return now
            val minute = timeParts[1].toIntOrNull() ?: return now
            if (hour !in 0..23 || minute !in 0..59) {
                return now
            }

            calendar.set(Calendar.HOUR_OF_DAY, hour)
            calendar.set(Calendar.MINUTE, minute)
            calendar.set(Calendar.SECOND, 0)
            calendar.set(Calendar.MILLISECOND, 0)

            when (config.frequency) {
                ScheduleFrequency.DAILY -> {
                    if (calendar.timeInMillis <= now) {
                        calendar.add(Calendar.DAY_OF_MONTH, 1)
                    }
                }

                ScheduleFrequency.WEEKLY -> {
                    val weekDays = config.weekDays?.filter { it in 1..7 }.orEmpty().ifEmpty { listOf(1) }
                    var nextTime: Long? = null

                    for (offset in 0..7) {
                        val candidate = calendar.clone() as Calendar
                        candidate.add(Calendar.DAY_OF_MONTH, offset)
                        val appDayOfWeek = toAppDayOfWeek(candidate.get(Calendar.DAY_OF_WEEK))
                        if (weekDays.contains(appDayOfWeek) && candidate.timeInMillis > now) {
                            nextTime = candidate.timeInMillis
                            break
                        }
                    }

                    calendar.timeInMillis = nextTime ?: run {
                        calendar.add(Calendar.DAY_OF_MONTH, 7)
                        calendar.timeInMillis
                    }
                }

                ScheduleFrequency.MONTHLY -> {
                    val monthDay = (config.monthDay ?: 1).coerceIn(1, 31)
                    setClampedDayOfMonth(calendar, monthDay)
                    if (calendar.timeInMillis <= now) {
                        calendar.add(Calendar.MONTH, 1)
                        setClampedDayOfMonth(calendar, monthDay)
                    }
                }
            }

            calendar.timeInMillis
        } catch (e: Exception) {
            Log.e(TAG, "Failed to calculate next trigger time", e)
            System.currentTimeMillis()
        }
    }

    private fun setClampedDayOfMonth(calendar: Calendar, dayOfMonth: Int) {
        calendar.set(Calendar.DAY_OF_MONTH, 1)
        calendar.set(Calendar.DAY_OF_MONTH, dayOfMonth.coerceAtMost(calendar.getActualMaximum(Calendar.DAY_OF_MONTH)))
    }

    private fun toAppDayOfWeek(calendarDayOfWeek: Int): Int {
        return if (calendarDayOfWeek == Calendar.SUNDAY) 7 else calendarDayOfWeek - 1
    }

    companion object {
        private const val TAG = "ScheduleManager"
        const val ACTION_SCHEDULED_SYNC = "com.sambasync.tool.action.SCHEDULED_SYNC"
        const val EXTRA_TASK_ID = "task_id"
        const val WORK_TAG_PREFIX = "scheduled_sync_"
    }
}
