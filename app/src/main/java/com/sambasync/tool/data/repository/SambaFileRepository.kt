package com.sambasync.tool.data.repository

import android.util.Log
import com.sambasync.tool.core.samba.FileTransferService
import com.sambasync.tool.core.samba.SambaConnectionPool
import com.sambasync.tool.core.security.EncryptionService
import com.sambasync.tool.data.local.dao.SambaUserDao
import com.sambasync.tool.data.model.SmbFileInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Samba文件Repository
 * 封装文件浏览、上传下载逻辑
 */
@Singleton
class SambaFileRepository @Inject constructor(
    private val userDao: SambaUserDao,
    private val encryptionService: EncryptionService,
    private val connectionPool: SambaConnectionPool,
    private val fileTransferService: FileTransferService
) {
    
    /**
     * 列出远程目录文件
     */
    suspend fun listRemoteFiles(userId: String, remotePath: String): Flow<List<SmbFileInfo>> = withContext(Dispatchers.IO) {
        Log.d(TAG, "列出文件: userId=$userId, remotePath=$remotePath")
        val user = userDao.getUserById(userId) ?: throw Exception("用户不存在")
        Log.d(TAG, "用户信息: alias=${user.userAlias}, server=${user.serverAddress}, isAnonymous=${user.isAnonymous}")
        
        val password = user.passwordKey?.let { encryptionService.decryptPassword(it) }
        val context = connectionPool.getConnection(user, password)
        
        fileTransferService.listFiles(context, remotePath)
    }
    
    /**
     * 列出文件（别名方法，兼容旧代码）
     */
    suspend fun listFiles(userId: String, remotePath: String): List<SmbFileInfo> = withContext(Dispatchers.IO) {
        val user = userDao.getUserById(userId) ?: throw Exception("用户不存在")
        val password = user.passwordKey?.let { encryptionService.decryptPassword(it) }
        val context = connectionPool.getConnection(user, password)
        
        // 收集 Flow 结果到列表
        val fileList = mutableListOf<SmbFileInfo>()
        fileTransferService.listFiles(context, remotePath).collect { files ->
            fileList.clear()
            fileList.addAll(files)
        }
        fileList
    }
    
    /**
     * 上传文件
     */
    suspend fun uploadFile(
        userId: String,
        localFile: File,
        remotePath: String
    ): Flow<Long> = withContext(Dispatchers.IO) {
        val user = userDao.getUserById(userId) ?: throw Exception("用户不存在")
        val password = user.passwordKey?.let { encryptionService.decryptPassword(it) }
        val context = connectionPool.getConnection(user, password)
        
        fileTransferService.uploadFile(context, localFile, remotePath)
    }
    
    /**
     * 下载文件
     */
    suspend fun downloadFile(
        userId: String,
        remotePath: String,
        localFile: File
    ): Flow<Long> = withContext(Dispatchers.IO) {
        val user = userDao.getUserById(userId) ?: throw Exception("用户不存在")
        val password = user.passwordKey?.let { encryptionService.decryptPassword(it) }
        val context = connectionPool.getConnection(user, password)
        
        fileTransferService.downloadFile(context, remotePath, localFile)
    }
    
    /**
     * 删除文件
     */
    suspend fun deleteFile(userId: String, remotePath: String): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val user = userDao.getUserById(userId) ?: throw Exception("用户不存在")
            val password = user.passwordKey?.let { encryptionService.decryptPassword(it) }
            val context = connectionPool.getConnection(user, password)
            
            fileTransferService.deleteRemoteFile(context, remotePath)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
    
    /**
     * 创建文件夹
     */
    suspend fun createFolder(userId: String, remotePath: String): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val user = userDao.getUserById(userId) ?: throw Exception("用户不存在")
            val password = user.passwordKey?.let { encryptionService.decryptPassword(it) }
            val context = connectionPool.getConnection(user, password)

            fileTransferService.createRemoteFolder(context, remotePath)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * 重命名文件或文件夹
     * @param userId 用户ID
     * @param oldPath 原路径
     * @param newPath 新路径
     */
    suspend fun renameFile(userId: String, oldPath: String, newPath: String): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val user = userDao.getUserById(userId) ?: throw Exception("用户不存在")
            val password = user.passwordKey?.let { encryptionService.decryptPassword(it) }
            val context = connectionPool.getConnection(user, password)

            fileTransferService.renameRemoteFile(context, oldPath, newPath)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
    
    companion object {
        private const val TAG = "SambaFileRepository"
    }
}
