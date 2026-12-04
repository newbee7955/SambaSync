package com.sambasync.tool.data.model

import java.io.File

private val imageExtensions = setOf("jpg", "jpeg", "png", "gif", "bmp", "webp")
private val videoExtensions = setOf("mp4", "avi", "mkv", "mov", "wmv", "flv", "m4v", "webm")

/**
 * SMB文件信息模型
 * 对应设计文档3.2.1节的文件列表数据模型
 */
data class SmbFileInfo(
    /** 文件名（含扩展名） */
    val fileName: String,
    
    /** 完整路径 */
    val filePath: String,
    
    /** 文件大小（字节） */
    val fileSize: Long,
    
    /** 最后修改时间戳 */
    val lastModified: Long,
    
    /** 是否为目录 */
    val isDirectory: Boolean,
    
    /** 文件MD5值（按需计算） */
    val md5Checksum: String? = null,
    
    /** 文件MIME类型 */
    val mimeType: String,
    
    /** 缩略图本地缓存路径 */
    val thumbnailPath: String? = null,
    
    /** 是否可读 */
    val canRead: Boolean = true,
    
    /** 是否可写 */
    val canWrite: Boolean = true,
    
    /** 相对于同步根目录的路径（如 "subfolder/file.txt" 或 "file.txt"） */
    val relativePath: String = "",
    val remoteIdentity: String? = null
) {
    /**
     * 获取文件扩展名
     */
    fun getExtension(): String {
        return fileName.substringAfterLast('.', "")
    }
    
    /**
     * 格式化文件大小
     */
    fun getFormattedSize(): String {
        return when {
            fileSize < 1024 -> "$fileSize B"
            fileSize < 1024 * 1024 -> "${fileSize / 1024} KB"
            fileSize < 1024 * 1024 * 1024 -> "${fileSize / (1024 * 1024)} MB"
            else -> "${"%.2f".format(fileSize.toDouble() / (1024 * 1024 * 1024))} GB"
        }
    }
    
    /**
     * 是否为图片文件
     */
    fun isImage(): Boolean {
        val ext = getExtension().lowercase()
        return ext in imageExtensions
    }
    
    /**
     * 是否为视频文件
     */
    fun isVideo(): Boolean {
        val ext = getExtension().lowercase()
        return ext in videoExtensions
    }
    
    /**
     * 是否为文档文件
     */
    fun isDocument(): Boolean {
        val ext = getExtension().lowercase()
        return ext in listOf("pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt")
    }
}

/**
 * 文件传输任务（断点续传）
 * 对应设计文档3.2.3节的断点记录机制
 */
data class TransferTask(
    /** 任务ID */
    val taskId: String,
    
    /** 本地文件路径 */
    val localPath: String,
    
    /** 远程文件路径 */
    val remotePath: String,
    
    /** 文件总大小 */
    val totalSize: Long,
    
    /** 已传输大小 */
    val uploadedSize: Long = 0,
    
    /** 分块大小 */
    val blockSize: Int,
    
    /** 最后完成的分块索引 */
    val lastBlockIndex: Int = -1,
    
    /** 任务状态 */
    val taskStatus: TransferStatus,
    
    /** 传输方向 */
    val direction: TransferDirection,
    
    /** 创建时间 */
    val createTime: Long = System.currentTimeMillis(),
    
    /** 更新时间 */
    val updateTime: Long = System.currentTimeMillis()
) {
    /**
     * 获取传输进度百分比
     */
    fun getProgress(): Int {
        return if (totalSize > 0) {
            ((uploadedSize.toDouble() / totalSize) * 100).toInt()
        } else {
            0
        }
    }
}

/**
 * 传输状态
 */
enum class TransferStatus {
    PENDING,      // 待传输
    TRANSFERRING, // 传输中
    PAUSED,       // 已暂停
    COMPLETED,    // 已完成
    FAILED        // 失败
}

/**
 * 传输方向
 */
enum class TransferDirection {
    UPLOAD,   // 上传（本地→远程）
    DOWNLOAD  // 下载（远程→本地）
}

/**
 * 文件对比结果
 * 对应设计文档3.2.4节的本地文件对比功能
 */
data class FileComparisonResult(
    /** 文件信息 */
    val fileInfo: SmbFileInfo,
    
    /** 对比状态 */
    val status: ComparisonStatus,
    
    /** 本地文件路径（如果存在） */
    val localPath: String? = null,
    
    /** 差异描述 */
    val difference: String? = null
)

/**
 * 对比状态
 */
enum class ComparisonStatus {
    LOCAL_NEW,      // 本地新增
    REMOTE_NEW,     // 远程新增
    MODIFIED,       // 已修改
    IDENTICAL,      // 一致
    LOCAL_DELETED   // 本地已删除
}

/**
 * 本地文件信息（带相对路径）
 * 用于同步时记录文件相对于同步根目录的路径
 */
data class LocalFileInfo(
    /** 文件对象 */
    val file: File,
    
    /** 文件名（含扩展名） */
    val fileName: String,
    
    /** 相对于同步根目录的路径（如 "subfolder/file.txt" 或 "file.txt"） */
    val relativePath: String,
    
    /** 文件大小（字节） */
    val fileSize: Long,
    
    /** 最后修改时间戳 */
    val lastModified: Long
) {
    companion object {
        /**
         * 从 File 对象创建 LocalFileInfo
         * @param file 文件对象
         * @param rootPath 同步根目录路径
         */
        fun fromFile(file: File, rootPath: String): LocalFileInfo {
            val rootFile = File(rootPath)
            val relativePath = file.relativeTo(rootFile).path.replace("\\", "/")
            return LocalFileInfo(
                file = file,
                fileName = file.name,
                relativePath = relativePath,
                fileSize = file.length(),
                lastModified = file.lastModified()
            )
        }
    }
}
