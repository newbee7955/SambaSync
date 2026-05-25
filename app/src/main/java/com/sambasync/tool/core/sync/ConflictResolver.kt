package com.sambasync.tool.core.sync

import com.sambasync.tool.data.model.ConflictStrategy
import com.sambasync.tool.data.model.LocalFileInfo
import com.sambasync.tool.data.model.SmbFileInfo
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 冲突解决器
 * 根据配置的冲突策略处理文件冲突
 */
@Singleton
class ConflictResolver @Inject constructor() {
    
    /**
     * 冲突解决结果
     */
    sealed class ResolutionResult {
        // 保留本地文件，覆盖远程文件
        data class KeepLocal(val localFile: LocalFileInfo, val remoteFile: SmbFileInfo) : ResolutionResult()
        
        // 保留远程文件，覆盖本地文件
        data class KeepRemote(val localFile: LocalFileInfo, val remoteFile: SmbFileInfo) : ResolutionResult()
        
        // 保留双方文件，需要重命名
        data class KeepBoth(
            val localFile: LocalFileInfo,
            val remoteFile: SmbFileInfo,
            val renamedLocalName: String?,
            val renamedRemoteName: String?
        ) : ResolutionResult()
        
        // 需要手动选择
        data class NeedManualChoice(val localFile: LocalFileInfo, val remoteFile: SmbFileInfo) : ResolutionResult()
    }
    
    /**
     * 解决冲突
     * @param localFile 本地文件信息
     * @param remoteFile 远程文件信息
     * @param strategy 冲突策略
     * @return 冲突解决结果
     */
    fun resolveConflict(
        localFile: LocalFileInfo,
        remoteFile: SmbFileInfo,
        strategy: ConflictStrategy
    ): ResolutionResult {
        return when (strategy) {
            ConflictStrategy.PREFER_LOCAL -> {
                ResolutionResult.KeepLocal(localFile, remoteFile)
            }
            
            ConflictStrategy.PREFER_REMOTE -> {
                ResolutionResult.KeepRemote(localFile, remoteFile)
            }
            
            ConflictStrategy.KEEP_BOTH -> {
                val timestamp = System.currentTimeMillis()
                val localNewName = generateRenamedFileName(localFile.fileName, "local", timestamp)
                val remoteNewName = generateRenamedFileName(remoteFile.fileName, "remote", timestamp)
                ResolutionResult.KeepBoth(
                    localFile = localFile,
                    remoteFile = remoteFile,
                    renamedLocalName = localNewName,
                    renamedRemoteName = remoteNewName
                )
            }
            
            ConflictStrategy.MANUAL_CHOOSE -> {
                ResolutionResult.NeedManualChoice(localFile, remoteFile)
            }
            
            ConflictStrategy.PREFER_NEWER -> {
                // 根据修改时间判断
                if (localFile.lastModified > remoteFile.lastModified) {
                    ResolutionResult.KeepLocal(localFile, remoteFile)
                } else {
                    ResolutionResult.KeepRemote(localFile, remoteFile)
                }
            }
        }
    }
    
    /**
     * 批量解决冲突
     */
    fun resolveConflicts(
        conflicts: List<Pair<LocalFileInfo, SmbFileInfo>>,
        strategy: ConflictStrategy
    ): List<ResolutionResult> {
        return conflicts.map { (localFile, remoteFile) ->
            resolveConflict(localFile, remoteFile, strategy)
        }
    }
    
    /**
     * 生成重命名的文件名
     * 格式：文件名_标签_时间戳.扩展名
     * 例如：document_local_1234567890.pdf
     */
    private fun generateRenamedFileName(originalName: String, tag: String, timestamp: Long): String {
        val dotIndex = originalName.lastIndexOf('.')
        return if (dotIndex > 0) {
            val name = originalName.substring(0, dotIndex)
            val extension = originalName.substring(dotIndex)
            "${name}_${tag}_${timestamp}${extension}"
        } else {
            "${originalName}_${tag}_${timestamp}"
        }
    }
    
    /**
     * 根据策略获取操作描述
     */
    fun getStrategyDescription(strategy: ConflictStrategy): String {
        return when (strategy) {
            ConflictStrategy.PREFER_LOCAL -> "以本地文件为准，覆盖远程文件"
            ConflictStrategy.PREFER_REMOTE -> "以远程文件为准，覆盖本地文件"
            ConflictStrategy.KEEP_BOTH -> "保留双方文件，自动重命名"
            ConflictStrategy.MANUAL_CHOOSE -> "手动选择保留哪个文件"
            ConflictStrategy.PREFER_NEWER -> "保留修改时间较新的文件"
        }
    }
    
    /**
     * 判断是否需要用户交互
     */
    fun needsUserInteraction(result: ResolutionResult): Boolean {
        return result is ResolutionResult.NeedManualChoice
    }
    
    /**
     * 获取所有需要用户交互的冲突
     */
    fun filterManualChoices(results: List<ResolutionResult>): List<ResolutionResult.NeedManualChoice> {
        return results.filterIsInstance<ResolutionResult.NeedManualChoice>()
    }
}
