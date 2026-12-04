package com.sambasync.tool.data.repository

import com.sambasync.tool.data.local.dao.UploadTaskDao
import com.sambasync.tool.data.model.UploadStatus
import com.sambasync.tool.data.model.UploadTask
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 上传任务数据仓库
 * 提供上传任务的数据访问接口
 */
@Singleton
class UploadTaskRepository @Inject constructor(
    private val uploadTaskDao: UploadTaskDao
) {
    suspend fun claim(id: String) = uploadTaskDao.claim(id, System.currentTimeMillis()) == 1
    suspend fun transition(id: String, expected: UploadStatus, next: UploadStatus, message: String? = null) =
        uploadTaskDao.transition(id, expected, next, message) == 1
    suspend fun submitIntent(id: String, hash: String) = uploadTaskDao.submitIntent(id, hash) == 1
    suspend fun finishVerified(id: String) = uploadTaskDao.finishVerified(id, System.currentTimeMillis()) == 1
    suspend fun requeue(id: String, reason: String) = uploadTaskDao.requeue(id, reason) == 1
    suspend fun unfinished() = uploadTaskDao.unfinished()
    /**
     * 插入上传任务
     */
    suspend fun insertTask(task: UploadTask) {
        uploadTaskDao.insert(task)
    }
    
    /**
     * 更新上传任务
     */
    suspend fun updateTask(task: UploadTask) {
        uploadTaskDao.update(task)
    }
    
    /**
     * 删除上传任务
     */
    suspend fun deleteTask(task: UploadTask) {
        uploadTaskDao.delete(task)
    }
    
    /**
     * 根据ID获取上传任务
     */
    suspend fun getTaskById(taskId: String): UploadTask? {
        return uploadTaskDao.getById(taskId)
    }
    
    /**
     * 根据ID获取上传任务（Flow）
     */
    fun getTaskByIdFlow(taskId: String): Flow<UploadTask?> {
        return uploadTaskDao.getByIdFlow(taskId)
    }
    
    /**
     * 获取所有上传任务
     */
    fun getAllTasks(): Flow<List<UploadTask>> {
        return uploadTaskDao.getAll()
    }
    
    /**
     * 根据状态获取上传任务
     */
    fun getTasksByStatus(status: UploadStatus): Flow<List<UploadTask>> {
        return uploadTaskDao.getByStatus(status)
    }
    
    /**
     * 获取待执行的上传任务
     */
    fun getPendingTasks(): Flow<List<UploadTask>> {
        return uploadTaskDao.getPendingTasks()
    }
    
    /**
     * 获取正在上传的任务
     */
    fun getUploadingTasks(): Flow<List<UploadTask>> {
        return uploadTaskDao.getUploadingTasks()
    }
    
    /**
     * 根据用户ID获取任务
     */
    fun getTasksByUserId(userId: String): Flow<List<UploadTask>> {
        return uploadTaskDao.getByUserId(userId)
    }
    
    /**
     * 更新任务状态
     */
    suspend fun updateTaskStatus(
        taskId: String, 
        status: UploadStatus, 
        errorMessage: String? = null
    ) {
        uploadTaskDao.updateStatus(taskId, status, errorMessage)
    }
    
    /**
     * 更新传输进度
     */
    suspend fun updateTaskProgress(
        taskId: String, 
        transferredBytes: Long, 
        speed: Long? = null
    ) {
        uploadTaskDao.updateProgress(taskId, transferredBytes, speed)
    }
    
    /**
     * 标记任务开始
     */
    suspend fun markTaskStarted(taskId: String) {
        uploadTaskDao.updateStartTime(taskId)
    }
    
    /**
     * 标记任务完成
     */
    suspend fun markTaskCompleted(taskId: String) {
        uploadTaskDao.updateEndTime(taskId)
    }
    
    /**
     * 增加重试次数
     */
    suspend fun incrementRetryCount(taskId: String) {
        uploadTaskDao.incrementRetryCount(taskId)
    }
    
    /**
     * 清除已完成的任务
     */
    suspend fun clearCompletedTasks() {
        uploadTaskDao.clearCompletedTasks()
    }
    
    /**
     * 清除所有任务
     */
    suspend fun clearAllTasks() {
        uploadTaskDao.clearAll()
    }
    
    /**
     * 获取任务统计
     */
    fun getTaskStatistics() = uploadTaskDao.getTaskStatistics()
}
