package com.sambasync.tool.core.sync

import com.sambasync.tool.data.model.FileCompareStrategy
import com.sambasync.tool.data.model.LocalFileInfo
import com.sambasync.tool.data.model.SmbFileInfo
import java.io.File
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 文件对比器
 * 用于比较本地文件和远程Samba文件的差异
 */
@Singleton
class FileComparator @Inject constructor() {
    
    companion object {
        private const val TAG = "FileComparator"
        // 小文件阈值：10MB
        private const val SMALL_FILE_THRESHOLD = 10 * 1024 * 1024L
        // MD5缓冲区大小
        private const val BUFFER_SIZE = 8192
    }
    
    // 当前使用的比对策略
    private var currentStrategy: FileCompareStrategy = FileCompareStrategy.STANDARD
    
    /**
     * 设置比对策略
     */
    fun setStrategy(strategy: FileCompareStrategy) {
        currentStrategy = strategy
        android.util.Log.d(TAG, "设置比对策略: $strategy")
    }
    
    /**
     * 比较结果
     */
    sealed class CompareResult {
        data class LocalOnly(val localFile: LocalFileInfo) : CompareResult()
        data class RemoteOnly(val remoteFile: SmbFileInfo) : CompareResult()
        data class Both(val localFile: LocalFileInfo, val remoteFile: SmbFileInfo, val isDifferent: Boolean) : CompareResult()
    }
    
    /**
     * 比较本地目录和远程目录
     * @param localFiles 本地文件列表（带相对路径）
     * @param remoteFiles 远程文件列表（带相对路径）
     * @return 比较结果列表
     */
    fun compareDirectories(
        localFiles: List<LocalFileInfo>,
        remoteFiles: List<SmbFileInfo>
    ): List<CompareResult> {
        android.util.Log.d(TAG, "========== 开始目录对比 ==========")
        android.util.Log.d(TAG, "本地文件数: ${localFiles.size}, 远程文件数: ${remoteFiles.size}")
        
        val results = mutableListOf<CompareResult>()
        
        // 创建远程文件的Map，使用相对路径作为key
        val remoteFileMap = remoteFiles.associateBy { it.relativePath }
        val localFileMap = localFiles.associateBy { it.relativePath }
        
        // 检查本地文件
        for (localFile in localFiles) {
            val remoteFile = remoteFileMap[localFile.relativePath]
            if (remoteFile != null) {
                // 双方都存在，判断是否不同
                android.util.Log.d(TAG, "比较文件: ${localFile.relativePath}")
                android.util.Log.d(TAG, "  本地: 大小=${localFile.fileSize}, 修改时间=${localFile.lastModified}")
                android.util.Log.d(TAG, "  远程: 大小=${remoteFile.fileSize}, 修改时间=${remoteFile.lastModified}")
                
                val isDifferent = isFileDifferent(localFile, remoteFile)
                android.util.Log.d(TAG, "  结果: ${if (isDifferent) "不同，需要同步" else "相同，跳过"}")
                results.add(CompareResult.Both(localFile, remoteFile, isDifferent))
            } else {
                // 仅本地存在
                android.util.Log.d(TAG, "仅本地存在: ${localFile.relativePath} (大小=${localFile.fileSize})")
                results.add(CompareResult.LocalOnly(localFile))
            }
        }
        
        // 检查仅远程存在的文件
        for (remoteFile in remoteFiles) {
            if (!localFileMap.containsKey(remoteFile.relativePath)) {
                android.util.Log.d(TAG, "仅远程存在: ${remoteFile.relativePath} (大小=${remoteFile.fileSize})")
                results.add(CompareResult.RemoteOnly(remoteFile))
            }
        }
        
        android.util.Log.d(TAG, "========== 目录对比完成 ==========")
        return results
    }
    
    /**
     * 判断文件是否不同
     * @param localFile 本地文件信息
     * @param remoteFile 远程文件信息
     * @return true表示文件不同，false表示文件相同
     */
    fun isFileDifferent(localFile: LocalFileInfo, remoteFile: SmbFileInfo): Boolean {
        return when (currentStrategy) {
            FileCompareStrategy.FAST -> isFileDifferentFast(localFile, remoteFile)
            FileCompareStrategy.STANDARD -> isFileDifferentStandard(localFile, remoteFile)
            FileCompareStrategy.STRICT -> isFileDifferentStrict(localFile, remoteFile)
        }
    }
    
    /**
     * 快速比对：仅比较大小和时间
     */
    private fun isFileDifferentFast(localFile: LocalFileInfo, remoteFile: SmbFileInfo): Boolean {
        // 1. 比较文件大小
        if (localFile.fileSize != remoteFile.fileSize) {
            android.util.Log.d(TAG, "文件大小不同: ${localFile.relativePath} (本地:${localFile.fileSize}, 远程:${remoteFile.fileSize})")
            return true
        }
        
        // 2. 比较修改时间（容忍2秒差异）
        val timeDiff = kotlin.math.abs(localFile.lastModified - remoteFile.lastModified)
        if (timeDiff > 2000) {
            android.util.Log.d(TAG, "修改时间不同: ${localFile.relativePath} (差异:${timeDiff}ms)")
            return true
        }
        
        return false
    }
    
