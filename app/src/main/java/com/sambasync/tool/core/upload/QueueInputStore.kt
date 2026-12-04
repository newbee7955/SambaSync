package com.sambasync.tool.core.upload

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.sambasync.tool.core.samba.TransferProof
import com.sambasync.tool.core.samba.copyChecked
import com.sambasync.tool.core.samba.requirePrivateSource
import com.sambasync.tool.core.storage.ReviewRequiredException
import com.sambasync.tool.core.storage.StoreEntry
import com.sambasync.tool.data.model.UploadTask
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class QueueInputStore @Inject constructor(@ApplicationContext private val context: Context) {
    // Android may expose the same sandbox through /data/user/0 and /data/data.
    private val directory = File(context.noBackupFilesDir.canonicalFile, "transfer-inputs")
    private fun file(id: String): File {
        if (UUID.fromString(id).toString() != id) throw SecurityException("暂存任务标识无效")
        if (directory.canonicalFile != directory) throw SecurityException("暂存目录身份已变化")
        return File(directory, "$id.bin")
    }

    private fun recorded(task: UploadTask, target: File): Boolean {
        val saved = File(task.localFilePath)
        return saved.name == target.name && saved.parentFile?.canonicalFile == directory &&
            !Files.isSymbolicLink(target.toPath()) && target.canonicalFile == target
    }

    internal fun selectedFile(path: String): File = requirePrivateSource(File(path),
        listOf(context.cacheDir, context.filesDir, context.noBackupFilesDir))

    internal fun uriSize(uri: Uri): Long? = context.contentResolver.query(
        uri, arrayOf(OpenableColumns.SIZE), null, null, null
    )?.use { cursor ->
        val col = cursor.getColumnIndex(OpenableColumns.SIZE)
        if (col >= 0 && cursor.moveToFirst() && !cursor.isNull(col)) cursor.getLong(col).takeIf { it >= 0 } else null
    }

    internal fun openUri(uri: Uri): InputStream = context.contentResolver.openInputStream(uri)
        ?: throw SecurityException("源文件不可读，请重新选择")

    internal suspend fun stage(id: String, size: Long?, open: () -> InputStream): Pair<File, TransferProof> {
        if (!directory.isDirectory && !directory.mkdirs()) throw IOException("无法创建队列暂存目录")
        val max = (directory.usableSpace - (2L shl 20)).coerceAtLeast(0)
        if (size != null && size > max) throw IOException("暂存空间不足")
        val target = file(id)
        if (!target.createNewFile()) throw IOException("暂存文件已存在")
        try {
            val proof = target.outputStream().use { out ->
                open().use { copyChecked(it, out, max, size) }.also { out.fd.sync() }
            }
            if (!target.setReadOnly()) throw IOException("无法保护暂存输入")
            return target to proof
        } catch (e: Throwable) { target.delete(); throw e }
    }

    internal fun owned(task: UploadTask): File {
        val target = file(task.taskId)
        if (!recorded(task, target) || !target.isFile)
            throw ReviewRequiredException("暂存输入不可用，请重新选择文件")
        return target
    }

    fun release(task: UploadTask) {
        if (task.transferDirection == "UPLOAD" && task.sourceSha256 != null) {
            val owned = file(task.taskId)
            if (recorded(task, owned)) owned.delete()
        }
    }

    internal fun recover(liveIds: Set<String>) {
        if (directory.canonicalFile != directory) return
        val cutoff = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
        directory.listFiles().orEmpty().filter { it.extension == "bin" && it.nameWithoutExtension !in liveIds &&
            it.lastModified() < cutoff && runCatching { file(it.nameWithoutExtension) == it }.getOrDefault(false)
        }.forEach(File::delete)
    }
}

internal fun StoreEntry.queueVersion() = "${identity ?: "?"}|$modifiedAt|$size"
