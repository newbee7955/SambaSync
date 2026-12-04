package com.sambasync.tool.ui.files

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.util.AtomicFile
import com.google.gson.Gson
import com.sambasync.tool.core.samba.SmbEndpoint
import com.sambasync.tool.core.upload.UploadQueueManager
import com.sambasync.tool.data.repository.SambaFileRepository
import com.sambasync.tool.data.repository.SambaUserRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.UUID
import javax.inject.Inject

@androidx.annotation.Keep
data class BrowserSelection(val userId: String, val revision: Long, val root: String, val downloads: List<BrowserEntry>)
@androidx.annotation.Keep
data class BrowserEntry(val source: String, val name: String)
data class TransferDestination(val source: String, val name: String, val alternate: String)

class BrowserTransfers @Inject constructor(@ApplicationContext context: Context, private val gson: Gson,
    private val files: SambaFileRepository, private val accounts: SambaUserRepository, private val queue: UploadQueueManager) {
    private val dir = context.cacheDir
    private val resolver = context.contentResolver

    suspend fun store(selection: BrowserSelection): String = withContext(Dispatchers.IO) {
        val token = UUID.randomUUID().toString()
        val file = staged(token)
        val output = file.startWrite()
        try {
            val writer = output.bufferedWriter()
            gson.toJson(selection, writer)
            writer.flush()
            file.finishWrite(output)
        } catch (e: Throwable) { file.failWrite(output); throw e }
        token
    }

    suspend fun read(token: String): BrowserSelection = withContext(Dispatchers.IO) {
        staged(token).openRead().bufferedReader().use { gson.fromJson(it, BrowserSelection::class.java) }
    }
    fun clear(token: String) = staged(token).delete()
    private fun staged(token: String) = AtomicFile(File(dir, "browser-selection-${UUID.fromString(token)}.json"))

    private suspend fun check(selection: BrowserSelection) {
        val current = accounts.getUserById(selection.userId)
        require(current?.isEnabled == true && current.credentialVersion == selection.revision) { "连接已改变，请重新选择文件。" }
        SmbEndpoint.from(requireNotNull(current)).resolve(selection.root, true)
    }

    suspend fun prepare(selection: BrowserSelection, documents: List<Uri>, tree: Uri?): Pair<String, List<TransferDestination>> = withContext(Dispatchers.IO) {
        check(selection)
        val taken = mutableSetOf<String>()
        val sources: List<BrowserEntry>
        val label: String
        if (tree == null) {
            files.pages(selection.userId, selection.root).collect { page -> page.forEach { taken.add(it.fileName.lowercase(Locale.ROOT)) } }
            sources = documents.map { uri ->
                val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                    if (it.moveToFirst()) it.getString(0) else null
                } ?: error("所选文档缺少可用名称。")
                BrowserEntry(uri.toString(), SmbEndpoint.validateName(name))
            }
            label = selection.root
        } else {
            val id = DocumentsContract.getTreeDocumentId(tree)
            val child = DocumentsContract.buildChildDocumentsUriUsingTree(tree, id)
            val names = arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            resolver.query(child, names, null, null, null)?.use { cursor ->
                while (cursor.moveToNext()) taken.add(cursor.getString(0).lowercase(Locale.ROOT))
            } ?: error("无法核对此手机目录中的重名文件。")
            val root = DocumentsContract.buildDocumentUriUsingTree(tree, id)
            label = resolver.query(root, names, null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } ?: tree.toString()
            sources = selection.downloads
        }
        label to sources.map { entry ->
            var name = entry.name
            var index = 2
            val extensionAt = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
            while (!taken.add(name.lowercase(Locale.ROOT))) {
                name = entry.name.take(extensionAt) + " (${index++})" + entry.name.drop(extensionAt)
            }
            TransferDestination(entry.source, entry.name, name)
        }
    }

    suspend fun enqueue(selection: BrowserSelection, items: List<TransferDestination>, tree: Uri?): String {
        check(selection)
        val errors = mutableListOf<String>()
        for (item in items) {
            try {
                if (tree == null) queue.addUriToQueue(Uri.parse(item.source), item.alternate, SmbEndpoint.child(selection.root, item.alternate), selection.userId)
                else queue.addDownloadToQueue(item.source, item.alternate, tree, selection.userId)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { errors += "${item.name} · ${e.localizedMessage}" }
        }
        return "已加入传输队列 ${items.size - errors.size} 项" + if (errors.isEmpty()) "" else "\n未入队 ${errors.size} 项\n${errors.joinToString("\n")}"
    }
}
