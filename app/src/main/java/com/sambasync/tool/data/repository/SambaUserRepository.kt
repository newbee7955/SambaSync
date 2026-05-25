package com.sambasync.tool.data.repository

import com.google.gson.Gson
import com.sambasync.tool.core.security.EncryptionService
import com.sambasync.tool.core.samba.SambaConnectionPool
import com.sambasync.tool.data.local.dao.SambaUserDao
import com.sambasync.tool.data.model.ConnectionTestResult
import com.sambasync.tool.data.model.SambaUser
import com.sambasync.tool.data.model.SambaUserExport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Samba用户配置Repository
 * 封装数据访问逻辑，协调本地数据库、加密存储和Samba连接
 */
@Singleton
class SambaUserRepository @Inject constructor(
    private val userDao: SambaUserDao,
    private val encryptionService: EncryptionService,
    private val connectionPool: SambaConnectionPool,
    private val gson: Gson
) {
    
    /**
     * 获取所有用户配置
     */
    fun getAllUsers(): Flow<List<SambaUser>> = userDao.getAllUsers()
    
    /**
     * 获取所有启用的用户配置
     */
    fun getEnabledUsers(): Flow<List<SambaUser>> = userDao.getEnabledUsers()
    
    /**
     * 根据ID获取用户配置
     */
    suspend fun getUserById(userId: String): SambaUser? = userDao.getUserById(userId)
    
    /**
     * 搜索用户配置
     */
    fun searchUsers(keyword: String): Flow<List<SambaUser>> = userDao.searchUsers(keyword)
    
    /**
     * 添加用户配置
     * @param user 用户配置
     * @param password 明文密码（如果需要）
     */
    suspend fun addUser(user: SambaUser, password: String?): Result<String> = withContext(Dispatchers.IO) {
        try {
            // 如果不是匿名访问且提供了密码，加密存储密码
            val userWithPasswordKey = if (!user.isAnonymous && !password.isNullOrBlank()) {
                val passwordKey = encryptionService.encryptPassword(user.userId, password)
                user.copy(passwordKey = passwordKey)
            } else {
                user.copy(passwordKey = null)
            }
            
            userDao.insertUser(userWithPasswordKey)
            Result.success(user.userId)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
    
    /**
     * 更新用户配置
     * @param user 用户配置
     * @param password 明文密码（如果需要更新）
     */
    suspend fun updateUser(user: SambaUser, password: String? = null): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            // 如果提供了新密码，更新加密密码
            val userToUpdate = if (!password.isNullOrBlank()) {
                if (user.passwordKey != null) {
                    // 更新现有密码
                    encryptionService.updatePassword(user.passwordKey, password)
                    user
                } else {
                    // 新增密码
                    val passwordKey = encryptionService.encryptPassword(user.userId, password)
                    user.copy(passwordKey = passwordKey)
                }
            } else {
                user
            }
            
            val updatedUser = userToUpdate.copy(updateTime = System.currentTimeMillis())
            userDao.updateUser(updatedUser)
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
    
    /**
     * 删除用户配置
     */
    suspend fun deleteUser(user: SambaUser): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            // 删除加密密码
            user.passwordKey?.let { encryptionService.deletePassword(it) }
            
            // 释放连接
            connectionPool.releaseConnection(user.userId)
            
            // 删除数据库记录
            userDao.deleteUser(user)
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
    
    /**
     * 切换用户启用状态
     */
    suspend fun toggleUserEnabled(userId: String, enabled: Boolean): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            userDao.toggleUserEnabled(userId, enabled)
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
    
    /**
     * 测试连接
     */
    suspend fun testConnection(user: SambaUser): ConnectionTestResult = withContext(Dispatchers.IO) {
        try {
            // 获取密码
            val password = user.passwordKey?.let { encryptionService.decryptPassword(it) }
            
            // 执行测试
            val result = connectionPool.testConnection(user, password)
            
            // 更新测试结果
            val testTime = System.currentTimeMillis()
            val testResultMsg = when (result) {
                is ConnectionTestResult.Success -> result.message
                is ConnectionTestResult.Failure -> result.error
            }
            userDao.updateTestResult(user.userId, testTime, testResultMsg)
            
            result
        } catch (e: Exception) {
            ConnectionTestResult.Failure("测试失败：${e.message}")
        }
    }
    
    /**
     * 获取用户的解密密码
     */
    suspend fun getUserPassword(user: SambaUser): String? = withContext(Dispatchers.IO) {
        user.passwordKey?.let { encryptionService.decryptPassword(it) }
    }
    
    /**
     * 导出用户配置
     */
    suspend fun exportUsers(users: List<SambaUser>): Result<String> = withContext(Dispatchers.IO) {
        try {
            val exports = users.map { user ->
                SambaUserExport(
                    userAlias = user.userAlias,
                    serverAddress = user.serverAddress,
                    serverPort = user.serverPort,
                    loginAccount = user.loginAccount,
                    password = "[ENCRYPTED]",  // 不导出真实密码
                    isAnonymous = user.isAnonymous,
                    defaultSharePath = user.defaultSharePath,
                    isEnabled = user.isEnabled
                )
            }
            val json = gson.toJson(exports)
            Result.success(json)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
    
    /**
     * 导入用户配置
     * @param json JSON字符串
     * @param passwordProvider 密码提供者（userId -> password）
     */
    suspend fun importUsers(json: String, passwordProvider: (String) -> String?): Result<Int> = withContext(Dispatchers.IO) {
        try {
            val exports = gson.fromJson(json, Array<SambaUserExport>::class.java).toList()
            var importCount = 0
            
            exports.forEach { export ->
                val userId = java.util.UUID.randomUUID().toString()
                val password = if (!export.isAnonymous) {
                    passwordProvider(userId) ?: ""
                } else {
                    null
                }
                
                val user = SambaUser(
                    userId = userId,
                    userAlias = export.userAlias,
                    serverAddress = export.serverAddress,
                    serverPort = export.serverPort,
                    loginAccount = export.loginAccount,
                    isAnonymous = export.isAnonymous,
                    defaultSharePath = export.defaultSharePath,
                    isEnabled = export.isEnabled
                )
                
                addUser(user, password)
                importCount++
            }
            
            Result.success(importCount)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
