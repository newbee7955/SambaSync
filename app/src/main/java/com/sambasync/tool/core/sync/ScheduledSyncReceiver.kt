package com.sambasync.tool.core.sync

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.*
import javax.inject.Inject

@AndroidEntryPoint
class ScheduledSyncReceiver : BroadcastReceiver() {
    @Inject lateinit var schedule: ScheduleManager
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                if (intent.action == ScheduleManager.ACTION_SCHEDULED_SYNC) {
                    val id = intent.getStringExtra(ScheduleManager.EXTRA_TASK_ID) ?: return@launch
                    schedule.onAlarm(id, intent.getLongExtra("revision", -1), intent.getLongExtra("due", 0),
                        intent.getIntExtra("schedule", 0).takeIf { intent.hasExtra("schedule") })
                } else schedule.reschedule(allowMissed = intent.action == Intent.ACTION_BOOT_COMPLETED)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                intent.getStringExtra(ScheduleManager.EXTRA_TASK_ID)?.let(schedule::markRegistrationPending)
                android.util.Log.w("SambaSync", "后台计划登记暂时不可用")
            } finally { pending.finish() }
        }
    }
}
