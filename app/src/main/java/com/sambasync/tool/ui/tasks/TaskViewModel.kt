package com.sambasync.tool.ui.tasks

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.WorkManager
import com.sambasync.tool.core.sync.ScheduleManager
import com.sambasync.tool.data.model.SyncStatus
import com.sambasync.tool.data.model.SyncTask
import com.sambasync.tool.data.repository.SyncTaskRepository
import com.sambasync.tool.worker.SyncWorker
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class TaskViewModel @Inject constructor(
    private val syncTaskRepository: SyncTaskRepository,
    private val scheduleManager: ScheduleManager,
    private val workManager: WorkManager
) : ViewModel() {
    
    /**
     * 任务列表
     */
    val tasks: StateFlow<List<SyncTask>> = syncTaskRepository.getAllTasks()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    
    /**
     * UI状态
     */
    private val _uiState = MutableStateFlow<UiState>(UiState.Idle)
    val uiState: StateFlow<UiState> = _uiState.asStateFlow()
    
    sealed class UiState {
        object Idle : UiState()
        object Loading : UiState()
        data class Success(val message: String) : UiState()
        data class Error(val message: String) : UiState()
    }
    
    /**
     * 添加任务
     */
    fun addTask(task: SyncTask) {
        viewModelScope.launch {
            _uiState.value = UiState.Loading
            val result = syncTaskRepository.addTask(task)
            _uiState.value = if (result.isSuccess) {
                // 如果是定时任务，添加到调度管理器
                scheduleManager.scheduleTask(task)
                UiState.Success("任务创建成功")
            } else {
                UiState.Error("任务创建失败: ${result.exceptionOrNull()?.message}")
            }
        }
    }
    
    /**
     * 更新任务
     */
    fun updateTask(task: SyncTask) {
        viewModelScope.launch {
            _uiState.value = UiState.Loading
            val result = syncTaskRepository.updateTask(task)
            _uiState.value = if (result.isSuccess) {
                // 重新调度任务
                scheduleManager.scheduleTask(task)
                UiState.Success("任务更新成功")
            } else {
                UiState.Error("任务更新失败: ${result.exceptionOrNull()?.message}")
            }
        }
    }
    
    /**
     * 删除任务
     */
    fun deleteTask(task: SyncTask) {
        viewModelScope.launch {
            _uiState.value = UiState.Loading
            val result = syncTaskRepository.deleteTask(task)
            _uiState.value = if (result.isSuccess) {
                // 取消定时任务调度
                scheduleManager.cancelScheduledTask(task.taskId)
                UiState.Success("任务删除成功")
            } else {
                UiState.Error("任务删除失败: ${result.exceptionOrNull()?.message}")
            }
        }
    }
    
    /**
     * 切换任务启用状态
     */
    fun toggleTaskEnabled(taskId: String, enabled: Boolean) {
        viewModelScope.launch {
            syncTaskRepository.setTaskEnabled(taskId, enabled)
            // 获取任务并重新调度
            val task = syncTaskRepository.getTaskById(taskId)
            if (task != null) {
                scheduleManager.scheduleTask(task)
            }
        }
    }
    
    /**
     * 更新任务同步状态
     */
    fun updateTaskStatus(taskId: String, status: SyncStatus) {
        viewModelScope.launch {
            syncTaskRepository.updateTaskSyncStatus(taskId, status)
        }
    }
    
    /**
     * 重置UI状态
     */
    fun resetUiState() {
        _uiState.value = UiState.Idle
    }

    /**
     * 取消同步任务
     */
    fun cancelTask(taskId: String) {
        viewModelScope.launch {
            val workName = "${SyncWorker.WORK_NAME_PREFIX}$taskId"
            workManager.cancelUniqueWork(workName)
            // 立即更新状态
            syncTaskRepository.updateTaskSyncStatus(taskId, SyncStatus.PENDING)
        }
    }
}
