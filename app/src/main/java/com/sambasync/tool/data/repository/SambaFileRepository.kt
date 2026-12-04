package com.sambasync.tool.data.repository

import com.sambasync.tool.core.samba.FileTransferService
import com.sambasync.tool.core.samba.PreviewCache
import com.sambasync.tool.core.samba.PreviewKind
import com.sambasync.tool.data.model.SmbFileInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SambaFileRepository @Inject constructor(private val files: FileTransferService, private val previews: PreviewCache) {
    fun pages(userId: String, remotePath: String, pageSize: Int = 150, credentialVersion: Long? = null) =
        files.pages(userId, remotePath, pageSize, credentialVersion)

    suspend fun listRemoteFiles(userId: String, remotePath: String): Flow<List<SmbFileInfo>> = flow {
        emit(listFiles(userId, remotePath))
    }

    suspend fun listFiles(userId: String, remotePath: String) = buildList {
        pages(userId, remotePath).collect { addAll(it) }
    }

    suspend fun uploadFile(userId: String, localFile: File, remotePath: String) = files.uploadFile(userId, localFile, remotePath)
    suspend fun downloadFile(userId: String, remotePath: String, localFile: File) = files.downloadFile(userId, remotePath, localFile)

    suspend fun deleteFile(userId: String, remotePath: String, expected: SmbFileInfo? = null) = withContext(Dispatchers.IO) {
        resultOf { files.editEntry(userId, remotePath, expected, null) }
    }
    suspend fun createFolder(userId: String, remotePath: String) = withContext(Dispatchers.IO) {
        resultOf { files.createFolder(userId, remotePath) }
    }
    suspend fun renameFile(userId: String, oldPath: String, newPath: String, expected: SmbFileInfo? = null) =
        withContext(Dispatchers.IO) { resultOf { files.editEntry(userId, oldPath, expected, newPath) } }

    suspend fun preview(userId: String, remotePath: String, kind: PreviewKind) = previews.load(userId, remotePath, kind)
    suspend fun previewSize(userId: String, remotePath: String) = previews.size(userId, remotePath)
    fun releasePreview(file: File) = previews.release(file)
    fun handOffPreview(file: File) = previews.handedToViewer(file)
}
