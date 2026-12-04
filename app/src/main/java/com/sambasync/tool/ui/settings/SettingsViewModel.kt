package com.sambasync.tool.ui.settings

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sambasync.tool.data.repository.LogRepository
import android.net.Uri
import com.sambasync.tool.core.sync.ScheduleManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.sambasync.tool.data.model.ConflictStrategy
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * 设置ViewModel
 */
@HiltViewModel
class SettingsViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val logRepository: LogRepository,
    private val scheduler: ScheduleManager
) : ViewModel() {

    private val prefs = context.getSharedPreferences("app_settings", Context.MODE_PRIVATE)

    // 默认冲突策略
    private val _defaultConflictStrategy = MutableStateFlow(
        ConflictStrategy.valueOf(
            prefs.getString("default_conflict_strategy", ConflictStrategy.PREFER_LOCAL.name) ?: ConflictStrategy.PREFER_LOCAL.name
        )
    )
    val defaultConflictStrategy: StateFlow<ConflictStrategy> = _defaultConflictStrategy

    // 默认删除同步
    private val _defaultDeleteSync = MutableStateFlow(prefs.getBoolean("default_delete_sync", false))
    val defaultDeleteSync: StateFlow<Boolean> = _defaultDeleteSync

    // 默认增量同步
    private val _defaultIncrementalSync = MutableStateFlow(prefs.getBoolean("default_incremental_sync", true))
    val defaultIncrementalSync: StateFlow<Boolean> = _defaultIncrementalSync

    // 仅WiFi同步
    private val _onlyWiFiSync = MutableStateFlow(prefs.getBoolean("only_wifi_sync", true))
    val onlyWiFiSync: StateFlow<Boolean> = _onlyWiFiSync

    // 移动网络提醒
    private val _mobileNetworkWarning = MutableStateFlow(prefs.getBoolean("mobile_network_warning", true))
    val mobileNetworkWarning: StateFlow<Boolean> = _mobileNetworkWarning

    // 通知设置
    private val _notifyOnStart = MutableStateFlow(prefs.getBoolean("notify_on_start", true))
    val notifyOnStart: StateFlow<Boolean> = _notifyOnStart

    private val _notifyOnComplete = MutableStateFlow(prefs.getBoolean("notify_on_complete", true))
    val notifyOnComplete: StateFlow<Boolean> = _notifyOnComplete

    private val _notifyOnFailed = MutableStateFlow(prefs.getBoolean("notify_on_failed", true))
    val notifyOnFailed: StateFlow<Boolean> = _notifyOnFailed

    private val _notifyOnConflict = MutableStateFlow(prefs.getBoolean("notify_on_conflict", true))
    val notifyOnConflict: StateFlow<Boolean> = _notifyOnConflict

    // 日志保留天数
    private val _logRetentionDays = MutableStateFlow(prefs.getInt("log_retention_days", 30))
    val logRetentionDays: StateFlow<Int> = _logRetentionDays

    // 状态
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message

    /**
     * 设置默认冲突策略
     */
    fun setDefaultConflictStrategy(strategy: ConflictStrategy) {
        _defaultConflictStrategy.value = strategy
        prefs.edit().putString("default_conflict_strategy", strategy.name).apply()
    }

    /**
     * 设置默认删除同步
     */
    fun setDefaultDeleteSync(enabled: Boolean) {
        _defaultDeleteSync.value = enabled
        prefs.edit().putBoolean("default_delete_sync", enabled).apply()
    }

    /**
     * 设置默认增量同步
     */
    fun setDefaultIncrementalSync(enabled: Boolean) {
        _defaultIncrementalSync.value = enabled
        prefs.edit().putBoolean("default_incremental_sync", enabled).apply()
    }

    /**
     * 设置仅WiFi同步
     */
    fun setOnlyWiFiSync(enabled: Boolean) {
        _onlyWiFiSync.value = enabled
        prefs.edit().putBoolean("only_wifi_sync", enabled).apply()
    }

    /**
     * 设置移动网络提醒
     */
    fun setMobileNetworkWarning(enabled: Boolean) {
        _mobileNetworkWarning.value = enabled
        prefs.edit().putBoolean("mobile_network_warning", enabled).apply()
    }

    /**
     * 设置通知选项
     */
    fun setNotifyOnStart(enabled: Boolean) {
        _notifyOnStart.value = enabled
        prefs.edit().putBoolean("notify_on_start", enabled).apply()
    }

    fun setNotifyOnComplete(enabled: Boolean) {
        _notifyOnComplete.value = enabled
        prefs.edit().putBoolean("notify_on_complete", enabled).apply()
    }

    fun setNotifyOnFailed(enabled: Boolean) {
        _notifyOnFailed.value = enabled
        prefs.edit().putBoolean("notify_on_failed", enabled).apply()
    }

    fun setNotifyOnConflict(enabled: Boolean) {
        _notifyOnConflict.value = enabled
        prefs.edit().putBoolean("notify_on_conflict", enabled).apply()
    }

    /**
     * 设置日志保留天数
     */
    fun setLogRetentionDays(days: Int) {
        _logRetentionDays.value = days
        prefs.edit().putInt("log_retention_days", days).apply()
    }

    /**
     * 清理旧日志
     */
    fun cleanOldLogs() {
        viewModelScope.launch {
            try {
                logRepository.cleanOldSyncLogs(_logRetentionDays.value)
                logRepository.cleanOldFileOperationLogs(_logRetentionDays.value)
                _message.value = "已清理 ${_logRetentionDays.value} 天前的日志"
            } catch (e: Exception) {
                _message.value = "清理失败: ${e.message}"
            }
        }
    }

    /**
     * 导出日志
     */
    fun exportDiagnostics(uri: Uri) {
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val records = logRepository.getAllSyncLogs().first()
                    val stream = context.contentResolver.openOutputStream(uri, "wt") ?: error("所选位置不可写")
                    stream.bufferedWriter(Charsets.UTF_8).use { writer ->
                        writer.appendLine("run,status,duration_ms,succeeded,failed,skipped,conflicts,committed_bytes")
                        records.forEachIndexed { index, log -> writer.appendLine(diagnosticRow(index + 1, log)) }
                    }
                }
                _message.value = "脱敏诊断已保存至所选位置"
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { _message.value = "保存失败，请重新选择位置。" }
        }
    }

    fun setExecutionPolicy(key: String, enabled: Boolean) {
        prefs.edit().putBoolean(key, enabled).apply()
        if (key == "scheduled_sync_enabled") scheduler.rescheduleAllTasks()
    }

    /**
     * 清除消息
     */
    fun clearMessage() {
        _message.value = null
    }
}

/** The export writes only typed counts and the status enum. */
internal fun diagnosticRow(sequence: Int, run: com.sambasync.tool.data.model.SyncLog): String =
    listOf(sequence, run.status.name, run.duration ?: "", run.successFiles, run.failedFiles, run.skippedFiles,
        run.conflictCount, run.transferredBytes).joinToString(",")
