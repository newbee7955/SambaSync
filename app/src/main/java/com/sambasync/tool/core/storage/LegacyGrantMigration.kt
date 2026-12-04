package com.sambasync.tool.core.storage

import android.content.Context
import android.content.Intent
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import com.sambasync.tool.data.local.dao.SyncTaskDao
import com.sambasync.tool.data.model.SyncDirection
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** V7 lost the volume ID when it displayed a tree as a path. Only bind unambiguous surviving grants. */
@Singleton
class LegacyGrantMigration @Inject constructor(@ApplicationContext val context: Context, private val tasks: SyncTaskDao) {
    suspend fun restore() {
        val resolver = context.contentResolver
        val grants = resolver.persistedUriPermissions.filter { it.isReadPermission && DocumentsContract.isTreeUri(it.uri) }
        if (grants.isEmpty()) return
        val primary = Environment.getExternalStorageDirectory().absolutePath
        for (task in tasks.getAllTasksList()) {
            if (task.localTreeUri != null) continue
            val old = task.localFolderPath.trimEnd('/')
            val matches = grants.filter { grant ->
                val tree = grant.uri
                val id = DocumentsContract.getTreeDocumentId(tree)
                tree.toString() == old || (tree.authority == "com.android.externalstorage.documents" &&
                    id.contains(':') && "$primary/${id.substringAfter(':')}".trimEnd('/') == old)
            }
            val match = matches.singleOrNull() ?: continue
            val uri = match.uri
            val id = DocumentsContract.getTreeDocumentId(uri)
            if (uri.toString() != old && !id.startsWith("primary:")) continue
            if (uri.authority == "com.android.externalstorage.documents") {
                val path = id.substringAfter(':')
                if (path.isBlank() || path.split('/').any { it in setOf("",".","..") } ||
                    path == "Android/data" || path.startsWith("Android/data/") || path == "Android/obb" || path.startsWith("Android/obb/")) continue
            }
            if (!match.isWritePermission && task.syncDirection != SyncDirection.LOCAL_TO_REMOTE) continue
            val valid = runCatching {
                resolver.query(DocumentsContract.buildDocumentUriUsingTree(uri,id), arrayOf(Document.COLUMN_DOCUMENT_ID,Document.COLUMN_MIME_TYPE),
                    null,null,null)?.use { it.moveToFirst() && it.getString(0)==id && it.getString(1)==Document.MIME_TYPE_DIR } == true
            }.getOrDefault(false)
            if (valid) {
                val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or (if (match.isWritePermission) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0)
                tasks.bindLegacy(task.taskId,task.localFolderPath,uri.toString(),flags)
            }
        }
    }
}
