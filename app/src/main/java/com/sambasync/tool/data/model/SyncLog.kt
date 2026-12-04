package com.sambasync.tool.data.model

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 同步日志数据模型
 */
@Entity(tableName = "sync_logs", indices = [
    Index(value = ["triggerKey"], unique = true),
    Index("startTime", "logId"), Index("status", "startTime", "logId"),
    Index(value = ["taskId", "startTime"], orders = [Index.Order.ASC, Index.Order.DESC])
])
data class SyncLog(
    @PrimaryKey
    val logId: String, // 日志唯一标识
    
    val taskId: String, // 关联任务ID
    val taskName: String, // 任务名称快照
    val userId: String, // 关联用户ID
    val userAlias: String, // 用户别名快照
    
    val syncDirection: String, // 同步方向
    val startTime: Long, // 开始时间戳
    val endTime: Long?, // 结束时间戳
    val duration: Long?, // 持续时间（毫秒）
    
    val status: SyncLogStatus, // 日志状态
    val totalFiles: Int, // 总文件数
    val successFiles: Int, // 成功文件数
    val failedFiles: Int, // 失败文件数
    val skippedFiles: Int, // 跳过文件数
    
    val totalBytes: Long, // 总字节数
    val transferredBytes: Long, // 已传输字节数
    
    val detailMessage: String?, // 详细消息
    val errorMessage: String?, // 错误信息
    
    val conflictCount: Int = 0, // 冲突文件数
    val conflictDetails: String? = null, // 冲突详情（JSON格式）
    
    val createTime: Long = System.currentTimeMillis(),
    val parentRunId: String? = null,
    val triggerKey: String? = null,
    val triggerSource: String? = null
)

/**
 * 同步日志状态
 */
enum class SyncLogStatus {
    STARTED,        // 已开始
    WAITING,
    RUNNING,        // 运行中
    SUCCESS,        // 成功
    FAILED,         // 失败
    PARTIAL_SUCCESS, // 部分成功
    CANCELLED       // 已取消
}

/**
 * 文件操作日志数据模型
 */
@Entity(tableName = "file_operation_logs")
data class FileOperationLog(
    @PrimaryKey
    val logId: String, // 日志唯一标识
    
    val operationType: FileOperationType, // 操作类型
    val filePath: String, // 文件路径
    val fileName: String, // 文件名
    val fileSize: Long, // 文件大小
    
    val userId: String, // 关联用户ID
    val userAlias: String, // 用户别名快照
    
    val timestamp: Long, // 操作时间戳
    val result: OperationResult, // 操作结果
    val errorMessage: String?, // 错误信息
    
    val source: String?, // 源路径（用于移动/复制）
    val destination: String?, // 目标路径
    
    val duration: Long? = null // 操作耗时（毫秒）
)

/**
 * 文件操作类型
 */
enum class FileOperationType {
    UPLOAD,     // 上传
    DOWNLOAD,   // 下载
    DELETE,     // 删除
    RENAME,     // 重命名
    MOVE,       // 移动
    COPY        // 复制
}

/**
 * 操作结果
 */
enum class OperationResult {
    SUCCESS,    // 成功
    FAILED,     // 失败
    CANCELLED   // 已取消
}
