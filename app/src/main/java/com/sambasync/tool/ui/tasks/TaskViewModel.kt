package com.sambasync.tool.ui.tasks

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import com.google.gson.Gson
import com.sambasync.tool.core.sync.RunCoordinator
import com.sambasync.tool.core.sync.ScheduleManager
import com.sambasync.tool.data.model.*
import com.sambasync.tool.data.repository.*
import com.sambasync.tool.ui.common.formatWhen
import com.sambasync.tool.ui.common.RunConditions
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.MutableStateFlow
import javax.inject.Inject

data class TaskCard(val task: SyncTask, val account: SambaUser?, val log: SyncLog?, val granted: Boolean, val registrationPending: Boolean,
                    val waiting: String?) {
    val active get() = when (log?.status) {
        SyncLogStatus.STARTED, SyncLogStatus.RUNNING, SyncLogStatus.WAITING -> true
        else -> false
    }
    val scheduleNeedsRetry get() = registrationPending && !active
    private val hasFailedFiles get() = log?.status == SyncLogStatus.FAILED || log?.status == SyncLogStatus.PARTIAL_SUCCESS

    val needsAttention get() = task.isEnabled && (
        account?.isEnabled != true || !granted || scheduleNeedsRetry || log?.status == SyncLogStatus.WAITING || hasFailedFiles
    )

    val action get() = when {
        !task.isEnabled -> "启用任务"
        account?.isEnabled != true -> "处理连接"
        !granted -> "重新选目录"
        scheduleNeedsRetry -> "重试调度登记"
        active && log?.status == SyncLogStatus.WAITING -> when {
            log.detailMessage?.contains("冲突") == true -> "处理冲突与删除"
            log.detailMessage?.contains("预览已开启") == true -> "查看执行设置"
            else -> "查看待处理事项"
        }
        active -> "查看进度"
        hasFailedFiles -> "查看失败项"
        else -> "预览变更"
    }
}

data class TaskHome(val cards: List<TaskCard>, val connectionCount: Int)

@HiltViewModel
class TaskViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val tasks: SyncTaskRepository, accounts: SambaUserRepository, logs: LogRepository,
    private val coordinator: RunCoordinator, private val scheduler: ScheduleManager, private val gson: Gson,
    conditions: RunConditions, private val savedState: SavedStateHandle
) : ViewModel() {
    private val refresh = MutableStateFlow(0)
    val pendingOnly = savedState.getStateFlow("task_home_pending", false)
    val home = combine(tasks.getAllTasks(), accounts.getAllUsers(), logs.observeLatestTaskLogs(), conditions.device, refresh) { ts, users, runs, device, _ ->
        val accountsById = users.associateBy { it.userId }
        val recent = runs.associateBy { it.taskId }
        val cards = ts.map { task ->
            val run = recent[task.taskId]
            TaskCard(task, accountsById[task.associatedUserId], run, TaskEditViewModel.hasGrant(context, task),
                scheduler.registrationPending(task.taskId), conditions.waiting(run, task, device))
        }
        TaskHome(cards, users.size)
    }

    fun filterPending(onlyPending: Boolean) { savedState["task_home_pending"] = onlyPending }
    fun checkGrants() { refresh.value++ }
    suspend fun setEnabled(task: SyncTask, enabled: Boolean) {
        tasks.setTaskEnabled(task.taskId, enabled).getOrThrow()
        scheduler.register(requireNotNull(tasks.getTaskById(task.taskId)))
        if (!enabled) coordinator.cancelTask(task.taskId)
    }
    suspend fun retrySchedule(task: SyncTask) {
        scheduler.register(requireNotNull(tasks.getTaskById(task.taskId)))
        checkGrants()
    }
    suspend fun remove(task: SyncTask) {
        tasks.setTaskEnabled(task.taskId, false).getOrThrow()
        scheduler.cancelScheduledTask(task.taskId)
        coordinator.cancelTask(task.taskId)
        tasks.deleteTaskById(task.taskId).getOrThrow()
    }

    fun scheduleText(task: SyncTask): String {
        if (task.triggerMode == TriggerMode.MANUAL) return "手动触发"
        val cfg = runCatching { gson.fromJson(task.scheduleConfig, ScheduleConfig::class.java) }.getOrNull() ?: return "计划配置待修复"
        val wifiOnly = context.getSharedPreferences("app_settings", Context.MODE_PRIVATE).getBoolean("only_wifi_sync", true)
        val requirements = listOfNotNull("Wi-Fi".takeIf { wifiOnly || cfg.requireWiFi }, "充电".takeIf { cfg.requireCharging }, "设备空闲".takeIf { cfg.requireIdle })
        val rules = when (cfg.frequency) {
            ScheduleFrequency.DAILY -> "每天"
            ScheduleFrequency.WEEKLY -> "每周 ${cfg.weekDays.orEmpty().joinToString("、")}"
            ScheduleFrequency.MONTHLY -> "每月 ${cfg.monthDay} 日"
        }
        val next = when {
            !task.isEnabled -> "任务已停用"
            scheduler.registrationPending(task.taskId) -> "调度尚未登记"
            !context.getSharedPreferences("app_settings", Context.MODE_PRIVATE).getBoolean("scheduled_sync_enabled", true) -> "全局定时执行已关闭"
            else -> runCatching { formatWhen(scheduler.nextScheduledTime(cfg)) }.getOrDefault("待重新登记")
        }
        return "$rules ${cfg.scheduleTime}\n下次计划触发  $next\n开始传输条件  ${requirements.joinToString("、").ifEmpty { "网络可用" }}"
    }
}
