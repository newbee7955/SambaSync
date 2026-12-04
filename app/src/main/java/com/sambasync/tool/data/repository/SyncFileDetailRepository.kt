package com.sambasync.tool.data.repository

import com.sambasync.tool.data.local.dao.SyncFileDetailDao
import com.sambasync.tool.data.local.dao.SyncFileDetailStatistics
import com.sambasync.tool.data.model.SyncFileDetail
import com.sambasync.tool.data.model.SyncFileResult
import com.sambasync.tool.data.model.SyncOperationType
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 同步文件明细仓库
 */
@Singleton
class SyncFileDetailRepository @Inject constructor(
    private val syncFileDetailDao: SyncFileDetailDao
) {
    
    /**
     * 插入文件明细
     */
    suspend fun insertDetail(detail: SyncFileDetail): Result<Unit> {
        return try {
            syncFileDetailDao.insert(detail)
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
    
    /**
     * 批量插入文件明细
     */
    suspend fun insertDetails(details: List<SyncFileDetail>): Result<Unit> {
        return try {
            syncFileDetailDao.insertAll(details)
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
    
    /**
     * 更新文件明细
     */
    suspend fun updateDetail(detail: SyncFileDetail): Result<Unit> {
        return try {
            syncFileDetailDao.update(detail)
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
    
    /**
     * 根据同步日志ID获取文件明细
     */
    fun getDetailsBySyncLogId(syncLogId: String): Flow<List<SyncFileDetail>> {
        return syncFileDetailDao.getDetailsBySyncLogId(syncLogId)
    }

    fun observeDetailPage(id: String, limit: Int, offset: Int) =
        syncFileDetailDao.observeDetailPage(id, limit, offset)

    fun observeDetailCount(id: String) = syncFileDetailDao.observeDetailCount(id)
    
    /**
     * 根据任务ID获取文件明细
     */
    fun getDetailsByTaskId(taskId: String): Flow<List<SyncFileDetail>> {
        return syncFileDetailDao.getDetailsByTaskId(taskId)
    }
    
    /**
     * 根据操作类型筛选文件明细
     */
    fun getDetailsByType(syncLogId: String, operationType: SyncOperationType): Flow<List<SyncFileDetail>> {
        return syncFileDetailDao.getDetailsByTypeAndLogId(syncLogId, operationType)
    }
    
    /**
     * 根据结果筛选文件明细
     */
    fun getDetailsByResult(syncLogId: String, result: SyncFileResult): Flow<List<SyncFileDetail>> {
        return syncFileDetailDao.getDetailsByResultAndLogId(syncLogId, result)
    }
    
    /**
     * 获取同步日志的统计信息
     */
    suspend fun getStatisticsBySyncLogId(syncLogId: String): Result<SyncFileDetailStatistics?> {
        return try {
            val statistics = syncFileDetailDao.getStatisticsBySyncLogId(syncLogId)
            Result.success(statistics)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
    
    /**
     * 搜索文件明细
     */
    fun searchDetails(syncLogId: String, keyword: String): Flow<List<SyncFileDetail>> {
        return syncFileDetailDao.searchDetailsByFileName(syncLogId, keyword)
    }
    
    /**
     * 删除同步日志的所有文件明细
     */
    suspend fun deleteDetailsBySyncLogId(syncLogId: String): Result<Unit> {
        return try {
            syncFileDetailDao.deleteDetailsBySyncLogId(syncLogId)
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
    
    /**
     * 删除任务的所有文件明细
     */
    suspend fun deleteDetailsByTaskId(taskId: String): Result<Unit> {
        return try {
            syncFileDetailDao.deleteDetailsByTaskId(taskId)
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
    
    /**
     * 清理旧的文件明细
     */
    suspend fun cleanOldDetails(daysToKeep: Int): Result<Unit> {
        return try {
            val beforeTime = System.currentTimeMillis() - (daysToKeep * 24 * 60 * 60 * 1000L)
            syncFileDetailDao.deleteDetailsBeforeTime(beforeTime)
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
