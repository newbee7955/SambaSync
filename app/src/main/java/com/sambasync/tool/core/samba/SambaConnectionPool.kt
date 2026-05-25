package com.sambasync.tool.core.samba

import android.util.Log
import com.sambasync.tool.data.model.ConnectionTestResult
import com.sambasync.tool.data.model.SambaUser
import jcifs.CIFSContext
import jcifs.config.PropertyConfiguration
import jcifs.context.BaseContext
import jcifs.smb.NtlmPasswordAuthenticator
import jcifs.smb.SmbFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Properties
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Samba连接池
 * 管理所有Samba连接的生命周期，复用已建立的连接
 * 对应设计文档4.1.2节的连接池设计
 */
@Singleton
class SambaConnectionPool @Inject constructor() {
    
    // 连接缓存：userId -> CIFSContext
    private val connectionCache = ConcurrentHashMap<String, CachedConnection>()
    
    // 最大连接数
    private val maxPoolSize = 10
    
    // 连接超时时间（秒）
    private val connectionTimeout = 30
    
    // 空闲连接超时时间（毫秒）
    private val idleTimeout = 5 * 60 * 1000L  // 5分钟
    
    /**
     * 获取连接
     * @param user Samba用户配置
     * @param password 明文密码
     * @return CIFSContext连接上下文
     */
    suspend fun getConnection(user: SambaUser, password: String?): CIFSContext = withContext(Dispatchers.IO) {
        Log.d(TAG, "获取连接: userId=${user.userId}, serverAddress=${user.serverAddress}, isAnonymous=${user.isAnonymous}")
        
        // 检查缓存
        val cached = connectionCache[user.userId]
        if (cached != null && isConnectionValid(cached)) {
            Log.d(TAG, "使用缓存连接: userId=${user.userId}")
            cached.lastAccessTime = System.currentTimeMillis()
            return@withContext cached.context
        }
        
        // 移除失效连接
        if (cached != null) {
            Log.d(TAG, "移除失效连接: userId=${user.userId}")
            connectionCache.remove(user.userId)
        }
        
        // 检查连接池是否已满
        if (connectionCache.size >= maxPoolSize) {
            removeOldestConnection()
        }
        
        // 创建新连接
        Log.d(TAG, "创建新连接: userId=${user.userId}")
        val context = createConnection(user, password)
        connectionCache[user.userId] = CachedConnection(
            context = context,
            createTime = System.currentTimeMillis(),
            lastAccessTime = System.currentTimeMillis()
        )
        
        Log.d(TAG, "连接创建成功: userId=${user.userId}")
        context
    }
    
    /**
     * 测试连接
     * @param user Samba用户配置
     * @param password 明文密码
     * @return 连接测试结果
     */
    suspend fun testConnection(user: SambaUser, password: String?): ConnectionTestResult = withContext(Dispatchers.IO) {
        try {
            Log.d(TAG, "开始测试连接: userId=${user.userId}, serverAddress=${user.serverAddress}")
            val context = createConnection(user, password)
                
            // 构建 SMB URL
            val smbUrl = buildSmbUrl(user)
            Log.d(TAG, "测试URL: $smbUrl")
            val smbFile = SmbFile(smbUrl, context)
                
            // 测试连接
            if (!smbFile.exists()) {
                Log.w(TAG, "目录不存在或无访问权限")
                return@withContext ConnectionTestResult.Failure("目录不存在或无访问权限")
            }
                
            // 测试读取权限
            if (!smbFile.canRead()) {
                Log.w(TAG, "无读取权限")
                return@withContext ConnectionTestResult.Failure("无读取权限")
            }
                
            // 尝试列出目录（验证连接有效性）
            smbFile.listFiles()
                
            Log.d(TAG, "连接测试成功")
            ConnectionTestResult.Success("连接成功，目录可访问")
        } catch (e: jcifs.smb.SmbAuthException) {
            Log.e(TAG, "认证失败", e)
            ConnectionTestResult.Failure("认证失败：账号或密码错误")
        } catch (e: jcifs.smb.SmbException) {
            Log.e(TAG, "SMB错误", e)
            ConnectionTestResult.Failure("SMB错误：${e.message ?: "未知错误"}")
        } catch (e: java.net.UnknownHostException) {
            Log.e(TAG, "无法解析服务器地址", e)
            ConnectionTestResult.Failure("无法解析服务器地址")
        } catch (e: java.net.SocketTimeoutException) {
            Log.e(TAG, "连接超时", e)
            ConnectionTestResult.Failure("连接超时")
        } catch (e: Exception) {
            Log.e(TAG, "连接失败", e)
            ConnectionTestResult.Failure("连接失败：${e.message ?: "未知错误"}")
        }
    }
    
