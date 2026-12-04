package com.sambasync.tool.data.local.dao

import androidx.room.*
import com.sambasync.tool.data.model.SyncLog
import com.sambasync.tool.data.model.SyncLogStatus
import kotlinx.coroutines.flow.Flow

private const val HISTORY_COLUMNS = "logId,taskName,userAlias,syncDirection,startTime,status,successFiles,failedFiles,skippedFiles,conflictCount,transferredBytes,detailMessage"

data class HistoryRun(
    val logId: String, val taskName: String, val userAlias: String, val syncDirection: String,
    val startTime: Long, val status: SyncLogStatus, val successFiles: Int, val failedFiles: Int,
    val skippedFiles: Int, val conflictCount: Int, val transferredBytes: Long, val detailMessage: String?
)

data class HistoryCounts(val total: Int, val attention: Int)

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
    @Query("SELECT * FROM sync_logs WHERE logId=:id")
    fun observeLog(id: String): Flow<SyncLog?>

    @Query("""UPDATE sync_logs SET detailMessage=:message WHERE logId=:id AND status IN ('STARTED','RUNNING')
        AND EXISTS (SELECT 1 FROM active_runs WHERE runId=:id AND generation=:generation AND phase!='CANCELLING')""")
    suspend fun markWaitingForNetwork(id: String, generation: Int, message: String)

    /**
     * 获取所有同步日志（按时间倒序）
     */
    @Query("SELECT * FROM sync_logs ORDER BY startTime DESC")
    fun getAllLogs(): Flow<List<SyncLog>>

    @Query("""SELECT (SELECT COUNT(*) FROM sync_logs) AS total,
        (SELECT COUNT(*) FROM sync_logs WHERE status IN ('WAITING','PARTIAL_SUCCESS','FAILED')) AS attention""")
    fun observeHistoryCounts(): Flow<HistoryCounts>

    // The former v8 list resolved equal timestamps in insertion (rowid) order.
    @Query("""SELECT l.* FROM sync_tasks t JOIN sync_logs l ON l.rowid=(
        SELECT h.rowid FROM sync_logs h WHERE h.taskId=t.taskId
        ORDER BY h.startTime DESC, h.rowid ASC LIMIT 1)""")
    fun observeLatestTaskLogs(): Flow<List<SyncLog>>

    @Query("SELECT $HISTORY_COLUMNS FROM sync_logs ORDER BY startTime DESC, logId DESC LIMIT :limit OFFSET :offset")
    fun observeHistoryPage(limit: Int, offset: Int): Flow<List<HistoryRun>>

    // Each branch uses (status,startTime,logId); SQLite merges the ordered results up to this page.
    @Query("""SELECT $HISTORY_COLUMNS FROM sync_logs WHERE status='WAITING'
        UNION ALL SELECT $HISTORY_COLUMNS FROM sync_logs WHERE status='PARTIAL_SUCCESS'
        UNION ALL SELECT $HISTORY_COLUMNS FROM sync_logs WHERE status='FAILED'
        ORDER BY startTime DESC, logId DESC LIMIT :limit OFFSET :offset""")
    fun observeAttentionPage(limit: Int, offset: Int): Flow<List<HistoryRun>>
    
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
    @Query("DELETE FROM sync_logs WHERE createTime < :beforeTime AND logId NOT IN (SELECT runId FROM active_runs)")
    suspend fun deleteLogsBeforeTime(beforeTime: Long)
    
    /**
     * 删除指定任务的所有日志
     */
    @Query("DELETE FROM sync_logs WHERE taskId = :taskId AND logId NOT IN (SELECT runId FROM active_runs)")
    suspend fun deleteLogsByTaskId(taskId: String)
    
    /**
     * 获取日志总数
     */
    @Query("SELECT COUNT(*) FROM sync_logs")
    suspend fun getLogCount(): Int
}
