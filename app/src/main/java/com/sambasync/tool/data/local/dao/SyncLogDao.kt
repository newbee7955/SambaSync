package com.sambasync.tool.data.local.dao

import androidx.room.*
import com.sambasync.tool.data.model.SyncLog
import com.sambasync.tool.data.model.SyncLogStatus
import kotlinx.coroutines.flow.Flow

/**
 * 同步日志DAO
 */
@Dao
interface SyncLogDao {
    
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(log: SyncLog)
    
    @Update
    suspend fun update(log: SyncLog)
    
    @Delete
    suspend fun delete(log: SyncLog)
    
    @Query("SELECT * FROM sync_logs WHERE logId = :logId")
    suspend fun getLogById(logId: String): SyncLog?

    /**
     * 获取所有同步日志（按时间倒序）
     */
    @Query("SELECT * FROM sync_logs ORDER BY startTime DESC")
    fun getAllLogs(): Flow<List<SyncLog>>
    
    /**
     * 根据任务ID获取日志
     */
    @Query("SELECT * FROM sync_logs WHERE taskId = :taskId ORDER BY startTime DESC")
    fun getLogsByTaskId(taskId: String): Flow<List<SyncLog>>
    
    /**
     * 根据用户ID获取日志
     */
    @Query("SELECT * FROM sync_logs WHERE userId = :userId ORDER BY startTime DESC")
    fun getLogsByUserId(userId: String): Flow<List<SyncLog>>
    
    /**
     * 根据状态获取日志
     */
    @Query("SELECT * FROM sync_logs WHERE status = :status ORDER BY startTime DESC")
    fun getLogsByStatus(status: SyncLogStatus): Flow<List<SyncLog>>
    
    /**
     * 获取时间范围内的日志
     */
    @Query("SELECT * FROM sync_logs WHERE startTime BETWEEN :startTime AND :endTime ORDER BY startTime DESC")
    suspend fun getLogsByTimeRange(startTime: Long, endTime: Long): List<SyncLog>
    
    /**
     * 删除指定时间之前的日志
     */
    @Query("DELETE FROM sync_logs WHERE createTime < :beforeTime")
    suspend fun deleteLogsBeforeTime(beforeTime: Long)
    
    /**
     * 删除指定任务的所有日志
     */
    @Query("DELETE FROM sync_logs WHERE taskId = :taskId")
    suspend fun deleteLogsByTaskId(taskId: String)
    
    /**
     * 获取日志总数
     */
    @Query("SELECT COUNT(*) FROM sync_logs")
    suspend fun getLogCount(): Int
}
