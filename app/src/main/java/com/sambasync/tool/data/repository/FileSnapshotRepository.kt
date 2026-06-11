package com.sambasync.tool.data.repository

import com.sambasync.tool.data.local.dao.FileSnapshotDao
import com.sambasync.tool.data.model.FileSnapshot
import com.sambasync.tool.data.model.FileLocation
import com.sambasync.tool.data.model.FileChange
import com.sambasync.tool.data.model.FileChangeType
import kotlinx.coroutines.flow.Flow
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 文件快照Repository
 * 管理文件快照，实现增量同步
 */
@Singleton
class FileSnapshotRepository @Inject constructor(
    private val fileSnapshotDao: FileSnapshotDao
) {
    
    /**
     * 保存文件快照
     */
    suspend fun saveSnapshot(snapshot: FileSnapshot) {
        fileSnapshotDao.insert(snapshot)
    }
    
    /**
     * 批量保存快照
     */
    suspend fun saveSnapshots(snapshots: List<FileSnapshot>) {
        fileSnapshotDao.insertAll(snapshots)
    }
    
    /**
     * 获取任务的所有快照
     */
    fun getSnapshotsByTaskId(taskId: String): Flow<List<FileSnapshot>> {
        return fileSnapshotDao.getSnapshotsByTaskId(taskId)
    }

    /**
     * 获取任务指定位置的快照
     */
    suspend fun getSnapshotsByTaskIdAndLocation(
        taskId: String,
        location: FileLocation
    ): List<FileSnapshot> {
        return fileSnapshotDao.getSnapshotsByTaskIdAndLocation(taskId, location)
    }
    
    /**
     * 根据文件路径获取快照
     */
    suspend fun getSnapshotByPath(taskId: String, filePath: String): FileSnapshot? {
        return fileSnapshotDao.getSnapshotByPath(taskId, filePath)
    }
    
    /**
     * 检测文件变更
     * @param taskId 任务ID
     * @param currentFiles 当前文件列表
     * @param location 文件位置
     * @return 文件变更列表
     */
    suspend fun detectChanges(
        taskId: String,
        currentFiles: List<FileSnapshot>,
        location: FileLocation
    ): List<FileChange> {
        // 获取之前的快照
        val previousSnapshots = fileSnapshotDao.getSnapshotsByTaskIdAndLocation(taskId, location)
        val previousMap = previousSnapshots.associateBy { it.filePath }
        val currentMap = currentFiles.associateBy { it.filePath }
        
        val changes = mutableListOf<FileChange>()
        
        // 检测新增和修改的文件
        currentFiles.forEach { current ->
            val previous = previousMap[current.filePath]
            
            val changeType = when {
                previous == null -> FileChangeType.ADDED
                isFileModified(previous, current) -> FileChangeType.MODIFIED
                else -> FileChangeType.UNCHANGED
            }
            
            if (changeType != FileChangeType.UNCHANGED) {
                changes.add(
                    FileChange(
                        filePath = current.filePath,
                        changeType = changeType,
                        currentSnapshot = current,
                        previousSnapshot = previous
                    )
                )
            }
        }
        
        // 检测删除的文件
        previousSnapshots.forEach { previous ->
            if (!currentMap.containsKey(previous.filePath) && !previous.isDeleted) {
                changes.add(
                    FileChange(
                        filePath = previous.filePath,
                        changeType = FileChangeType.DELETED,
                        currentSnapshot = null,
                        previousSnapshot = previous
                    )
                )
            }
        }
        
        return changes
    }
    
    /**
     * 判断文件是否被修改
     */
    private fun isFileModified(previous: FileSnapshot, current: FileSnapshot): Boolean {
        // 如果是目录，只比较名称
        if (current.isDirectory) {
            return false
        }
        
        // 优先比较MD5
        if (previous.md5Checksum != null && current.md5Checksum != null) {
            return previous.md5Checksum != current.md5Checksum
        }
        
        // 比较文件大小
        if (previous.fileSize != current.fileSize) {
            return true
        }
        
        // 比较修改时间（容忍2秒误差）
        val timeDiff = kotlin.math.abs(previous.lastModified - current.lastModified)
        return timeDiff > 2000
    }
    
    /**
     * 标记文件为已删除
     */
    suspend fun markAsDeleted(taskId: String, filePath: String) {
        fileSnapshotDao.markAsDeleted(taskId, filePath)
    }
    
    /**
     * 删除任务的所有快照
     */
    suspend fun deleteByTaskId(taskId: String) {
        fileSnapshotDao.deleteByTaskId(taskId)
    }
    
    /**
     * 清理旧快照
     */
    suspend fun cleanOldSnapshots(taskId: String, keepCount: Int = 1000) {
        fileSnapshotDao.cleanOldSnapshots(taskId, keepCount)
    }
    
    /**
     * 生成快照ID
     */
    fun generateSnapshotId(taskId: String, filePath: String): String {
        val input = "$taskId:$filePath"
        val md5 = MessageDigest.getInstance("MD5")
        val digest = md5.digest(input.toByteArray())
        return digest.joinToString("") { "%02x".format(it) }
    }
}
