package com.sambasync.tool.data.local.dao

import androidx.room.*
import com.sambasync.tool.data.model.SambaUser
import kotlinx.coroutines.flow.Flow

/**
 * Samba用户配置数据访问对象
 */
@Dao
interface SambaUserDao {
    
    /**
     * 获取所有用户配置（Flow响应式）
     */
    @Query("SELECT * FROM samba_users ORDER BY createTime DESC")
    fun getAllUsers(): Flow<List<SambaUser>>
    
    /**
     * 获取所有启用的用户配置
     */
    @Query("SELECT * FROM samba_users WHERE isEnabled = 1 ORDER BY createTime DESC")
    fun getEnabledUsers(): Flow<List<SambaUser>>
    
    /**
     * 根据ID获取用户配置
     */
    @Query("SELECT * FROM samba_users WHERE userId = :userId")
    suspend fun getUserById(userId: String): SambaUser?
    
    /**
     * 根据ID获取用户配置（Flow）
     */
    @Query("SELECT * FROM samba_users WHERE userId = :userId")
    fun getUserByIdFlow(userId: String): Flow<SambaUser?>
    
    /**
     * 搜索用户配置（按别名或服务器地址）
     */
    @Query("SELECT * FROM samba_users WHERE userAlias LIKE '%' || :keyword || '%' OR serverAddress LIKE '%' || :keyword || '%'")
    fun searchUsers(keyword: String): Flow<List<SambaUser>>
    
    /**
     * 插入用户配置
     */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertUser(user: SambaUser): Long
    
    /**
     * 批量插入用户配置
     */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertUsers(users: List<SambaUser>)
    
    /**
     * 更新用户配置
     */
    @Update
    suspend fun updateUser(user: SambaUser)
    
    /**
     * 更新测试结果
     */
    @Query("UPDATE samba_users SET lastTestTime = :testTime, lastTestResult = :result WHERE userId = :userId")
    suspend fun updateTestResult(userId: String, testTime: Long, result: String)
    
    /**
     * 切换用户启用状态
     */
    @Query("UPDATE samba_users SET isEnabled = :enabled WHERE userId = :userId")
    suspend fun toggleUserEnabled(userId: String, enabled: Boolean)
    
    /**
     * 删除用户配置
     */
    @Delete
    suspend fun deleteUser(user: SambaUser)
    
    /**
     * 根据ID删除用户配置
     */
    @Query("DELETE FROM samba_users WHERE userId = :userId")
    suspend fun deleteUserById(userId: String)
    
    /**
     * 删除所有用户配置
     */
    @Query("DELETE FROM samba_users")
    suspend fun deleteAllUsers()
    
    /**
     * 获取用户总数
     */
    @Query("SELECT COUNT(*) FROM samba_users")
    suspend fun getUserCount(): Int
}
