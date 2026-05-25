package com.sambasync.tool.core.samba

import android.util.Log
import com.sambasync.tool.data.model.SmbFileInfo
import com.sambasync.tool.data.model.TransferDirection
import com.sambasync.tool.data.model.TransferTask
import jcifs.CIFSContext
import jcifs.smb.SmbFile
import jcifs.smb.SmbRandomAccessFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.yield
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 文件传输服务
 * 实现文件上传、下载、断点续传功能
 * 对应设计文档4.1.3节的SMB协议操作封装
 */
@Singleton
class FileTransferService @Inject constructor() {
    
    // 缓冲区大小：8KB
    private val bufferSize = 8192
    
    /**
     * 列出远程目录文件
     * @param context CIFS上下文
     * @param remotePath 远程路径
     * @return 文件列表Flow
     */
    fun listFiles(context: CIFSContext, remotePath: String): Flow<List<SmbFileInfo>> = flow {
        Log.d(TAG, "开始列出文件: remotePath=$remotePath")
        val smbFile = SmbFile(remotePath, context)
        
        if (!smbFile.exists()) {
            Log.w(TAG, "路径不存在: $remotePath")
            emit(emptyList())
            return@flow
        }
        
        if (!smbFile.isDirectory) {
            Log.w(TAG, "路径不是目录: $remotePath")
            emit(emptyList())
            return@flow
        }
        
        val files = smbFile.listFiles()
        if (files == null) {
            Log.w(TAG, "无法列出目录内容: $remotePath")
            emit(emptyList())
            return@flow
        }
        
        Log.d(TAG, "找到 ${files.size} 个文件")
        val fileInfoList = files.map { file ->
            SmbFileInfo(
                fileName = file.name.trimEnd('/'),
                filePath = file.path,
                fileSize = if (file.isDirectory) 0 else file.length(),
                lastModified = file.lastModified,
                isDirectory = file.isDirectory,
                mimeType = getMimeType(file.name),
                canRead = file.canRead(),
                canWrite = file.canWrite()
            )
        }
        
        emit(fileInfoList)
        Log.d(TAG, "文件列表返回成功")
    }.flowOn(Dispatchers.IO)
    
