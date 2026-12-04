package com.sambasync.tool.data.local.dao

import androidx.room.*
import com.sambasync.tool.data.model.UploadStatus
import com.sambasync.tool.data.model.UploadTask
import kotlinx.coroutines.flow.Flow

/**
 * 上传任务数据访问对象
 */
@Dao
interface UploadTaskDao {
    @Query("UPDATE upload_tasks SET status='UPLOADING', startTime=COALESCE(startTime,:now), transferredBytes=0, errorMessage=NULL WHERE taskId=:id AND status IN ('PENDING','UPLOADING')")
    suspend fun claim(id: String, now: Long): Int

    @Query("UPDATE upload_tasks SET status=:next, errorMessage=:message WHERE taskId=:id AND status=:expected")
    suspend fun transition(id: String, expected: UploadStatus, next: UploadStatus, message: String?): Int

    @Query("UPDATE upload_tasks SET commitIntent=1, sourceSha256=:hash WHERE taskId=:id AND status='UPLOADING'")
    suspend fun submitIntent(id: String, hash: String): Int

    @Query("UPDATE upload_tasks SET status='SUCCESS', endTime=:now, transferredBytes=fileSize, errorMessage=NULL WHERE taskId=:id AND commitIntent=1")
    suspend fun finishVerified(id: String, now: Long): Int

    @Query("UPDATE upload_tasks SET status='PENDING', retryCount=retryCount+1, errorMessage=:reason WHERE taskId=:id AND status='UPLOADING' AND retryCount < maxRetries")
    suspend fun requeue(id: String, reason: String): Int

    @Query("SELECT * FROM upload_tasks WHERE status IN ('PENDING','UPLOADING')")
    suspend fun unfinished(): List<UploadTask>
    
    /**
     * 插入上传任务
     */
    @Insert
    suspend fun insert(task: UploadTask)
    
    /**
     * 更新上传任务
     */
    @Update
    suspend fun update(task: UploadTask)
    
    /**
     * 删除上传任务
     */
    @Delete
    suspend fun delete(task: UploadTask)
    
    /**
     * 根据ID获取上传任务
     */
    @Query("SELECT * FROM upload_tasks WHERE taskId = :taskId")
    suspend fun getById(taskId: String): UploadTask?
    
    /**
     * 根据ID获取上传任务（Flow）
     */
    @Query("SELECT * FROM upload_tasks WHERE taskId = :taskId")
    fun getByIdFlow(taskId: String): Flow<UploadTask?>
    
    /**
     * 获取所有上传任务
     */
    @Query("SELECT * FROM upload_tasks ORDER BY createTime DESC")
    fun getAll(): Flow<List<UploadTask>>
    
    /**
     * 根据状态获取上传任务
     */
    @Query("SELECT * FROM upload_tasks WHERE status = :status ORDER BY createTime DESC")
    fun getByStatus(status: UploadStatus): Flow<List<UploadTask>>
    
    /**
     * 获取待执行的上传任务
     */
    @Query("SELECT * FROM upload_tasks WHERE status = 'PENDING' ORDER BY createTime ASC")
    fun getPendingTasks(): Flow<List<UploadTask>>
    
    /**
     * 获取正在上传的任务
     */
    @Query("SELECT * FROM upload_tasks WHERE status = 'UPLOADING'")
    fun getUploadingTasks(): Flow<List<UploadTask>>
    
    /**
     * 更新任务状态
     */
    @Query("UPDATE upload_tasks SET status = :status, errorMessage = :errorMessage WHERE taskId = :taskId")
    suspend fun updateStatus(taskId: String, status: UploadStatus, errorMessage: String? = null)
    
    /**
     * 更新传输进度
     */
    @Query("UPDATE upload_tasks SET transferredBytes = :transferredBytes, uploadSpeed = :speed WHERE taskId = :taskId AND status = 'UPLOADING'")
    suspend fun updateProgress(taskId: String, transferredBytes: Long, speed: Long? = null)
    
    /**
     * 更新开始时间
     */
    @Query("UPDATE upload_tasks SET startTime = :startTime, status = 'UPLOADING' WHERE taskId = :taskId")
    suspend fun updateStartTime(taskId: String, startTime: Long = System.currentTimeMillis())
    
    /**
     * 更新结束时间
     */
    @Query("UPDATE upload_tasks SET endTime = :endTime WHERE taskId = :taskId")
    suspend fun updateEndTime(taskId: String, endTime: Long = System.currentTimeMillis())
    
    /**
     * 增加重试次数
     */
    @Query("UPDATE upload_tasks SET retryCount = retryCount + 1 WHERE taskId = :taskId")
    suspend fun incrementRetryCount(taskId: String)
    
    /**
     * 清除已完成的任务（成功或取消的）
     */
    @Query("DELETE FROM upload_tasks WHERE status IN ('SUCCESS', 'CANCELLED')")
    suspend fun clearCompletedTasks()
    
    /**
     * 清除所有任务
     */
    @Query("DELETE FROM upload_tasks")
    suspend fun clearAll()
    
    /**
     * 获取任务统计
     */
    @Query("""
        SELECT 
            COUNT(CASE WHEN status = 'PENDING' THEN 1 END) as pendingCount,
            COUNT(CASE WHEN status = 'UPLOADING' THEN 1 END) as uploadingCount,
            COUNT(CASE WHEN status = 'PAUSED' THEN 1 END) as pausedCount,
            COUNT(CASE WHEN status = 'SUCCESS' THEN 1 END) as successCount,
            COUNT(CASE WHEN status = 'FAILED' THEN 1 END) as failedCount
        FROM upload_tasks
    """)
    fun getTaskStatistics(): Flow<TaskStatistics>
    
    /**
     * 根据用户ID获取任务
     */
    @Query("SELECT * FROM upload_tasks WHERE userId = :userId ORDER BY createTime DESC")
    fun getByUserId(userId: String): Flow<List<UploadTask>>
}

/**
 * 任务统计数据
 */
data class TaskStatistics(
    val pendingCount: Int,
    val uploadingCount: Int,
    val pausedCount: Int,
    val successCount: Int,
    val failedCount: Int
)
