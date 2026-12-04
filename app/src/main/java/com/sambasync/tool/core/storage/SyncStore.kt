package com.sambasync.tool.core.storage

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.text.Normalizer
import java.util.Locale

class ReviewRequiredException(message: String) : IOException(message)

data class StoreEntry(
    val name: String,
    val isDirectory: Boolean,
    val size: Long,
    val modifiedAt: Long,
    val identity: String? = null,
    val timeUncertaintyMs: Long? = null
)

/** Only copied() reports new payload writes. Positions include any already verified staging prefix. */
fun interface CopyProgress {
    suspend fun copied(position: Long)
    suspend fun startingAt(verifiedOffset: Long) {}
    suspend fun verifying() {}
}

/** An opened, identity-bound root. Missing is returned only after a complete lookup. */
interface SyncStore {
    val identity: String
    val canReplace: Boolean get() = false
    val canDelete: Boolean get() = false
    suspend fun children(parent: String): List<StoreEntry>
    suspend fun forEachChild(parent: String, visit: suspend (StoreEntry) -> Unit) {
        children(parent).forEach { visit(it) }
    }
    suspend fun stat(path: String): StoreEntry?
    suspend fun read(path: String): InputStream
    suspend fun statObserved(path: String, entry: StoreEntry): StoreEntry? = stat(path)
    suspend fun readObserved(path: String, entry: StoreEntry): InputStream = read(path)
    suspend fun ownsTemporary(path: String, entry: StoreEntry): Boolean = false
    suspend fun committed(path: String, operationId: String, hash: String?): Boolean = false
    suspend fun canResumeNew(path: String, operationId: String, hash: String): Boolean = false
    suspend fun <T> authorizeCommit(action: suspend () -> T): T = action()

    suspend fun put(
        path: String, expected: StoreEntry?, expectedHash: String?, sourceHash: String,
        size: Long, operationId: String, openSource: suspend () -> InputStream,
        checkSource: suspend () -> Unit, onProgress: CopyProgress,
        commitGuard: suspend (suspend () -> Unit) -> Unit = directCommit
    )

    suspend fun remove(
        path: String, expected: StoreEntry, expectedHash: String, alsoCheck: suspend () -> Unit,
        operationId: String, commitGuard: suspend (suspend () -> Unit) -> Unit = directCommit
    )
}

private val directCommit: suspend (suspend () -> Unit) -> Unit = { change -> change() }

/** Names must have exactly one interpretation on both Android document providers and SMB. */
fun checkedSegment(name: String): String {
    if (name.isBlank() || name.length > 255 || name == "." || name == ".." || name.endsWith('.') || name.endsWith(' ') ||
        reservedDevice.matches(name) ||
        name.any { it < ' ' || it == '\u007f' || it in "/\\:*?\"<>|#%" }
    ) throw ReviewRequiredException("目录中的文件名无法安全地用于此同步，请核对名称")
    return name
}

private val reservedDevice = Regex("(?i)(CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9])(?:\\..*)?")

fun checkedPath(path: String): String {
    path.split('/').forEach(::checkedSegment)
    return path
}

fun foldedPath(path: String): String = Normalizer.normalize(path, Normalizer.Form.NFC).lowercase(Locale.ROOT)

internal data class ContentDigest(val size: Long, val hash: String)

/** Returns null on a size mismatch. Read at most one byte past a known length to detect growth. */
internal suspend fun contentDigest(input: InputStream, expectedSize: Long?): ContentDigest? {
    require(expectedSize == null || expectedSize >= 0)
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(64 * 1024)
    var total = 0L
    val job = currentCoroutineContext()
    while (true) {
        job.ensureActive()
        val remaining = expectedSize?.minus(total)
        val requested = if (remaining == null || remaining >= buffer.size) buffer.size else remaining.toInt() + 1
        val count = input.read(buffer, 0, requested)
        if (count == -1) break
        if (count == 0) throw IOException("读取文件没有进展")
        if (remaining != null && count > remaining) return null
        digest.update(buffer, 0, count)
        total += count
    }
    if (expectedSize != null && total != expectedSize) return null
    return ContentDigest(total, digest.digest().hex())
}

suspend fun sha256(input: InputStream): String = checkNotNull(contentDigest(input, null)).hash

internal fun ByteArray.hex(): String {
    val digits = "0123456789abcdef"
    return buildString(size * 2) {
        for (byte in this@hex) {
            val n = byte.toInt() and 255
            append(digits[n ushr 4])
            append(digits[n and 15])
        }
    }
}
