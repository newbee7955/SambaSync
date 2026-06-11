package com.sambasync.tool.data.repository

import com.sambasync.tool.data.local.dao.SyncTaskDao
import com.sambasync.tool.data.model.SyncTask
import com.sambasync.tool.data.model.SyncStatus
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 同步任务仓库
 * 统一管理同步任务的数据访问
 */
@Singleton
class SyncTaskRepository @Inject constructor(
    private val syncTaskDao: SyncTaskDao
) {
    
    /**
     * 获取所有任务
     */
    fun getAllTasks(): Flow<List<SyncTask>> {
        return syncTaskDao.getAllTasks()
    }

    suspend fun getAllTasksList(): List<SyncTask> {
        return syncTaskDao.getAllTasksList()
    }
    
    /**
     * 根据ID获取任务
     */
    suspend fun getTaskById(taskId: String): SyncTask? {
        return syncTaskDao.getTaskById(taskId)
    }
    
    /**
     * 根据用户ID获取任务列表
     */
    fun getTasksByUserId(userId: String): Flow<List<SyncTask>> {
        return syncTaskDao.getTasksByUserId(userId)
    }
    
    /**
     * 添加任务
     */
    suspend fun addTask(task: SyncTask): Result<String> {
        return try {
            val taskWithTimestamp = task.copy(
                createTime = System.currentTimeMillis(),
                updateTime = System.currentTimeMillis()
            )
            syncTaskDao.insertTask(taskWithTimestamp)
            Result.success(task.taskId)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
    
    /**
     * 更新任务
     */
    suspend fun updateTask(task: SyncTask): Result<Unit> {
        return try {
            val updatedTask = task.copy(updateTime = System.currentTimeMillis())
            syncTaskDao.updateTask(updatedTask)
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
    
    /**
     * 删除任务
     */
    suspend fun deleteTask(task: SyncTask): Result<Unit> {
        return try {
            syncTaskDao.deleteTask(task)
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
    
    /**
     * 根据ID删除任务
     */
    suspend fun deleteTaskById(taskId: String): Result<Unit> {
        return try {
            syncTaskDao.deleteTaskById(taskId)
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
    
    /**
     * 更新任务同步状态
     */
    suspend fun updateTaskSyncStatus(
        taskId: String,
        status: SyncStatus,
        time: Long = System.currentTimeMillis()
    ): Result<Unit> {
        return try {
            syncTaskDao.updateTaskStatus(
                taskId = taskId,
                status = status.name,
                time = time,
                updateTime = System.currentTimeMillis()
            )
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
    
    /**
     * 获取已启用的定时任务
     */
    suspend fun getEnabledScheduledTasks(): List<SyncTask> {
        return syncTaskDao.getEnabledScheduledTasks()
    }
    
    /**
     * 获取任务数量
     */
    suspend fun getTaskCount(): Int {
        return syncTaskDao.getTaskCount()
    }
    
    /**
     * 启用/禁用任务
     */
    suspend fun setTaskEnabled(taskId: String, enabled: Boolean): Result<Unit> {
        return try {
            val task = syncTaskDao.getTaskById(taskId)
            if (task != null) {
                val updatedTask = task.copy(
                    isEnabled = enabled,
                    updateTime = System.currentTimeMillis()
                )
                syncTaskDao.updateTask(updatedTask)
                Result.success(Unit)
            } else {
                Result.failure(Exception("Task not found"))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
