package com.sambasync.tool.ui.monitor

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.sambasync.tool.data.model.SyncTask
import com.sambasync.tool.data.model.SyncStatus
import com.sambasync.tool.data.repository.SyncTaskRepository
import com.sambasync.tool.worker.SyncWorker
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * 同步监控ViewModel
 * 提供实时同步进度和历史记录
 */
@HiltViewModel
class SyncMonitorViewModel @Inject constructor(
    private val syncTaskRepository: SyncTaskRepository,
    private val workManager: WorkManager
) : ViewModel() {

    private val _allTasks = MutableStateFlow<List<SyncTask>>(emptyList())
    val allTasks: StateFlow<List<SyncTask>> = _allTasks

    // 历史任务（排除正在运行的任务）
    val historyTasks: StateFlow<List<SyncTask>> = _allTasks.map { tasks ->
        tasks.filter { it.lastSyncStatus != SyncStatus.RUNNING }
    }.stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    private val _runningTasks = MutableStateFlow<List<TaskProgress>>(emptyList())
    val runningTasks: StateFlow<List<TaskProgress>> = _runningTasks

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading

    init {
        loadTasks()
        observeRunningTasks()
    }

    /**
     * 加载所有任务
     */
    private fun loadTasks() {
        viewModelScope.launch {
            syncTaskRepository.getAllTasks().collect { tasks ->
                _allTasks.value = tasks
            }
        }
    }

    /**
     * 观察正在运行的任务
     */
    private fun observeRunningTasks() {
        viewModelScope.launch {
            // 轮询检查运行中的任务
            while (true) {
                try {
                    // 获取所有RUNNING状态的任务
                    val runningTasksList = _allTasks.value
                        .filter { it.lastSyncStatus == SyncStatus.RUNNING }
                        .mapNotNull { task ->
                            // 查询WorkManager中的工作状态
                            val workName = "${SyncWorker.WORK_NAME_PREFIX}${task.taskId}"
                            val workInfos = workManager.getWorkInfosForUniqueWork(workName).get()
                            
                            val workInfo = workInfos.firstOrNull()
                            
                            when (workInfo?.state) {
                                WorkInfo.State.RUNNING, WorkInfo.State.ENQUEUED -> {
                                    // 任务正在运行或排队中
                                    val progress = workInfo.progress.getInt(SyncWorker.KEY_PROGRESS, 0)
                                    val message = workInfo.progress.getString(SyncWorker.KEY_MESSAGE) ?: "正在同步..."
                                    
                                    TaskProgress(
                                        task = task,
                                        progress = progress,
                                        message = message
                                    )
                                }
                                WorkInfo.State.SUCCEEDED -> {
                                    // 任务已成功完成，更新状态
                                    syncTaskRepository.updateTaskSyncStatus(
                                        taskId = task.taskId,
                                        status = SyncStatus.SUCCESS
                                    )
                                    null
                                }
                                WorkInfo.State.FAILED -> {
                                    // 任务失败，更新状态
                                    syncTaskRepository.updateTaskSyncStatus(
                                        taskId = task.taskId,
                                        status = SyncStatus.FAILED
                                    )
                                    null
                                }
                                WorkInfo.State.CANCELLED -> {
                                    // 任务被取消，更新状态
                                    syncTaskRepository.updateTaskSyncStatus(
                                        taskId = task.taskId,
                                        status = SyncStatus.CANCELLED
                                    )
                                    null
                                }
                                WorkInfo.State.BLOCKED -> {
                                    // 任务被阻塞，继续显示为运行中
                                    TaskProgress(
                                        task = task,
                                        progress = 0,
                                        message = "等待中..."
                                    )
                                }
                                null -> {
                                    // 没有找到工作信息，可能是旧任务，保持当前状态
                                    null
                                }
                            }
                        }
                    
                    _runningTasks.value = runningTasksList
                } catch (e: Exception) {
                    // 忽略错误，继续轮询
                }
                
                // 每秒检查一次
                delay(1000)
            }
        }
    }

    /**
     * 刷新任务列表
     */
    fun refresh() {
        loadTasks()
    }

    /**
     * 取消同步任务
     * @param taskId 任务ID
     */
    fun cancelTask(taskId: String) {
        viewModelScope.launch {
            try {
                val workName = "${SyncWorker.WORK_NAME_PREFIX}$taskId"
                workManager.cancelUniqueWork(workName)

                // 立即更新本地状态为CANCELLED，提升UI响应速度
                syncTaskRepository.updateTaskSyncStatus(taskId, SyncStatus.CANCELLED)

                // 重新加载任务以刷新UI
                loadTasks()
            } catch (e: Exception) {
                // 忽略错误
            }
        }
    }

    /**
     * 暂停同步任务
     * 实际上是取消当前任务并标记为暂停状态
     * @param taskId 任务ID
     */
    fun pauseTask(taskId: String) {
        viewModelScope.launch {
            try {
                // 先更新状态为暂停
                syncTaskRepository.updateTaskSyncStatus(taskId, SyncStatus.PENDING)

                // 取消WorkManager任务
                val workName = "${SyncWorker.WORK_NAME_PREFIX}$taskId"
                workManager.cancelUniqueWork(workName)

                // 重新加载任务以刷新UI
                loadTasks()
            } catch (e: Exception) {
                // 忽略错误
            }
        }
    }

    /**
     * 恢复同步任务
     * 重新启动同步任务
     * @param taskId 任务ID
     */
    fun resumeTask(taskId: String) {
        viewModelScope.launch {
            try {
                val task = syncTaskRepository.getTaskById(taskId) ?: return@launch

                // 更新状态为运行中
                syncTaskRepository.updateTaskSyncStatus(taskId, SyncStatus.RUNNING)

                // 创建新的同步任务
                val workRequest = androidx.work.OneTimeWorkRequestBuilder<SyncWorker>()
                    .setInputData(androidx.work.workDataOf(SyncWorker.KEY_TASK_ID to taskId))
                    .build()

                workManager.enqueueUniqueWork(
                    "${SyncWorker.WORK_NAME_PREFIX}$taskId",
                    androidx.work.ExistingWorkPolicy.REPLACE,
                    workRequest
                )

                // 重新加载任务以刷新UI
                loadTasks()
            } catch (e: Exception) {
                // 忽略错误
            }
        }
    }
}

/**
 * 任务进度数据类
 */
data class TaskProgress(
    val task: SyncTask,
    val progress: Int,
    val message: String
)
