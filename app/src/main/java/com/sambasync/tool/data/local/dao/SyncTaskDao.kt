package com.sambasync.tool.data.local.dao

import androidx.room.*
import com.sambasync.tool.data.model.SyncTask
import kotlinx.coroutines.flow.Flow

/**
 * 同步任务数据访问对象
 */
@Dao
interface SyncTaskDao {
    
    /**
     * 插入任务
     */
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertTask(task: SyncTask)
    
    /**
     * 更新任务
     */
    @Update
    suspend fun updateTask(task: SyncTask)
    
    /**
     * 删除任务
     */
    @Delete
    suspend fun deleteTask(task: SyncTask)
    
    /**
     * 根据ID删除任务
     */
    @Query("DELETE FROM sync_tasks WHERE taskId = :taskId")
    suspend fun deleteTaskById(taskId: String)
    
    /**
     * 根据ID查询任务
     */
    @Query("SELECT * FROM sync_tasks WHERE taskId = :taskId")
    suspend fun getTaskById(taskId: String): SyncTask?

    @Query("SELECT * FROM sync_tasks WHERE taskId=:taskId")
    fun observeTask(taskId: String): Flow<SyncTask?>
    
    /**
     * 获取所有任务（Flow）
     */
    @Query("SELECT * FROM sync_tasks ORDER BY createTime DESC")
    fun getAllTasks(): Flow<List<SyncTask>>
    
    /**
     * 获取所有任务（挂起函数）
     */
    @Query("SELECT * FROM sync_tasks ORDER BY createTime DESC")
    suspend fun getAllTasksList(): List<SyncTask>
    
    /**
     * 根据用户ID查询关联任务
     */
    @Query("SELECT * FROM sync_tasks WHERE associatedUserId = :userId")
    fun getTasksByUserId(userId: String): Flow<List<SyncTask>>
    
    /**
     * 根据触发模式查询任务
     */
    @Query("SELECT * FROM sync_tasks WHERE triggerMode = :triggerMode")
    suspend fun getTasksByTriggerMode(triggerMode: String): List<SyncTask>
    
    /**
     * 更新任务状态
     */
    @Query("UPDATE sync_tasks SET lastSyncStatus = :status, lastAttemptAt = CASE WHEN :status = 'PENDING' THEN :time ELSE lastAttemptAt END, updateTime = :updateTime WHERE taskId = :taskId")
    suspend fun updateTaskStatus(taskId: String, status: String, time: Long, updateTime: Long)

    @Query("UPDATE sync_tasks SET lastSyncStatus = :status, lastSuccessfulSyncAt = CASE WHEN :advance THEN :now ELSE lastSuccessfulSyncAt END WHERE taskId = :taskId")
    suspend fun finishRun(taskId: String, status: String, advance: Boolean, now: Long)

    @Query("UPDATE sync_tasks SET isEnabled = :enabled, updateTime = :now WHERE taskId = :taskId")
    suspend fun setEnabled(taskId: String, enabled: Boolean, now: Long): Int

    @Query("UPDATE sync_tasks SET localTreeUri=:uri,localGrantFlags=:flags,configRevision=configRevision+1 WHERE taskId=:id AND localTreeUri IS NULL AND localFolderPath=:old")
    suspend fun bindLegacy(id: String, old: String, uri: String, flags: Int): Int
    
    /**
     * 获取启用的定时任务
     */
    @Query("SELECT * FROM sync_tasks WHERE triggerMode = 'SCHEDULED' AND isEnabled = 1")
    suspend fun getEnabledScheduledTasks(): List<SyncTask>
    
    /**
     * 统计任务数量
     */
    @Query("SELECT COUNT(*) FROM sync_tasks")
    suspend fun getTaskCount(): Int
}
