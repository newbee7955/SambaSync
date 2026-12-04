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
import kotlinx.coroutines.flow.combine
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

    // UI 状态
    private val _uiState = MutableStateFlow<UiState>(UiState.Idle)
    val uiState: StateFlow<UiState> = _uiState.asStateFlow()

    // 当前显示的标签页
    private val _currentTab = MutableStateFlow(0)
    val currentTab: StateFlow<Int> = _currentTab.asStateFlow()
    val visibleTasks = combine(uploadQueueManager.getAllUploadTasks(), currentTab) { rows, tab ->
        val status = when (tab) {
            1 -> UploadStatus.UPLOADING
            2 -> UploadStatus.PENDING
            3 -> UploadStatus.SUCCESS
            4 -> UploadStatus.FAILED
            else -> null
        }
        if (status == null) rows else rows.filter { it.status == status }
    }

    /**
     * 暂停上传任务
     */
    fun pauseTask(taskId: String) {
        viewModelScope.launch {
            try {
                uploadQueueManager.pauseUpload(taskId)
                _uiState.value = UiState.Success("已提交暂停请求")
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
                _uiState.value = UiState.Success("已提交恢复请求")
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
                _uiState.value = UiState.Success("已提交取消请求")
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
