package com.sambasync.tool.data.model

import androidx.room.Entity
import androidx.room.PrimaryKey
import java.util.UUID

/**
 * 上传任务数据模型
 * 用于管理独立的后台上传任务
 */
@Entity(tableName = "upload_tasks")
data class UploadTask(
    @PrimaryKey
    val taskId: String = UUID.randomUUID().toString(),
    
    /** 关联的Samba用户ID */
    val userId: String,
    
    /** 本地文件路径 */
    val localFilePath: String,
    
    /** 远程文件路径 */
    val remoteFilePath: String,
    
    /** 文件名 */
    val fileName: String,
    
    /** 文件大小（字节） */
    val fileSize: Long,
    
    /** 已传输字节数（用于断点续传） */
    val transferredBytes: Long = 0,
    
    /** 上传状态 */
    val status: UploadStatus = UploadStatus.PENDING,
    
    /** 重试次数 */
    val retryCount: Int = 0,
    
    /** 最大重试次数 */
    val maxRetries: Int = 3,
    
    /** 创建时间戳 */
    val createTime: Long = System.currentTimeMillis(),
    
    /** 开始时间戳 */
    val startTime: Long? = null,
    
    /** 结束时间戳 */
    val endTime: Long? = null,
    
    /** 错误消息 */
    val errorMessage: String? = null,
    
    /** 上传速度（字节/秒） */
    val uploadSpeed: Long? = null,
    
    /** 预计剩余时间（秒） */
    val estimatedTimeRemaining: Long? = null,
    val credentialVersion: Long? = null,
    val sourceSha256: String? = null,
    @androidx.room.ColumnInfo(defaultValue = "0") val commitIntent: Boolean = false,
    @androidx.room.ColumnInfo(defaultValue = "'UPLOAD'") val transferDirection: String = "UPLOAD",
    val localTreeUri: String? = null,
    val sourceVersion: String? = null,
    val endpointIdentity: String? = null
)

/**
 * 上传状态
 */
enum class UploadStatus {
    PENDING,      // 等待中
    UPLOADING,    // 上传中
    PAUSED,       // 已暂停
    SUCCESS,      // 成功
    FAILED,       // 失败
    CANCELLED     // 已取消
}

/**
 * 上传进度信息
 */
data class UploadProgress(
    val taskId: String,
    val fileName: String,
    val fileSize: Long,
    val transferredBytes: Long,
    val progress: Int,  // 0-100
    val speed: Long,    // 字节/秒
    val status: UploadStatus,
    val message: String = ""
) {
    val percentage: String
        get() = "$progress%"
    
    val formattedSpeed: String
        get() = formatSpeed(speed)
    
    val formattedSize: String
        get() = "${formatFileSize(transferredBytes)} / ${formatFileSize(fileSize)}"
    
    companion object {
        fun formatSpeed(bytesPerSecond: Long): String {
            return when {
                bytesPerSecond < 1024 -> "$bytesPerSecond B/s"
                bytesPerSecond < 1024 * 1024 -> String.format("%.1f KB/s", bytesPerSecond / 1024.0)
                bytesPerSecond < 1024 * 1024 * 1024 -> String.format("%.1f MB/s", bytesPerSecond / 1024.0 / 1024.0)
                else -> String.format("%.1f GB/s", bytesPerSecond / 1024.0 / 1024.0 / 1024.0)
            }
        }
        
        fun formatFileSize(bytes: Long): String {
            return when {
                bytes < 1024 -> "$bytes B"
                bytes < 1024 * 1024 -> String.format("%.1f KB", bytes / 1024.0)
                bytes < 1024 * 1024 * 1024 -> String.format("%.1f MB", bytes / 1024.0 / 1024.0)
                else -> String.format("%.1f GB", bytes / 1024.0 / 1024.0 / 1024.0)
            }
        }
    }
}
