package com.sambasync.tool.data.local.dao

import androidx.room.*
import com.sambasync.tool.data.model.SyncFileDetail
import com.sambasync.tool.data.model.SyncFileResult
import com.sambasync.tool.data.model.SyncOperationType
import kotlinx.coroutines.flow.Flow

/**
 * 同步文件明细DAO
 */
@Dao
interface SyncFileDetailDao {
    
    /**
     * 插入文件明细
     */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(detail: SyncFileDetail)
    
    /**
     * 批量插入文件明细
     */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(details: List<SyncFileDetail>)
    
    /**
     * 更新文件明细
     */
    @Update
    suspend fun update(detail: SyncFileDetail)
    
    /**
     * 删除文件明细
     */
    @Delete
    suspend fun delete(detail: SyncFileDetail)
    
    /**
     * 根据同步日志ID获取所有文件明细
     */
    @Query("SELECT * FROM sync_file_details WHERE syncLogId = :syncLogId ORDER BY startTime ASC")
    fun getDetailsBySyncLogId(syncLogId: String): Flow<List<SyncFileDetail>>

    @Query("SELECT * FROM sync_file_details WHERE syncLogId=:syncLogId ORDER BY startTime, detailId LIMIT :limit OFFSET :offset")
    fun observeDetailPage(syncLogId: String, limit: Int, offset: Int): Flow<List<SyncFileDetail>>

    @Query("SELECT COUNT(*) FROM sync_file_details WHERE syncLogId=:syncLogId")
    fun observeDetailCount(syncLogId: String): Flow<Int>
    
    /**
     * 根据任务ID获取所有文件明细
     */
    @Query("SELECT * FROM sync_file_details WHERE taskId = :taskId ORDER BY startTime DESC")
    fun getDetailsByTaskId(taskId: String): Flow<List<SyncFileDetail>>
    
    /**
     * 根据同步日志ID和操作类型获取文件明细
     */
    @Query("SELECT * FROM sync_file_details WHERE syncLogId = :syncLogId AND operationType = :operationType ORDER BY startTime ASC")
    fun getDetailsByTypeAndLogId(syncLogId: String, operationType: SyncOperationType): Flow<List<SyncFileDetail>>
    
    /**
     * 根据同步日志ID和结果获取文件明细
     */
    @Query("SELECT * FROM sync_file_details WHERE syncLogId = :syncLogId AND result = :result ORDER BY startTime ASC")
    fun getDetailsByResultAndLogId(syncLogId: String, result: SyncFileResult): Flow<List<SyncFileDetail>>
    
    /**
     * 获取同步日志的文件统计
     */
    @Query("""
        SELECT 
            COUNT(*) as totalFiles,
            SUM(CASE WHEN operationType = 'UPLOAD' AND result = 'SUCCESS' THEN 1 ELSE 0 END) as uploadedFiles,
            SUM(CASE WHEN operationType = 'DOWNLOAD' AND result = 'SUCCESS' THEN 1 ELSE 0 END) as downloadedFiles,
            SUM(CASE WHEN (operationType = 'DELETE_LOCAL' OR operationType = 'DELETE_REMOTE') AND result = 'SUCCESS' THEN 1 ELSE 0 END) as deletedFiles,
            SUM(CASE WHEN result = 'SKIPPED' THEN 1 ELSE 0 END) as skippedFiles,
            SUM(CASE WHEN result = 'FAILED' THEN 1 ELSE 0 END) as failedFiles,
            SUM(CASE WHEN result = 'CONFLICT' THEN 1 ELSE 0 END) as conflictFiles,
            SUM(fileSize) as totalBytes,
            COALESCE(SUM(CASE WHEN result = 'SUCCESS' AND operationType IN ('UPLOAD','DOWNLOAD','UPDATE_LOCAL','UPDATE_REMOTE') THEN fileSize ELSE 0 END),0) as transferredBytes
        FROM sync_file_details 
        WHERE syncLogId = :syncLogId
    """)
    suspend fun getStatisticsBySyncLogId(syncLogId: String): SyncFileDetailStatistics?
    
    /**
     * 删除指定同步日志的所有文件明细
     */
    @Query("DELETE FROM sync_file_details WHERE syncLogId = :syncLogId")
    suspend fun deleteDetailsBySyncLogId(syncLogId: String)
    
    /**
     * 删除指定任务的所有文件明细
     */
    @Query("DELETE FROM sync_file_details WHERE taskId = :taskId")
    suspend fun deleteDetailsByTaskId(taskId: String)
    
    /**
     * 删除指定时间之前的文件明细
     */
    @Query("DELETE FROM sync_file_details WHERE createTime < :beforeTime")
    suspend fun deleteDetailsBeforeTime(beforeTime: Long)
    
    /**
     * 获取文件明细总数
     */
    @Query("SELECT COUNT(*) FROM sync_file_details")
    suspend fun getDetailCount(): Int
    
    /**
     * 搜索文件明细（按文件名）
     */
    @Query("SELECT * FROM sync_file_details WHERE syncLogId = :syncLogId AND fileName LIKE '%' || :keyword || '%' ORDER BY startTime ASC")
    fun searchDetailsByFileName(syncLogId: String, keyword: String): Flow<List<SyncFileDetail>>
}

/**
 * 文件明细统计数据类
 * 用于接收统计查询结果
 */
data class SyncFileDetailStatistics(
    val totalFiles: Int,
    val uploadedFiles: Int,
    val downloadedFiles: Int,
    val deletedFiles: Int,
    val skippedFiles: Int,
    val failedFiles: Int,
    val conflictFiles: Int,
    val totalBytes: Long,
    val transferredBytes: Long
)
