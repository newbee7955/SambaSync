package com.sambasync.tool.ui.upload

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sambasync.tool.core.upload.UploadQueueManager
import com.sambasync.tool.data.model.UploadStatus
import com.sambasync.tool.data.model.UploadTask
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * 上传队列管理 ViewModel
 */
@HiltViewModel
class UploadQueueViewModel @Inject constructor(
    private val uploadQueueManager: UploadQueueManager
) : ViewModel() {

    // 所有上传任务
    val allTasks: StateFlow<List<UploadTask>> = uploadQueueManager.getAllUploadTasks()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // 正在上传的任务
    val uploadingTasks: StateFlow<List<UploadTask>> = uploadQueueManager.getUploadTasksByStatus(UploadStatus.UPLOADING)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // 等待中的任务
    val pendingTasks: StateFlow<List<UploadTask>> = uploadQueueManager.getUploadTasksByStatus(UploadStatus.PENDING)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // 已完成的任务
    val completedTasks: StateFlow<List<UploadTask>> = uploadQueueManager.getUploadTasksByStatus(UploadStatus.SUCCESS)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // 失败的任务
    val failedTasks: StateFlow<List<UploadTask>> = uploadQueueManager.getUploadTasksByStatus(UploadStatus.FAILED)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // UI 状态
    private val _uiState = MutableStateFlow<UiState>(UiState.Idle)
    val uiState: StateFlow<UiState> = _uiState.asStateFlow()

    // 当前显示的标签页
    private val _currentTab = MutableStateFlow(0)
    val currentTab: StateFlow<Int> = _currentTab.asStateFlow()

    /**
     * 暂停上传任务
     */
    fun pauseTask(taskId: String) {
        viewModelScope.launch {
            try {
                uploadQueueManager.pauseUpload(taskId)
                _uiState.value = UiState.Success("已暂停")
            } catch (e: Exception) {
                _uiState.value = UiState.Error(e.message ?: "暂停失败")
            }
        }
    }

    /**
     * 恢复上传任务
     */
    fun resumeTask(taskId: String) {
        viewModelScope.launch {
            try {
                uploadQueueManager.resumeUpload(taskId)
                _uiState.value = UiState.Success("已恢复上传")
            } catch (e: Exception) {
                _uiState.value = UiState.Error(e.message ?: "恢复失败")
            }
        }
    }

    /**
     * 取消上传任务
     */
    fun cancelTask(taskId: String) {
        viewModelScope.launch {
            try {
                uploadQueueManager.cancelUpload(taskId)
                _uiState.value = UiState.Success("已取消")
            } catch (e: Exception) {
                _uiState.value = UiState.Error(e.message ?: "取消失败")
            }
        }
    }

    /**
     * 重试上传任务
     */
    fun retryTask(taskId: String) {
        viewModelScope.launch {
            try {
                uploadQueueManager.retryUpload(taskId)
                _uiState.value = UiState.Success("正在重试")
            } catch (e: Exception) {
                _uiState.value = UiState.Error(e.message ?: "重试失败")
            }
        }
    }

    /**
     * 删除任务
     */
    fun deleteTask(taskId: String) {
        viewModelScope.launch {
            try {
                uploadQueueManager.deleteUploadTask(taskId)
                _uiState.value = UiState.Success("已删除")
            } catch (e: Exception) {
                _uiState.value = UiState.Error(e.message ?: "删除失败")
            }
        }
    }

    /**
     * 清除已完成的任务
     */
    fun clearCompleted() {
        viewModelScope.launch {
            try {
                uploadQueueManager.clearCompletedTasks()
                _uiState.value = UiState.Success("已清除")
            } catch (e: Exception) {
                _uiState.value = UiState.Error(e.message ?: "清除失败")
            }
        }
    }

    /**
     * 切换标签页
     */
    fun setTab(tab: Int) {
        _currentTab.value = tab
    }

    /**
     * 重置 UI 状态
     */
    fun resetUiState() {
        _uiState.value = UiState.Idle
    }

    /**
     * UI 状态
     */
    sealed class UiState {
        object Idle : UiState()
        data class Success(val message: String) : UiState()
        data class Error(val message: String) : UiState()
    }
}
