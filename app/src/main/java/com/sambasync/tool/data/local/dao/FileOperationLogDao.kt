package com.sambasync.tool.data.local.dao

import androidx.room.*
import com.sambasync.tool.data.model.FileOperationLog
import com.sambasync.tool.data.model.FileOperationType
import kotlinx.coroutines.flow.Flow

/**
 * 文件操作日志数据访问对象
 */
@Dao
interface FileOperationLogDao {
    
    /**
     * 插入日志
     */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(log: FileOperationLog)
    
    /**
     * 批量插入日志
     */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(logs: List<FileOperationLog>)
    
    /**
     * 获取所有日志
     */
    @Query("SELECT * FROM file_operation_logs ORDER BY timestamp DESC LIMIT :limit")
    fun getAllLogs(limit: Int): Flow<List<FileOperationLog>>
    
    /**
     * 根据用户ID获取日志
     */
    @Query("SELECT * FROM file_operation_logs WHERE userId = :userId ORDER BY timestamp DESC LIMIT :limit")
    fun getLogsByUserId(userId: String, limit: Int): Flow<List<FileOperationLog>>
    
    /**
     * 根据操作类型获取日志
     */
    @Query("SELECT * FROM file_operation_logs WHERE operationType = :type ORDER BY timestamp DESC LIMIT :limit")
    fun getLogsByType(type: FileOperationType, limit: Int): Flow<List<FileOperationLog>>
    
    /**
     * 根据时间范围获取日志
     */
    @Query("SELECT * FROM file_operation_logs WHERE timestamp BETWEEN :startTime AND :endTime ORDER BY timestamp DESC")
    fun getLogsByTimeRange(startTime: Long, endTime: Long): Flow<List<FileOperationLog>>
    
    /**
     * 删除指定时间之前的日志
     */
    @Query("DELETE FROM file_operation_logs WHERE timestamp < :beforeTime")
    suspend fun deleteLogsBeforeTime(beforeTime: Long)
    
    /**
     * 删除指定用户的所有日志
     */
    @Query("DELETE FROM file_operation_logs WHERE userId = :userId")
    suspend fun deleteLogsByUserId(userId: String)
    
    /**
     * 清空所有日志
     */
    @Query("DELETE FROM file_operation_logs")
    suspend fun deleteAll()
    
    /**
     * 统计日志数量
     */
    @Query("SELECT COUNT(*) FROM file_operation_logs")
    suspend fun getLogCount(): Int
}