    /**
     * 上传文件（支持断点续传）
     * @param context CIFS上下文
     * @param localFile 本地文件
     * @param remotePath 远程路径
     * @param resumeFromByte 从哪个字节开始续传（0表示从头开始）
     * @return 进度Flow (已传输字节数)
     */
    fun uploadFile(
        context: CIFSContext,
        localFile: File,
        remotePath: String,
        resumeFromByte: Long = 0
    ): Flow<Long> = flow {
        Log.d(TAG, "开始上传文件: ${localFile.absolutePath} -> $remotePath")
        Log.d(TAG, "文件大小: ${localFile.length()} 字节, 续传位置: $resumeFromByte")
        
        try {
            if (!localFile.exists()) {
                Log.e(TAG, "本地文件不存在: ${localFile.absolutePath}")
                throw Exception("本地文件不存在: ${localFile.absolutePath}")
            }
            
            if (!localFile.canRead()) {
                Log.e(TAG, "无法读取本地文件: ${localFile.absolutePath}")
                throw Exception("无法读取本地文件: ${localFile.absolutePath}")
            }
            
            val smbFile = SmbFile(remotePath, context)
            val totalSize = localFile.length()
            val localLastModified = localFile.lastModified()
            
            Log.d(TAG, "准备上传文件: ${localFile.name}")
            Log.d(TAG, "远程路径: $remotePath")
            Log.d(TAG, "文件大小: $totalSize")
            Log.d(TAG, "续传位置: $resumeFromByte")
            
            // 验证本地文件
            if (!localFile.exists()) {
                Log.e(TAG, "本地文件不存在: ${localFile.absolutePath}")
                throw Exception("本地文件不存在: ${localFile.absolutePath}")
            }
            
            if (!localFile.canRead()) {
                Log.e(TAG, "本地文件不可读: ${localFile.absolutePath}")
                throw Exception("本地文件不可读: ${localFile.absolutePath}")
            }
            
            // 验证远程路径的父目录
            val parentPath = remotePath.substring(0, remotePath.lastIndexOf('/'))
            val parentDir = SmbFile(parentPath, context)
            
            if (!parentDir.exists()) {
                Log.e(TAG, "远程父目录不存在: $parentPath")
                throw Exception("远程父目录不存在: $parentPath")
            }
            
            if (!parentDir.isDirectory) {
                Log.e(TAG, "远程路径不是目录: $parentPath")
                throw Exception("远程路径不是目录: $parentPath")
            }
            
            Log.d(TAG, "开始上传文件到远程路径: $remotePath")
            
            // 使用RandomAccessFile支持断点续传
            RandomAccessFile(localFile, "r").use { raf ->
                raf.seek(resumeFromByte)
                
                // 使用SmbRandomAccessFile支持断点写入
                SmbRandomAccessFile(smbFile, "rw").use { smbRaf ->
                    smbRaf.seek(resumeFromByte)
                    
                    val buffer = ByteArray(bufferSize)
                    var bytesRead: Int
                    var totalBytesTransferred = resumeFromByte
                    
                    Log.d(TAG, "开始写入数据...")
                    
                    while (raf.read(buffer).also { bytesRead = it } != -1) {
                        yield()
                        smbRaf.write(buffer, 0, bytesRead)
                        totalBytesTransferred += bytesRead
                        emit(totalBytesTransferred)
                    }
                    
                    Log.d(TAG, "数据写入完成，共传输 $totalBytesTransferred 字节")
                }
            }
            
            // 验证上传是否成功
            if (smbFile.exists()) {
                val remoteSize = smbFile.length()
                Log.d(TAG, "上传验证成功 - 远程文件大小: $remoteSize 字节")
                
                if (remoteSize != totalSize) {
                    Log.w(TAG, "警告: 上传文件大小不匹配 - 本地: $totalSize, 远程: $remoteSize")
                }
            } else {
                Log.e(TAG, "错误: 上传后远程文件不存在")
                throw Exception("上传失败: 文件未成功写入远程服务器")
            }
            
            // 上传完成后，尝试同步远程文件的修改时间为本地文件的修改时间
            try {
                smbFile.setLastModified(localLastModified)
                Log.d(TAG, "已同步远程文件修改时间: $localLastModified")
            } catch (e: Exception) {
                Log.w(TAG, "无法同步远程文件修改时间（服务器可能不支持）: ${e.message}")
            }
        } catch (e: jcifs.smb.SmbAuthException) {
            Log.e(TAG, "上传认证失败: ${e.message}", e)
            throw Exception("上传认证失败，请检查账号密码: ${e.message}")
        } catch (e: jcifs.smb.SmbException) {
            Log.e(TAG, "上传SMB错误: ${e.message}", e)
            throw Exception("上传SMB错误: ${e.message}")
        } catch (e: java.net.SocketTimeoutException) {
            Log.e(TAG, "上传超时: ${e.message}", e)
            throw Exception("上传超时，请检查网络连接: ${e.message}")
        } catch (e: java.net.ConnectException) {
            Log.e(TAG, "无法连接到服务器: ${e.message}", e)
            throw Exception("无法连接到服务器: ${e.message}")
        } catch (e: Exception) {
            Log.e(TAG, "上传失败: ${e.message}", e)
            throw e
        }
    }.flowOn(Dispatchers.IO)
    
