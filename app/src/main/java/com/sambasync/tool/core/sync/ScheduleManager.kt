package com.sambasync.tool.core.sync

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.work.WorkManager
import com.google.gson.Gson
import com.sambasync.tool.data.model.*
import com.sambasync.tool.data.repository.SyncTaskRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.*
import java.time.*
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ScheduleManager @Inject constructor(
    @ApplicationContext private val context: Context, private val tasks: SyncTaskRepository,
    private val gson: Gson, private val coordinator: RunCoordinator,
    private val legacyGrants: com.sambasync.tool.core.storage.LegacyGrantMigration
) {
    private val alarms get() = context.getSystemService(AlarmManager::class.java)
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val prefs get() = context.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
    private val registrations get() = context.getSharedPreferences("schedule_registration", Context.MODE_PRIVATE)

    fun registrationPending(taskId: String): Boolean = registrations.getBoolean(taskId, false)

    fun initialize() {
        scope.launch {
            try {
                legacyGrants.restore()
                coordinator.recover()
                reschedule()
            } catch (e: Exception) {
                // Keep the original database on disk if migration or initialization cannot complete.
                android.util.Log.e("SambaSync", "后台任务初始化未完成", e)
            }
        }
    }

    suspend fun reschedule(allowMissed: Boolean = true) {
        tasks.getAllTasksList().forEach { task ->
            try {
                val due = registrations.getLong("due-${task.taskId}", 0)
                if (allowMissed && due in 1..System.currentTimeMillis() &&
                    registrations.getString("signature-${task.taskId}", null) == scheduleSignature(task)) {
                    coordinator.scheduled(task, triggerKey(task, due))
                }
                register(task)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                markRegistrationPending(task.taskId)
                cancelScheduledTask(task.taskId)
            }
        }
    }

    private fun scheduleSignature(task: SyncTask) = "${task.configRevision}:${task.scheduleConfig.hashCode()}:${ZoneId.systemDefault().id}"
    private fun triggerKey(task: SyncTask, due: Long) = "${task.taskId}:${task.configRevision}:${task.scheduleConfig.hashCode()}:$due"

    fun rescheduleAllTasks() {
        scope.launch {
            try { reschedule() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { android.util.Log.w("SambaSync", "暂时无法读取已保存的定时任务") }
        }
    }
    fun canScheduleExactAlarms(): Boolean = Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms()
    fun nextScheduledTime(config: ScheduleConfig): Long = nextOccurrence(config, ZonedDateTime.now()).toInstant().toEpochMilli()

    suspend fun register(task: SyncTask) = withContext(Dispatchers.IO) {
        check(registrations.edit().putBoolean(task.taskId, true).commit()) { "无法保存调度状态" }
        configureAlarm(task)
        check(registrations.edit().remove(task.taskId).commit()) { "无法确认调度登记" }
    }

    private fun configureAlarm(task: SyncTask) {
        cancelScheduledTask(task.taskId)
        if (!task.isEnabled || task.triggerMode != TriggerMode.SCHEDULED || !prefs.getBoolean("scheduled_sync_enabled", true)) return
        val config = requireNotNull(task.scheduleConfig?.let { gson.fromJson(it, ScheduleConfig::class.java) }) { "请设置计划时刻" }
        val due = nextScheduledTime(config)
        check(registrations.edit().putLong("due-${task.taskId}",due)
            .putString("signature-${task.taskId}",scheduleSignature(task)).commit()) { "无法登记下次计划" }
        val alarm = pending(task.taskId, task.configRevision, due, task.scheduleConfig.hashCode())
        if (canScheduleExactAlarms()) {
            try { alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, due, alarm); return }
            catch (_: SecurityException) { /* The permission can change while scheduling. */ }
        }
        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, due, alarm)
    }

    suspend fun onAlarm(id: String, revision: Long, due: Long, signature: Int?) {
        val task = tasks.getTaskById(id) ?: return
        if (revision >= 0 && (task.configRevision != revision || (signature != null && signature != task.scheduleConfig.hashCode()))) return
        if (due > 0 && (registrations.getLong("due-$id", 0) != due ||
                registrations.getString("signature-$id", null) != scheduleSignature(task))) return
        if (task.isEnabled && task.triggerMode == TriggerMode.SCHEDULED) {
            val slot = if (due > 0) due else System.currentTimeMillis() / 60000 * 60000
            coordinator.scheduled(task, triggerKey(task, slot))
        }
        register(task)
    }

    internal fun markRegistrationPending(id: String) {
        registrations.edit().putBoolean(id, true).apply()
    }

    private fun pending(id: String, revision: Long, due: Long, signature: Int): PendingIntent {
        val intent = Intent(context, ScheduledSyncReceiver::class.java).setAction(ACTION_SCHEDULED_SYNC)
            .setData(Uri.Builder().scheme("sambasync").authority("schedule").appendPath(id).build())
            .putExtra(EXTRA_TASK_ID, id).putExtra("revision", revision).putExtra("due", due).putExtra("schedule", signature)
        return PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    fun cancelScheduledTask(id: String) {
        registrations.edit().remove("due-$id").remove("signature-$id").apply()
        alarms.cancel(pending(id, -1, 0, 0))
        val legacy = Intent(context, ScheduledSyncReceiver::class.java).setAction(ACTION_SCHEDULED_SYNC)
        val flags = PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        PendingIntent.getBroadcast(context, id.hashCode(), legacy, flags)?.let(alarms::cancel)
        val service = Intent(context, ScheduledSyncService::class.java).setAction(ACTION_SCHEDULED_SYNC)
        PendingIntent.getForegroundService(context, id.hashCode(), service, flags)?.let(alarms::cancel)
        WorkManager.getInstance(context).cancelUniqueWork(WORK_TAG_PREFIX + id)
    }

    companion object {
        const val ACTION_SCHEDULED_SYNC = "com.sambasync.tool.action.SCHEDULED_SYNC"
        const val EXTRA_TASK_ID = "task_id"
        const val WORK_TAG_PREFIX = "scheduled_sync_"

        internal fun nextOccurrence(config: ScheduleConfig, now: ZonedDateTime): ZonedDateTime {
            val parts = config.scheduleTime.split(':')
            require(parts.size == 2) { "无效的计划时刻" }
            val clock = LocalTime.of(parts[0].toInt(), parts[1].toInt())
            val days = config.weekDays.orEmpty().ifEmpty { listOf(1) }
            val day = (config.monthDay ?: 1).coerceIn(1, 31)
            for (offset in 0L..370L) {
                val date = now.toLocalDate().plusDays(offset)
                val matches = when(config.frequency) {
                    ScheduleFrequency.DAILY -> true
                    ScheduleFrequency.WEEKLY -> date.dayOfWeek.value in days
                    ScheduleFrequency.MONTHLY -> date.dayOfMonth == minOf(day, date.lengthOfMonth())
                }
                // On overlap, use the earlier offset once. A gap shifts to the next valid local time.
                val candidate = date.atTime(clock).atZone(now.zone)
                if (matches && candidate.isAfter(now)) return candidate
            }
            throw IllegalArgumentException("没有可用的计划日期")
        }
    }
}
