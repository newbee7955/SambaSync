package com.sambasync.tool.data.repository

import com.sambasync.tool.data.local.dao.SyncTaskDao
import com.sambasync.tool.data.model.SyncTask
import com.sambasync.tool.data.model.SyncStatus
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject
import javax.inject.Singleton
import androidx.room.withTransaction
import com.sambasync.tool.data.local.AppDatabase
import com.sambasync.tool.core.sync.TaskPublicationFence

/**
 * 同步任务仓库
 * 统一管理同步任务的数据访问
 */
@Singleton
class SyncTaskRepository @Inject constructor(
    private val syncTaskDao: SyncTaskDao,
    private val db: AppDatabase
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

    fun observeTask(taskId: String) = syncTaskDao.observeTask(taskId)
    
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
            db.withTransaction {
                val existing = syncTaskDao.getTaskById(task.taskId)
                if (existing == null) syncTaskDao.insertTask(taskWithTimestamp)
                else require(existing.samePlanAs(task) && existing.taskName == task.taskName) { "同一任务已保存，请重新打开" }
            }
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
            TaskPublicationFence.protect(task.taskId) {
                db.withTransaction {
                    val old = requireNotNull(syncTaskDao.getTaskById(task.taskId)) { "该任务已被移除" }
                    require(old.configRevision == task.configRevision) { "任务已在其他页面修改，请重新打开" }
                    syncTaskDao.updateTask(task.copy(
                        configRevision = if (old.samePlanAs(task)) old.configRevision else old.configRevision + 1,
                        lastSyncStatus = old.lastSyncStatus, lastSyncTime = old.lastSyncTime,
                        lastAttemptAt = old.lastAttemptAt, lastSuccessfulSyncAt = old.lastSuccessfulSyncAt,
                        createTime = old.createTime, updateTime = System.currentTimeMillis()
                    ))
                }
            }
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
            removeConfiguration(task.taskId)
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
            removeConfiguration(taskId)
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
    
    private suspend fun removeConfiguration(id: String) = TaskPublicationFence.protect(id) {
        db.withTransaction {
            syncTaskDao.deleteTaskById(id)
            db.runDao().clearBaseline(id)
            db.fileSnapshotDao().deleteByTaskId(id)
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
            if (TaskPublicationFence.protect(taskId) { syncTaskDao.setEnabled(taskId, enabled, System.currentTimeMillis()) } == 1) {
                Result.success(Unit)
            } else {
                Result.failure(Exception("Task not found"))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}

internal fun SyncTask.samePlanAs(other: SyncTask): Boolean =
    associatedUserId == other.associatedUserId && (localTreeUri ?: localFolderPath) == (other.localTreeUri ?: other.localFolderPath) &&
        remoteFolderPath == other.remoteFolderPath && syncDirection == other.syncDirection &&
        compareStrategy == other.compareStrategy && conflictStrategy == other.conflictStrategy &&
        deleteSyncEnabled == other.deleteSyncEnabled && incrementalSyncEnabled == other.incrementalSyncEnabled &&
        fileFilterRules == other.fileFilterRules