    /**
     * 下载文件（支持断点续传）
     * @param context CIFS上下文
     * @param remotePath 远程路径
     * @param localFile 本地文件
     * @param resumeFromByte 从哪个字节开始续传
     * @return 进度Flow (已传输字节数)
     */
    fun downloadFile(
        context: CIFSContext,
        remotePath: String,
        localFile: File,
        resumeFromByte: Long = 0
    ): Flow<Long> = flow {
        Log.d(TAG, "开始下载文件: $remotePath -> ${localFile.absolutePath}")
        Log.d(TAG, "续传位置: $resumeFromByte")
        
        try {
            val smbFile = SmbFile(remotePath, context)
            
            if (!smbFile.exists()) {
                Log.e(TAG, "远程文件不存在: $remotePath")
                throw Exception("远程文件不存在: $remotePath")
            }
            
            val remoteSize = smbFile.length()
            val remoteLastModified = smbFile.lastModified
            Log.d(TAG, "远程文件大小: $remoteSize 字节, 修改时间: $remoteLastModified")
            
            // 确保本地目录存在
            localFile.parentFile?.let { parent ->
                if (!parent.exists()) {
                    Log.d(TAG, "创建本地目录: ${parent.absolutePath}")
                    val created = parent.mkdirs()
                    if (!created && !parent.exists()) {
                        Log.e(TAG, "无法创建本地目录: ${parent.absolutePath}")
                        throw Exception("无法创建本地目录: ${parent.absolutePath}")
                    }
                }
            }
            
            // 使用RandomAccessFile支持断点续传
            RandomAccessFile(localFile, "rw").use { raf ->
                raf.seek(resumeFromByte)
                
                SmbRandomAccessFile(smbFile, "r").use { smbRaf ->
                    smbRaf.seek(resumeFromByte)
                    
                    val buffer = ByteArray(bufferSize)
                    var bytesRead: Int
                    var totalBytesTransferred = resumeFromByte
                    
                    while (smbRaf.read(buffer).also { bytesRead = it } != -1) {
                        yield()
                        raf.write(buffer, 0, bytesRead)
                        totalBytesTransferred += bytesRead
                        emit(totalBytesTransferred)
                    }
                    
                    Log.d(TAG, "下载完成: 共传输 $totalBytesTransferred 字节")
                }
            }
            
            // 下载完成后，同步本地文件的修改时间为远程文件的修改时间
            try {
                val success = localFile.setLastModified(remoteLastModified)
                if (success) {
                    Log.d(TAG, "已同步本地文件修改时间: $remoteLastModified")
                } else {
                    Log.w(TAG, "无法设置本地文件修改时间")
                }
            } catch (e: Exception) {
                Log.w(TAG, "同步本地文件修改时间失败: ${e.message}")
            }
        } catch (e: jcifs.smb.SmbAuthException) {
            Log.e(TAG, "下载认证失败: ${e.message}", e)
            throw Exception("下载认证失败，请检查账号密码: ${e.message}")
        } catch (e: jcifs.smb.SmbException) {
            Log.e(TAG, "下载SMB错误: ${e.message}", e)
            throw Exception("下载SMB错误: ${e.message}")
        } catch (e: java.net.SocketTimeoutException) {
            Log.e(TAG, "下载超时: ${e.message}", e)
            throw Exception("下载超时，请检查网络连接: ${e.message}")
        } catch (e: java.net.ConnectException) {
            Log.e(TAG, "无法连接到服务器: ${e.message}", e)
            throw Exception("无法连接到服务器: ${e.message}")
        } catch (e: Exception) {
            Log.e(TAG, "下载失败: ${e.message}", e)
            throw e
        }
    }.flowOn(Dispatchers.IO)
    