    /**
     * 标准比对：大小+时间，小文件额外MD5校验
     */
    private fun isFileDifferentStandard(localFile: LocalFileInfo, remoteFile: SmbFileInfo): Boolean {
        // 1. 比较文件大小
        if (localFile.fileSize != remoteFile.fileSize) {
            android.util.Log.d(TAG, "文件大小不同: ${localFile.relativePath}")
            return true
        }
        
        // 2. 比较修改时间
        val timeDiff = kotlin.math.abs(localFile.lastModified - remoteFile.lastModified)
        if (timeDiff > 2000) {
            android.util.Log.d(TAG, "修改时间不同: ${localFile.relativePath}")
            return true
        }
        
        // 3. 小文件额外进行MD5校验
        if (localFile.fileSize <= SMALL_FILE_THRESHOLD) {
            // 如果远程文件已有MD5，直接比较
            if (!remoteFile.md5Checksum.isNullOrBlank()) {
                val localMd5 = calculateLocalFileMd5(localFile.file)
                if (localMd5 != null && localMd5 != remoteFile.md5Checksum) {
                    android.util.Log.d(TAG, "MD5不同: ${localFile.relativePath}")
                    return true
                }
            }
        }
        
        return false
    }
    
    /**
     * 严格比对：所有文件都进行MD5校验
     */
    private fun isFileDifferentStrict(localFile: LocalFileInfo, remoteFile: SmbFileInfo): Boolean {
        // 1. 比较文件大小（快速排除）
        if (localFile.fileSize != remoteFile.fileSize) {
            android.util.Log.d(TAG, "文件大小不同: ${localFile.relativePath}")
            return true
        }
        
        // 2. 比较MD5
        val localMd5 = calculateLocalFileMd5(localFile.file)
        if (localMd5 == null) {
            // MD5计算失败，回退到时间比较
            android.util.Log.w(TAG, "无法计算MD5，回退到时间比较: ${localFile.relativePath}")
            val timeDiff = kotlin.math.abs(localFile.lastModified - remoteFile.lastModified)
            return timeDiff > 2000
        }
        
        // 如果远程文件有MD5，直接比较
        if (!remoteFile.md5Checksum.isNullOrBlank()) {
            if (localMd5 != remoteFile.md5Checksum) {
                android.util.Log.d(TAG, "MD5不同: ${localFile.relativePath} (本地:$localMd5, 远程:${remoteFile.md5Checksum})")
                return true
            }
            return false
        }
        
        // 远程没有MD5，需要在传输后验证
        // 暂时通过大小和时间判断
        val timeDiff = kotlin.math.abs(localFile.lastModified - remoteFile.lastModified)
        if (timeDiff > 2000) {
            android.util.Log.d(TAG, "修改时间不同: ${localFile.relativePath}")
            return true
        }
        
        return false
    }
    
    /**
     * 计算本地文件的MD5
     */
    private fun calculateLocalFileMd5(file: File): String? {
        return try {
            val md = MessageDigest.getInstance("MD5")
            file.inputStream().buffered(BUFFER_SIZE).use { input ->
                val buffer = ByteArray(BUFFER_SIZE)
                var bytesRead: Int
                while (input.read(buffer).also { bytesRead = it } != -1) {
                    md.update(buffer, 0, bytesRead)
                }
            }
            md.digest().joinToString("") { "%02x".format(it) }
        } catch (e: Exception) {
            android.util.Log.e(TAG, "计算MD5失败: ${file.name}", e)
            null
        }
    }
    
    /**
     * 确定冲突文件（双方都有，但内容不同）
     */
    fun findConflicts(compareResults: List<CompareResult>): List<CompareResult.Both> {
        return compareResults
            .filterIsInstance<CompareResult.Both>()
            .filter { it.isDifferent }
    }
    
    /**
     * 确定需要从本地上传到远程的文件
     * 包括：仅本地存在的文件 + 双方都存在但内容不同的文件
     */
    fun findFilesToUpload(compareResults: List<CompareResult>): List<LocalFileInfo> {
        val localOnlyFiles = compareResults
            .filterIsInstance<CompareResult.LocalOnly>()
            .map { it.localFile }
        
        val differentFiles = compareResults
            .filterIsInstance<CompareResult.Both>()
            .filter { it.isDifferent }
            .map { it.localFile }
        
        return localOnlyFiles + differentFiles
    }
    
    /**
     * 确定需要从远程下载到本地的文件
     * 包括：仅远程存在的文件 + 双方都存在但内容不同的文件
     */
    fun findFilesToDownload(compareResults: List<CompareResult>): List<SmbFileInfo> {
        val remoteOnlyFiles = compareResults
            .filterIsInstance<CompareResult.RemoteOnly>()
            .map { it.remoteFile }
        
        val differentFiles = compareResults
            .filterIsInstance<CompareResult.Both>()
            .filter { it.isDifferent }
            .map { it.remoteFile }
        
        return remoteOnlyFiles + differentFiles
    }
    
    /**
     * 统计差异信息
     */
    data class DiffSummary(
        val localOnlyCount: Int,
        val remoteOnlyCount: Int,
        val conflictCount: Int,
        val sameCount: Int
    )
    
    /**
     * 生成差异摘要
     */
    fun generateDiffSummary(compareResults: List<CompareResult>): DiffSummary {
        var localOnlyCount = 0
        var remoteOnlyCount = 0
        var conflictCount = 0
        var sameCount = 0
        
        for (result in compareResults) {
            when (result) {
                is CompareResult.LocalOnly -> localOnlyCount++
                is CompareResult.RemoteOnly -> remoteOnlyCount++
                is CompareResult.Both -> {
                    if (result.isDifferent) {
                        conflictCount++
                    } else {
                        sameCount++
                    }
                }
            }
        }
        
        return DiffSummary(
            localOnlyCount = localOnlyCount,
            remoteOnlyCount = remoteOnlyCount,
            conflictCount = conflictCount,
            sameCount = sameCount
        )
    }
}
