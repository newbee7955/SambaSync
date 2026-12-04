package com.sambasync.tool.core.storage

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest

/** The caller holds the verified newly-created object's descriptor at its current end. */
internal suspend fun appendVerifiedContent(
    source: InputStream, existing: InputStream, offset: Long, output: OutputStream,
    size: Long, expectedHash: String, onProgress: CopyProgress
) {
    if (offset !in 0..size) throw ReviewRequiredException("暂存长度已改变，请重新核对")
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(64 * 1024)
    val prefix = ByteArray(buffer.size)
    val job = currentCoroutineContext()
    var position = 0L
    while (position < offset) {
        job.ensureActive()
        val count = source.read(buffer, 0, minOf(buffer.size.toLong(), offset - position).toInt())
        if (count <= 0) throw ReviewRequiredException("源文件已缩短")
        var read = 0
        while (read < count) {
            val n = existing.read(prefix, read, count - read)
            if (n <= 0) throw ReviewRequiredException("暂存文件已缩短")
            read += n
        }
        for (i in 0 until count) {
            if (buffer[i] != prefix[i]) throw ReviewRequiredException("暂存的内容已改变，已保留现有文件")
        }
        digest.update(buffer, 0, count)
        position += count
    }
    if (existing.read() != -1) throw ReviewRequiredException("暂存文件在核对期间发生变化")
    onProgress.startingAt(position)
    while (true) {
        job.ensureActive()
        val n = source.read(buffer)
        if (n == -1) break
        if (n == 0 || n > size - position) throw ReviewRequiredException("源文件大小与预览不符")
        output.write(buffer, 0, n)
        digest.update(buffer, 0, n)
        position += n
        onProgress.copied(position)
    }
    onProgress.verifying()
    if (position != size || digest.digest().hex() != expectedHash) throw ReviewRequiredException("文件内容与预览不符")
    output.flush()
}
