package com.sambasync.tool.core.samba

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.IOException
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest

internal data class TransferProof(val bytes: Long, val sha256: String)

internal fun requirePrivateTarget(file: File, allowed: List<File>) {
    val absolute = file.absoluteFile.toPath()
    val actual = file.canonicalFile.toPath()
    if (absolute == absolute.normalize() && allowed.any { root ->
            val trusted = root.canonicalFile.toPath()
            // Android exposes its own root with more than one spelling. Children still must
            // resolve under that root with every original path component intact.
            listOf(root.absoluteFile.toPath(), trusted).any { prefix ->
                absolute != prefix && absolute.startsWith(prefix) && actual == trusted.resolve(prefix.relativize(absolute))
            }
        }) return
    throw SecurityException("请用系统选择器授权文件位置")
}

internal fun requirePrivateSource(file: File, allowed: List<File>): File {
    requirePrivateTarget(file, allowed)
    return file.canonicalFile.takeIf { it.isFile && it.canRead() }
        ?: throw SecurityException("本地源不可读，请重新选择")
}

internal suspend fun copyChecked(
    input: InputStream,
    output: OutputStream?,
    maxBytes: Long,
    expectedSize: Long? = null,
    check: suspend () -> Unit = {},
    progress: suspend (Long) -> Unit = {}
): TransferProof {
    if (maxBytes < 0 || (expectedSize != null && expectedSize !in 0..maxBytes)) throw IOException("文件超过读取上限")
    val buffer = ByteArray(128 * 1024)
    val digest = MessageDigest.getInstance("SHA-256")
    var bytes = 0L
    val limit = expectedSize ?: maxBytes
    val job = currentCoroutineContext()
    while (true) {
        job.ensureActive()
        check()
        val remaining = limit - bytes
        val request = if (remaining >= buffer.size) buffer.size else remaining.toInt() + 1
        val count = input.read(buffer, 0, request)
        if (count == -1) break
        if (count <= 0 || count > remaining) throw IOException("文件已变化或超过读取上限")
        output?.write(buffer, 0, count)
        digest.update(buffer, 0, count)
        bytes += count
        progress(bytes)
    }
    if (expectedSize != null && bytes != expectedSize) throw IOException("读取长度与源文件不一致")
    return TransferProof(bytes, digest.digest().joinToString("") { "%02x".format(it) })
}

internal class ProgressGate(private val intervalMs: Long = 1000L) {
    private var previous: Long? = null

    fun due(nowMs: Long): Boolean {
        val last = previous
        if (last != null && nowMs - last < intervalMs) return false
        previous = nowMs
        return true
    }
}