    /**
     * 删除远程文件或目录
     */
    suspend fun deleteRemoteFile(context: CIFSContext, remotePath: String): Result<Unit> {
        return try {
            val smbFile = SmbFile(remotePath, context)
            if (smbFile.exists()) {
                smbFile.delete()
            }
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
    
    /**
     * 创建远程文件夹
     */
    suspend fun createRemoteFolder(context: CIFSContext, remotePath: String): Result<Unit> {
        return try {
            Log.d(TAG, "开始创建远程文件夹: $remotePath")
            val smbFile = SmbFile(remotePath, context)
            
            // 检查目录是否已存在
            if (smbFile.exists()) {
                Log.w(TAG, "目录已存在: $remotePath")
                return Result.success(Unit)
            }
            
            // 标准化路径：移除末尾的 /
            val normalizedPath = remotePath.trimEnd('/')
            Log.d(TAG, "标准化路径: $normalizedPath")
            
            // 提取父目录路径
            // smb://server/share/folder/subfolder -> smb://server/share/folder/
            val lastSlashIndex = normalizedPath.lastIndexOf('/')
            if (lastSlashIndex > 0) {
                val parentPath = normalizedPath.substring(0, lastSlashIndex + 1)
                Log.d(TAG, "父目录路径: $parentPath")
                
                // 检查是否是根共享目录（如 smb://server/share/）
                val isRootShare = parentPath.count { it == '/' } <= 3
                
                if (!isRootShare) {
                    // 非根共享目录，需要检查父目录是否存在
                    val parentFile = SmbFile(parentPath, context)
                    if (!parentFile.exists()) {
                        Log.e(TAG, "父目录不存在: $parentPath")
                        return Result.failure(Exception("父目录不存在: $parentPath"))
                    }
                    if (!parentFile.isDirectory) {
                        Log.e(TAG, "父路径不是目录: $parentPath")
                        return Result.failure(Exception("父路径不是目录"))
                    }
                    Log.d(TAG, "父目录验证通过")
                } else {
                    Log.d(TAG, "目标是根共享目录下的子目录，跳过父目录检查")
                }
            }
            
            // 创建目录
            Log.d(TAG, "执行创建目录操作...")
            smbFile.mkdirs()
            
            // 验证创建是否成功
            if (smbFile.exists()) {
                Log.d(TAG, "目录创建成功: $remotePath")
                Result.success(Unit)
            } else {
                Log.e(TAG, "目录创建失败，创建后不存在: $remotePath")
                Result.failure(Exception("目录创建失败，请检查权限"))
            }
        } catch (e: Exception) {
            Log.e(TAG, "创建目录异常: ${e.message}", e)
            Result.failure(Exception("创建失败: ${e.message}"))
        }
    }
    
    /**
     * 重命名远程文件
     */
    suspend fun renameRemoteFile(
        context: CIFSContext,
        oldPath: String,
        newPath: String
    ): Result<Unit> {
        return try {
            val oldFile = SmbFile(oldPath, context)
            val newFile = SmbFile(newPath, context)
            if (oldFile.exists()) {
                oldFile.renameTo(newFile)
            }
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
    
    /**
     * 计算文件MD5
     */
    suspend fun calculateMD5(file: File): String {
        val md = MessageDigest.getInstance("MD5")
        BufferedInputStream(file.inputStream()).use { bis ->
            val buffer = ByteArray(bufferSize)
            var bytesRead: Int
            while (bis.read(buffer).also { bytesRead = it } != -1) {
                md.update(buffer, 0, bytesRead)
            }
        }
        
        return md.digest().joinToString("") { "%02x".format(it) }
    }
    
    /**
     * 计算远程文件MD5
     */
    suspend fun calculateRemoteMD5(context: CIFSContext, remotePath: String): String {
        val smbFile = SmbFile(remotePath, context)
        val md = MessageDigest.getInstance("MD5")
        
        smbFile.inputStream.use { input ->
            BufferedInputStream(input).use { bis ->
                val buffer = ByteArray(bufferSize)
                var bytesRead: Int
                while (bis.read(buffer).also { bytesRead = it } != -1) {
                    md.update(buffer, 0, bytesRead)
                }
            }
        }
        
        return md.digest().joinToString("") { "%02x".format(it) }
    }
    
    /**
     * 获取文件MIME类型
     */
    private fun getMimeType(fileName: String): String {
        val extension = fileName.substringAfterLast('.', "").lowercase()
        return when (extension) {
            // 图片
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "gif" -> "image/gif"
            "bmp" -> "image/bmp"
            "webp" -> "image/webp"
            
            // 视频
            "mp4" -> "video/mp4"
            "avi" -> "video/x-msvideo"
            "mkv" -> "video/x-matroska"
            "mov" -> "video/quicktime"
            
            // 文档
            "pdf" -> "application/pdf"
            "doc" -> "application/msword"
            "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
            "xls" -> "application/vnd.ms-excel"
            "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            "txt" -> "text/plain"
            
            // 压缩
            "zip" -> "application/zip"
            "rar" -> "application/x-rar-compressed"
            "7z" -> "application/x-7z-compressed"
            
            else -> "application/octet-stream"
        }
    }
    
    /**
     * 根据文件大小计算分块大小
     * 对应设计文档3.2.3节的分块规则
     */
    fun calculateBlockSize(fileSize: Long): Int {
        return when {
            fileSize < 10 * 1024 * 1024 -> fileSize.toInt() // 小文件不分块
            fileSize < 100 * 1024 * 1024 -> 2 * 1024 * 1024 // 中等文件2MB
            else -> 5 * 1024 * 1024 // 大文件5MB
        }
    }
    
    companion object {
        private const val TAG = "FileTransferService"
    }
}