    /**
     * 释放连接
     */
    fun releaseConnection(userId: String) {
        connectionCache.remove(userId)
    }
    
    /**
     * 清空所有连接
     */
    fun clearAll() {
        connectionCache.clear()
    }
    
    /**
     * 创建连接
     */
    private fun createConnection(user: SambaUser, password: String?): CIFSContext {
        Log.d(TAG, "创建新的CIFS连接...")
        Log.d(TAG, "服务器: ${user.serverAddress}:${user.serverPort}")
        Log.d(TAG, "匿名访问: ${user.isAnonymous}")
        Log.d(TAG, "登录账号: ${user.loginAccount ?: "无"}")
        
        try {
            // 配置JCIFS-NG属性
            val properties = Properties().apply {
                setProperty("jcifs.smb.client.connectTimeout", "${connectionTimeout * 1000}")
                setProperty("jcifs.smb.client.responseTimeout", "${connectionTimeout * 1000}")
                setProperty("jcifs.smb.client.soTimeout", "${connectionTimeout * 1000}")
                // 启用SMB2/SMB3协议
                setProperty("jcifs.smb.client.minVersion", "SMB202")
                setProperty("jcifs.smb.client.maxVersion", "SMB311")
            }
            
            Log.d(TAG, "JCIFS配置: connectTimeout=${connectionTimeout}s, SMB版本=SMB202-SMB311")
            
            val config = PropertyConfiguration(properties)
            val baseContext = BaseContext(config)
            
            // 创建认证器
            return if (user.isAnonymous) {
                // 匿名访问
                Log.d(TAG, "使用匿名访问模式")
                baseContext
            } else {
                // 账号密码认证
                Log.d(TAG, "使用NTLM认证模式")
                val auth = NtlmPasswordAuthenticator(
                    null,  // domain
                    user.loginAccount ?: "",
                    password ?: ""
                )
                baseContext.withCredentials(auth)
            }
        } catch (e: Exception) {
            Log.e(TAG, "创建CIFS连接失败: ${e.message}", e)
            throw Exception("创建SMB连接失败: ${e.message}")
        }
    }
    
    /**
     * 构建SMB URL
     */
    private fun buildSmbUrl(user: SambaUser): String {
        val path = user.defaultSharePath?.trim('/')?.let { "/$it/" } ?: "/"
        val url = "smb://${user.serverAddress}:${user.serverPort}${path}"
        Log.d(TAG, "构建SMB URL: $url")
        return url
    }
    
    /**
     * 检查连接是否有效
     */
    private fun isConnectionValid(cached: CachedConnection): Boolean {
        val currentTime = System.currentTimeMillis()
        return (currentTime - cached.lastAccessTime) < idleTimeout
    }
    
    /**
     * 移除最久未使用的连接
     */
    private fun removeOldestConnection() {
        val oldest = connectionCache.values.minByOrNull { it.lastAccessTime }
        oldest?.let { connection ->
            connectionCache.entries.find { it.value == connection }?.let {
                connectionCache.remove(it.key)
            }
        }
    }
    
    /**
     * 缓存的连接对象
     */
    private data class CachedConnection(
        val context: CIFSContext,
        val createTime: Long,
        var lastAccessTime: Long
    )
    
    companion object {
        private const val TAG = "SambaConnectionPool"
    }
}
