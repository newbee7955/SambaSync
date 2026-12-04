package com.sambasync.tool.data.model

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import java.util.UUID

/**
 * 同步文件明细数据模型
 * 记录每次同步任务中每个文件的详细信息
 */
@Entity(tableName = "sync_file_details", indices = [Index("syncLogId", "startTime", "detailId")])
data class SyncFileDetail(
    @PrimaryKey
    val detailId: String = UUID.randomUUID().toString(),
    
    /** 关联的同步日志ID */
    val syncLogId: String,
    
    /** 关联的任务ID */
    val taskId: String,
    
    /** 文件名 */
    val fileName: String,
    
    /** 文件相对路径（相对于同步根目录） */
    val relativePath: String,
    
    /** 完整路径 */
    val fullPath: String,
    
    /** 文件大小（字节） */
    val fileSize: Long,
    
    /** 同步操作类型 */
    val operationType: SyncOperationType,
    
    /** 同步方向 */
    val syncDirection: String,
    
    /** 操作结果 */
    val result: SyncFileResult,
    
    /** 同步开始时间 */
    val startTime: Long,
    
    /** 同步结束时间 */
    val endTime: Long? = null,
    
    /** 传输速率（字节/秒） */
    val transferSpeed: Long? = null,
    
    /** 错误信息 */
    val errorMessage: String? = null,
    
    /** 源文件MD5（如果计算了） */
    val sourceMd5: String? = null,
    
    /** 目标文件MD5（如果计算了） */
    val targetMd5: String? = null,
    
    /** 冲突处理方式 */
    val conflictResolution: String? = null,
    
    /** 创建时间 */
    val createTime: Long = System.currentTimeMillis()
)

/**
 * 同步操作类型
 */
enum class SyncOperationType {
    UPLOAD,         // 上传（本地→远程）
    DOWNLOAD,       // 下载（远程→本地）
    DELETE_LOCAL,   // 删除本地文件
    DELETE_REMOTE,  // 删除远程文件
    SKIP,           // 跳过（文件相同）
    UPDATE_LOCAL,   // 更新本地文件
    UPDATE_REMOTE,  // 更新远程文件
    CONFLICT        // 冲突处理
}

/**
 * 同步文件结果
 */
enum class SyncFileResult {
    SUCCESS,        // 成功
    FAILED,         // 失败
    SKIPPED,        // 跳过
    CONFLICT,       // 冲突
    IN_PROGRESS     // 进行中
}

/**
 * 同步文件明细统计
 * 用于汇总展示
 */
data class SyncFileDetailSummary(
    val syncLogId: String,
    val totalFiles: Int,
    val uploadedFiles: Int,
    val downloadedFiles: Int,
    val deletedFiles: Int,
    val skippedFiles: Int,
    val failedFiles: Int,
    val conflictFiles: Int,
    val totalBytes: Long,
    val transferredBytes: Long
)
