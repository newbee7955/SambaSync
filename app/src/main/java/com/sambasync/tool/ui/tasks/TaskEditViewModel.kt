package com.sambasync.tool.ui.tasks

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sambasync.tool.core.sync.ScheduleManager
import com.sambasync.tool.data.model.SambaUser
import com.sambasync.tool.data.model.SyncTask
import com.sambasync.tool.data.repository.SambaUserRepository
import com.sambasync.tool.data.repository.SyncTaskRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class TaskEditViewModel @Inject constructor(
    private val taskRepository: SyncTaskRepository,
    private val userRepository: SambaUserRepository,
    private val scheduleManager: ScheduleManager
) : ViewModel() {
    
    private val _users = MutableStateFlow<List<SambaUser>>(emptyList())
    val users: StateFlow<List<SambaUser>> = _users.asStateFlow()
    
    private val _task = MutableStateFlow<SyncTask?>(null)
    val task: StateFlow<SyncTask?> = _task.asStateFlow()
    
    fun loadUsers() {
        viewModelScope.launch {
            userRepository.getAllUsers().collect { userList ->
                _users.value = userList
            }
        }
    }
    
    fun loadTask(taskId: String) {
        viewModelScope.launch {
            val task = taskRepository.getTaskById(taskId)
            _task.value = task
            loadUsers()
        }
    }
    
    fun saveTask(task: SyncTask) {
        viewModelScope.launch {
            if (_task.value != null) {
                taskRepository.updateTask(task)
            } else {
                taskRepository.addTask(task)
            }
            // 重新调度任务（如果是定时任务）
            scheduleManager.scheduleTask(task)
        }
    }
}
