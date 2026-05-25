package com.sambasync.tool.core.sync

import android.content.Context
import android.util.Log
import androidx.work.*
import com.google.gson.Gson
import com.sambasync.tool.data.model.ScheduleConfig
import com.sambasync.tool.data.model.ScheduleFrequency
import com.sambasync.tool.data.model.SyncTask
import com.sambasync.tool.data.model.TriggerMode
import com.sambasync.tool.data.repository.SyncTaskRepository
import com.sambasync.tool.worker.SyncWorker
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 定时同步调度管理器
 * 负责管理所有定时同步任务的调度
 */
@Singleton
class ScheduleManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val syncTaskRepository: SyncTaskRepository,
    private val gson: Gson
) {
    private val workManager = WorkManager.getInstance(context)
    private val scope = CoroutineScope(Dispatchers.IO)
    
    companion object {
        private const val TAG = "ScheduleManager"
        private const val WORK_TAG_PREFIX = "scheduled_sync_"
    }
    
    /**
     * 初始化调度管理器
     * 应用启动时调用，加载所有已启用的定时任务
     */
    fun initialize() {
        scope.launch {
            try {
                Log.d(TAG, "初始化调度管理器，加载定时任务...")
                val scheduledTasks = syncTaskRepository.getEnabledScheduledTasks()
                Log.d(TAG, "找到 ${scheduledTasks.size} 个启用的定时任务")
                
                scheduledTasks.forEach { task ->
                    scheduleTask(task)
                }
            } catch (e: Exception) {
                Log.e(TAG, "初始化调度管理器失败", e)
            }
        }
    }
    
    /**
     * 调度任务
     * @param task 同步任务
     */
    fun scheduleTask(task: SyncTask) {
        if (task.triggerMode != TriggerMode.SCHEDULED) {
            Log.d(TAG, "任务 ${task.taskName} 不是定时任务，跳过调度")
            return
        }
        
        if (!task.isEnabled) {
            Log.d(TAG, "任务 ${task.taskName} 未启用，取消调度")
            cancelScheduledTask(task.taskId)
            return
        }
        
        val scheduleConfig = parseScheduleConfig(task.scheduleConfig)
        if (scheduleConfig == null) {
            Log.e(TAG, "任务 ${task.taskName} 的调度配置无效")
            return
        }
        
        try {
            // 计算初始延迟时间
            val initialDelay = calculateInitialDelay(scheduleConfig)
            
            // 计算重复间隔
            val repeatInterval = when (scheduleConfig.frequency) {
                ScheduleFrequency.DAILY -> 24L
                ScheduleFrequency.WEEKLY -> 24L * 7
                ScheduleFrequency.MONTHLY -> 24L * 30
            }
            
            // 构建约束条件
            val constraints = Constraints.Builder().apply {
                if (scheduleConfig.requireWiFi) {
                    setRequiredNetworkType(NetworkType.UNMETERED)
                } else {
                    setRequiredNetworkType(NetworkType.CONNECTED)
                }
                
                if (scheduleConfig.requireCharging) {
                    setRequiresCharging(true)
                }
                
                if (scheduleConfig.requireIdle) {
                    setRequiresDeviceIdle(true)
                }
            }.build()
            
            // 创建周期性工作请求
            val workRequest = PeriodicWorkRequestBuilder<SyncWorker>(
                repeatInterval, TimeUnit.HOURS
            )
                .setInitialDelay(initialDelay, TimeUnit.MINUTES)
                .setConstraints(constraints)
                .setInputData(workDataOf(SyncWorker.KEY_TASK_ID to task.taskId))
                .addTag(WORK_TAG_PREFIX + task.taskId)
                .build()
            
            // 使用 ExistingPeriodicWorkPolicy.REPLACE 替换已存在的任务
            workManager.enqueueUniquePeriodicWork(
                WORK_TAG_PREFIX + task.taskId,
                ExistingPeriodicWorkPolicy.REPLACE,
                workRequest
            )
            
            Log.d(TAG, "已调度任务: ${task.taskName}, " +
                    "频率: ${scheduleConfig.frequency}, " +
                    "初始延迟: ${initialDelay}分钟, " +
                    "重复间隔: ${repeatInterval}小时")
            
        } catch (e: Exception) {
            Log.e(TAG, "调度任务失败: ${task.taskName}", e)
        }
    }
    
    /**
     * 取消调度任务
     * @param taskId 任务ID
     */
    fun cancelScheduledTask(taskId: String) {
        try {
            workManager.cancelUniqueWork(WORK_TAG_PREFIX + taskId)
            Log.d(TAG, "已取消任务调度: $taskId")
        } catch (e: Exception) {
            Log.e(TAG, "取消任务调度失败: $taskId", e)
        }
    }
    
    /**
     * 重新调度所有任务
     * 用于配置更改后重新加载
     */
    fun rescheduleAllTasks() {
        scope.launch {
            try {
                Log.d(TAG, "重新调度所有任务...")
                val scheduledTasks = syncTaskRepository.getEnabledScheduledTasks()
                
                // 取消所有现有的调度
                workManager.cancelAllWorkByTag(WORK_TAG_PREFIX)
                
                // 重新调度
                scheduledTasks.forEach { task ->
                    scheduleTask(task)
                }
                
                Log.d(TAG, "重新调度完成，共 ${scheduledTasks.size} 个任务")
            } catch (e: Exception) {
                Log.e(TAG, "重新调度失败", e)
            }
        }
    }
    
    /**
     * 解析调度配置
     */
    private fun parseScheduleConfig(configJson: String?): ScheduleConfig? {
        return try {
            if (configJson.isNullOrEmpty()) {
                null
            } else {
                gson.fromJson(configJson, ScheduleConfig::class.java)
            }
        } catch (e: Exception) {
            Log.e(TAG, "解析调度配置失败", e)
            null
        }
    }
    
    /**
     * 计算初始延迟时间（分钟）
     * 根据调度配置计算距离下次执行的时间
     */
    private fun calculateInitialDelay(config: ScheduleConfig): Long {
        try {
            val now = System.currentTimeMillis()
            val calendar = java.util.Calendar.getInstance()
            
            // 解析时间字符串（如 "14:30"）
            val timeParts = config.scheduleTime.split(":")
            if (timeParts.size != 2) {
                return 0L
            }
            
            val hour = timeParts[0].toIntOrNull() ?: return 0L
            val minute = timeParts[1].toIntOrNull() ?: return 0L
            
            // 设置为今天的指定时间
            calendar.set(java.util.Calendar.HOUR_OF_DAY, hour)
            calendar.set(java.util.Calendar.MINUTE, minute)
            calendar.set(java.util.Calendar.SECOND, 0)
            calendar.set(java.util.Calendar.MILLISECOND, 0)
            
            // 根据频率调整日期
            when (config.frequency) {
                ScheduleFrequency.WEEKLY -> {
                    // 找到下一个匹配的星期几
                    val weekDays = config.weekDays ?: listOf(1) // 默认周一
                    val currentDayOfWeek = calendar.get(java.util.Calendar.DAY_OF_WEEK)
                    var found = false
                    
                    for (i in 0..7) {
                        val targetDayOfWeek = ((currentDayOfWeek - 2 + i) % 7) + 1 // 转换为1-7
                        if (weekDays.contains(targetDayOfWeek)) {
                            if (i > 0 || calendar.timeInMillis > now) {
                                calendar.add(java.util.Calendar.DAY_OF_MONTH, i)
                                found = true
                                break
                            }
                        }
                    }
                    
                    if (!found) {
                        calendar.add(java.util.Calendar.WEEK_OF_YEAR, 1)
                    }
                }
                
                ScheduleFrequency.MONTHLY -> {
                    // 设置为指定日期
                    val monthDay = config.monthDay ?: 1
                    calendar.set(java.util.Calendar.DAY_OF_MONTH, monthDay)
                    
                    // 如果时间已过，移到下个月
                    if (calendar.timeInMillis <= now) {
                        calendar.add(java.util.Calendar.MONTH, 1)
                    }
                }
                
                ScheduleFrequency.DAILY -> {
                    // 如果今天的时间已过，移到明天
                    if (calendar.timeInMillis <= now) {
                        calendar.add(java.util.Calendar.DAY_OF_MONTH, 1)
                    }
                }
            }
            
            // 计算延迟分钟数
            val delayMillis = calendar.timeInMillis - now
            val delayMinutes = delayMillis / (1000 * 60)
            
            return if (delayMinutes > 0) delayMinutes else 0L
            
        } catch (e: Exception) {
            Log.e(TAG, "计算初始延迟失败", e)
            return 0L
        }
    }
}
