package com.sambasync.tool.core.samba

import android.graphics.Bitmap
import com.sambasync.tool.data.model.SmbFileInfo
import jcifs.smb.GuardedSmbHandle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject

internal fun SmbFileInfo.matchesThumbnailEntry(rootIdentity: String, index: Long, size: Long, modifiedAt: Long): Boolean =
    index != 0L && remoteIdentity == "$rootIdentity|$index" && fileSize == size && lastModified == modifiedAt

class SmbThumbnailLoader @Inject constructor(private val remote: SyncRemoteStore) {
    suspend fun load(userId: String, credentialVersion: Long, file: SmbFileInfo, sizePx: Int): Bitmap? {
        if (file.isDirectory || !file.canRead || file.remoteIdentity == null || file.fileSize <= 0 || sizePx <= 0) return null
        val image = file.isImage()
        if (!image && !file.isVideo()) return null
        val target = sizePx.coerceAtMost(512)
        return withContext(Dispatchers.IO) {
            withTimeoutOrNull(15_000L) {
                val job = currentCoroutineContext()
                try {
                    val access = remote.access(userId, file.filePath, credentialVersion)
                    fun checkActive() {
                        job.ensureActive()
                        access.session.check()
                    }
                    checkActive()
                    access.session.file(file.filePath).use { resource ->
                        checkActive()
                        GuardedSmbHandle.existing(resource, false, false).use { handle ->
                            checkActive()
                            if (!file.matchesThumbnailEntry(access.store.identity, handle.index(), handle.initialSize(), handle.modifiedAt())) {
                                return@withTimeoutOrNull null
                            }
                            val limit = if (image) THUMBNAIL_IMAGE_BYTES else THUMBNAIL_VIDEO_BYTES
                            ThumbnailRangeReader(file.fileSize, limit, ::checkActive, handle::readAt).use { source ->
                                val bitmap = if (image) decodeImageThumbnail(source, target) else decodeVideoThumbnail(source, target)
                                source.verifyRead()
                                bitmap
                            }
                        }
                    }.also { checkActive() }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    job.ensureActive()
                    null
                }
            }
        }
    }
}
