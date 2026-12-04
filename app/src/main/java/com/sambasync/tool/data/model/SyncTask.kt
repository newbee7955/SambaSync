package com.sambasync.tool.data.model

import androidx.room.Entity
import androidx.room.PrimaryKey
import java.util.UUID

/**
 * 同步任务配置数据模型
 * 对应设计文档3.3.1节
 */
@Entity(tableName = "sync_tasks")
data class SyncTask(
    @PrimaryKey
    val taskId: String = UUID.randomUUID().toString(),
    
    /** 任务名称 */
    val taskName: String,
    
    /** 关联的Samba用户ID */
    val associatedUserId: String,
    
    /** 本地文件夹路径 */
    val localFolderPath: String,
    
    /** Samba服务器目录路径 */
    val remoteFolderPath: String,
    
    /** 同步方向 */
    val syncDirection: SyncDirection,
    
    /** 冲突处理策略 */
    val conflictStrategy: ConflictStrategy,
    
    /** 文件比对策略 */
    val compareStrategy: FileCompareStrategy = FileCompareStrategy.STANDARD,
    
    /** 是否同步删除操作 */
    val deleteSyncEnabled: Boolean = false,
    
    /** 是否启用增量同步 */
    val incrementalSyncEnabled: Boolean = true,
    
    /** 是否启用该任务 */
    val isEnabled: Boolean = true,
    
    /** 文件过滤规则（JSON字符串） */
    val fileFilterRules: String? = null,
    
    /** 重试配置（JSON字符串） */
    val retryConfig: String? = null,
    
    /** 触发模式 */
    val triggerMode: TriggerMode = TriggerMode.MANUAL,
    
    /** 定时配置（JSON字符串） */
    val scheduleConfig: String? = null,
    
    /** 最后同步时间戳 */
    val lastSyncTime: Long? = null,
    
    /** 最后同步状态 */
    val lastSyncStatus: SyncStatus? = null,
    
    /** 创建时间戳 */
    val createTime: Long = System.currentTimeMillis(),
    
    /** 更新时间戳 */
    val updateTime: Long = System.currentTimeMillis(),
    val localTreeUri: String? = null,
    @androidx.room.ColumnInfo(defaultValue = "0") val localGrantFlags: Int = 0,
    @androidx.room.ColumnInfo(defaultValue = "0") val configRevision: Long = 0,
    val lastAttemptAt: Long? = null,
    val lastSuccessfulSyncAt: Long? = null
)

/**
 * 同步方向
 */
enum class SyncDirection {
    LOCAL_TO_REMOTE,  // 本地→远程
    REMOTE_TO_LOCAL,  // 远程→本地
    BIDIRECTIONAL     // 双向同步
}

/**
 * 冲突处理策略
 */
enum class ConflictStrategy {
    PREFER_LOCAL,   // 以本地为准
    PREFER_REMOTE,  // 以远端为准
    KEEP_BOTH,      // 保留两者
    MANUAL_CHOOSE,  // 手动选择
    PREFER_NEWER    // 保留较新的文件（根据修改时间）
}

/**
 * 触发模式
 */
enum class TriggerMode {
    MANUAL,     // 手动触发
    SCHEDULED   // 定时触发
}

/**
 * 同步状态
 */
enum class SyncStatus {
    PENDING,          // 待执行
    RUNNING,          // 运行中
    SUCCESS,          // 成功
    FAILED,           // 失败
    PARTIAL_SUCCESS,  // 部分成功
    CANCELLED,        // 已取消
    WAITING_FOR_CONFLICT_RESOLUTION // 等待手动冲突处理
}

/**
 * 文件过滤规则
 */
data class FileFilterRules(
    /** 扩展名白名单 */
    val includeExtensions: List<String>? = null,
    
    /** 扩展名黑名单 */
    val excludeExtensions: List<String>? = null,
    
    /** 最小文件大小（字节） */
    val minFileSize: Long? = null,
    
    /** 最大文件大小（字节） */
    val maxFileSize: Long? = null,
    
    /** 修改时间范围（时间戳） */
    val modifiedAfter: Long? = null,
    
    /** 路径匹配模式（正则表达式） */
    val excludePathPatterns: List<String>? = null
)

/**
 * 重试配置
 */
data class RetryConfig(
    /** 重试次数 */
    val retryCount: Int = 3,
    
    /** 重试间隔（毫秒） */
    val retryInterval: Long = 30000  // 30秒
)

/**
 * 定时调度配置
 */
data class ScheduleConfig(
    /** 调度频率 */
    val frequency: ScheduleFrequency,
    
    /** 执行时间（24小时制，如"14:30"） */
    val scheduleTime: String,
    
    /** 每周执行日期（1-7，周一到周日） */
    val weekDays: List<Int>? = null,
    
    /** 每月执行日期（1-31） */
    val monthDay: Int? = null,
    
    /** 是否仅在WiFi下执行 */
    val requireWiFi: Boolean = true,
    
    /** 是否仅在充电时执行 */
    val requireCharging: Boolean = false,
    
    /** 是否仅在设备空闲时执行 */
    val requireIdle: Boolean = false
)

/**
 * 调度频率
 */
enum class ScheduleFrequency {
    DAILY,    // 每天
    WEEKLY,   // 每周
    MONTHLY   // 每月
}

/**
 * 文件比对策略
 */
enum class FileCompareStrategy {
    FAST,      // 快速比对：仅比较文件大小和修改时间
    STANDARD,  // 标准比对：大小+时间，小文件(<10MB)额外MD5校验
    STRICT     // 严格比对：所有文件都进行MD5校验
}
