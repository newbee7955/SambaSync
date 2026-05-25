package com.sambasync.tool.data.local.dao

import androidx.room.*
import com.sambasync.tool.data.model.FileSnapshot
import com.sambasync.tool.data.model.FileLocation
import kotlinx.coroutines.flow.Flow

/**
 * 文件快照DAO
 */
@Dao
interface FileSnapshotDao {
    
    /**
     * 插入单个快照
     */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(snapshot: FileSnapshot)
    
    /**
     * 批量插入快照
     */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(snapshots: List<FileSnapshot>)
    
    /**
     * 更新快照
     */
    @Update
    suspend fun update(snapshot: FileSnapshot)
    
    /**
     * 删除快照
     */
    @Delete
    suspend fun delete(snapshot: FileSnapshot)
    
    /**
     * 根据ID删除快照
     */
    @Query("DELETE FROM file_snapshots WHERE snapshotId = :snapshotId")
    suspend fun deleteById(snapshotId: String)
    
    /**
     * 删除指定任务的所有快照
     */
    @Query("DELETE FROM file_snapshots WHERE taskId = :taskId")
    suspend fun deleteByTaskId(taskId: String)
    
    /**
     * 获取指定任务的所有快照
     */
    @Query("SELECT * FROM file_snapshots WHERE taskId = :taskId AND isDeleted = 0")
    fun getSnapshotsByTaskId(taskId: String): Flow<List<FileSnapshot>>
    
    /**
     * 获取指定任务和位置的所有快照
     */
    @Query("SELECT * FROM file_snapshots WHERE taskId = :taskId AND location = :location AND isDeleted = 0")
    suspend fun getSnapshotsByTaskIdAndLocation(taskId: String, location: FileLocation): List<FileSnapshot>
    
    /**
     * 根据文件路径获取快照
     */
    @Query("SELECT * FROM file_snapshots WHERE taskId = :taskId AND filePath = :filePath")
    suspend fun getSnapshotByPath(taskId: String, filePath: String): FileSnapshot?
    
    /**
     * 标记文件为已删除
     */
    @Query("UPDATE file_snapshots SET isDeleted = 1 WHERE taskId = :taskId AND filePath = :filePath")
    suspend fun markAsDeleted(taskId: String, filePath: String)
    
    /**
     * 获取快照总数
     */
    @Query("SELECT COUNT(*) FROM file_snapshots WHERE taskId = :taskId AND isDeleted = 0")
    suspend fun getSnapshotCount(taskId: String): Int
    
    /**
     * 清理旧快照（保留最近的N条）
     */
    @Query("""
        DELETE FROM file_snapshots 
        WHERE snapshotId NOT IN (
            SELECT snapshotId FROM file_snapshots 
            WHERE taskId = :taskId 
            ORDER BY syncTime DESC 
            LIMIT :keepCount
        ) AND taskId = :taskId
    """)
    suspend fun cleanOldSnapshots(taskId: String, keepCount: Int = 1000)
}
