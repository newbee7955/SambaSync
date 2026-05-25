package com.sambasync.tool.data.model

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * 文件快照数据模型
 * 用于增量同步，记录每次同步后的文件状态
 */
@Entity(tableName = "file_snapshots")
data class FileSnapshot(
    @PrimaryKey
    val snapshotId: String, // 快照唯一标识（taskId + filePath的hash）
    
    val taskId: String, // 关联的同步任务ID
    val filePath: String, // 文件完整路径
    val fileName: String, // 文件名
    val fileSize: Long, // 文件大小（字节）
    val lastModified: Long, // 最后修改时间戳
    val md5Checksum: String?, // MD5校验和（可选）
    val isDirectory: Boolean, // 是否为目录
    val location: FileLocation, // 文件位置（本地或远程）
    val syncTime: Long, // 快照创建时间戳
    val isDeleted: Boolean = false // 是否已删除
)

/**
 * 文件位置枚举
 */
enum class FileLocation {
    LOCAL,  // 本地文件
    REMOTE  // 远程Samba文件
}

/**
 * 文件变更类型
 */
enum class FileChangeType {
    ADDED,      // 新增文件
    MODIFIED,   // 修改文件
    DELETED,    // 删除文件
    UNCHANGED   // 未变更
}

/**
 * 文件变更记录
 */
data class FileChange(
    val filePath: String,
    val changeType: FileChangeType,
    val currentSnapshot: FileSnapshot?,
    val previousSnapshot: FileSnapshot?
)

