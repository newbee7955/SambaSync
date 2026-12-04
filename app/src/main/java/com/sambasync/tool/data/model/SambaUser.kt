package com.sambasync.tool.data.model

import androidx.room.Entity
import androidx.room.PrimaryKey
import java.util.UUID

/**
 * Samba用户配置数据模型
 * 对应设计文档3.1.1节的数据模型设计
 */
@Entity(tableName = "samba_users")
data class SambaUser(
    @PrimaryKey
    val userId: String = UUID.randomUUID().toString(),
    
    /** 用户自定义别名，如"公司服务器-技术部" */
    val userAlias: String,
    
    /** 服务器IP或域名 */
    val serverAddress: String,
    
    /** 端口号，默认445 */
    val serverPort: Int = 445,
    
    /** 登录账号，匿名访问时为空 */
    val loginAccount: String? = null,
    
    /** 加密后的密码密文（存储在EncryptedSharedPreferences中，此字段存储key） */
    val passwordKey: String? = null,
    
    /** 是否匿名访问 */
    val isAnonymous: Boolean = false,
    
    /** 默认共享目录路径，如"/share/docs" */
    val defaultSharePath: String? = null,
    
    /** 是否启用该配置 */
    val isEnabled: Boolean = true,
    
    /** 最近一次连接测试时间戳 */
    val lastTestTime: Long? = null,
    
    /** 测试结果：成功/失败原因 */
    val lastTestResult: String? = null,
    
    /** 创建时间戳 */
    val createTime: Long = System.currentTimeMillis(),
    
    /** 更新时间戳 */
    val updateTime: Long = System.currentTimeMillis(),
    @androidx.room.ColumnInfo(defaultValue = "0") val requireEncryption: Boolean = false,
    @androidx.room.ColumnInfo(defaultValue = "0") val credentialVersion: Long = 0
)

/**
 * 用户配置导出导入模型（用于JSON序列化）
 * 密码字段使用占位符，保证安全性
 */
data class SambaUserExport(
    val userAlias: String,
    val serverAddress: String,
    val serverPort: Int,
    val loginAccount: String?,
    @Transient val password: String = "[ENCRYPTED]",
    val isAnonymous: Boolean,
    val defaultSharePath: String?,
    val isEnabled: Boolean,
    val requireEncryption: Boolean = false
)

/**
 * 连接测试结果
 */
sealed class ConnectionTestResult {
    data class Success(val message: String = "连接成功，目录可访问") : ConnectionTestResult()
    data class Failure(val error: String) : ConnectionTestResult()
}
