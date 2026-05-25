package com.sambasync.tool.data.model

/**
 * 同步阶段枚举
 */
enum class SyncPhase {
    IDLE,           // 空闲
    INITIALIZING,   // 初始化
    SCANNING,       // 扫描文件
    COMPARING,      // 对比差异
    SYNCING,        // 同步中
    COMPLETED,      // 完成
    FAILED          // 失败
}

/**
 * 同步进度数据类
 */
data class SyncProgress(
    val taskId: String,                 // 任务ID
    val phase: SyncPhase,               // 当前阶段
    val progress: Int,                  // 进度百分比（0-100）
    val message: String,                // 状态消息
    val scannedFiles: Int = 0,          // 已扫描文件数
    val totalFiles: Int = 0,            // 总文件数
    val syncedFiles: Int = 0,           // 已同步文件数
    val filesProcessed: Int = 0,        // 已处理文件数
    val syncedBytes: Long = 0,          // 已同步字节数
    val totalBytes: Long = 0,           // 总字节数
    val currentSpeed: Long = 0,         // 当前速率（字节/秒）
    val estimatedRemainTime: Long = 0,  // 预估剩余时间（秒）
    val currentFile: String? = null,    // 当前处理的文件
    val currentFileSize: Long = 0,      // 当前文件大小（字节）
    val scanSummary: String? = null,    // 扫描对比汇总信息
    val needUserInput: Boolean = false, // 是否需要用户输入
    val error: String? = null           // 错误信息
)
