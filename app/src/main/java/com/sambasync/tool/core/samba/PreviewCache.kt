package com.sambasync.tool.core.samba

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

enum class PreviewKind(val limit: Long) {
    TEXT(5L shl 20), IMAGE(16L shl 20), AUDIO(32L shl 20), VIDEO(64L shl 20), OFFICE(16L shl 20)
}

@Singleton
class PreviewCache @Inject constructor(@ApplicationContext context: Context, private val remote: SyncRemoteStore) {
    private val directory = File(context.cacheDir, "smb-previews")
    private val reservations = mutableMapOf<File, Long>()
    private val maxTotal = 96L shl 20
    private val reserveSpace = 2L shl 20
    private val maxViewerAge = 30 * 60 * 1000L

    /** Startup and admission share the same lock so another open preview can never be swept. */
    @Synchronized fun recover() {
        val cutoff = System.currentTimeMillis() - maxViewerAge
        directory.listFiles()?.filter { it !in reservations && (it.extension != "view" || it.lastModified() < cutoff) }
            ?.forEach(File::delete)
    }

    suspend fun size(userId: String, path: String): Long = withContext(Dispatchers.IO) {
        val a = remote.access(userId, path)
        val item = a.store.stat(a.path) ?: throw IOException("文件已移除")
        if (item.isDirectory) throw IOException("请选择文件")
        item.size
    }

    private fun reserve(kind: PreviewKind, bytes: Long): File = synchronized(this) {
        if (bytes > kind.limit) throw IOException("超过此类型的预览上限，请从文件页下载")
        if (!directory.isDirectory && !directory.mkdirs()) throw IOException("无法创建预览缓存")
        recover()
        val required = if (bytes < 0) kind.limit else bytes
        val external = directory.listFiles().orEmpty().filter { it !in reservations }.sumOf { it.length() }
        if (required > maxTotal - external - reservations.values.sum() || directory.usableSpace - reserveSpace < required)
            throw IOException("预览空间不足，请关闭其他预览或另选下载位置")
        val file = File(directory, UUID.randomUUID().toString() + if (kind == PreviewKind.OFFICE) ".view" else ".tmp")
        check(file.createNewFile())
        reservations[file] = required
        file
    }

    suspend fun load(userId: String, path: String, kind: PreviewKind): File {
        val (access, entry) = withContext(Dispatchers.IO) {
            val a = remote.access(userId, path)
            val item = a.store.stat(a.path) ?: throw IOException("文件已移除")
            if (item.isDirectory) throw IOException("请选择文件")
            a to item
        }
        return cache(kind, entry.size) { access.store.read(access.path) }
    }

    internal suspend fun cache(kind: PreviewKind, size: Long, open: suspend () -> InputStream): File {
        var owned: File? = null
        try {
            return withContext(Dispatchers.IO) {
                val file = reserve(kind, size)
                owned = file
                file.outputStream().use { output ->
                    open().use { copyChecked(it, output, kind.limit, size.takeIf { n -> n >= 0 }) }
                }
                file
            }
        } catch (e: Throwable) { owned?.let(::release); throw e }
    }

    @Synchronized fun release(file: File) {
        if (file.parentFile == directory) { reservations.remove(file); file.delete() }
    }

    @Synchronized fun handedToViewer(file: File) {
        if (reservations.remove(file) != null) file.setLastModified(System.currentTimeMillis())
    }
}
