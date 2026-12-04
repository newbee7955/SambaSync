package com.sambasync.tool.qa

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import com.sambasync.tool.core.samba.SyncRemoteStore
import com.sambasync.tool.core.storage.LocalSyncStore
import com.sambasync.tool.core.sync.RunCoordinator
import com.sambasync.tool.data.local.AppDatabase
import com.sambasync.tool.data.repository.SambaUserRepository
import com.sambasync.tool.data.repository.SyncTaskRepository
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/** Debug-only entry point for exercising the platform picker and the application's real graph. */
class GrantFixtureActivity : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        if (state != null) return
        val name = intent.getStringExtra("directory") ?: error("Missing fixture directory")
        require(Regex("SambaSyncQA-[a-f0-9-]{36}").matches(name))
        val initial = DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Download/$name")
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
            .putExtra(DocumentsContract.EXTRA_INITIAL_URI, initial)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION), 1)
    }

    @Deprecated("The fixture intentionally exercises the platform activity result")
    override fun onActivityResult(request: Int, code: Int, data: Intent?) {
        super.onActivityResult(request, code, data)
        val selected = data?.data
        if (code == RESULT_OK && selected != null &&
            DocumentsContract.getTreeDocumentId(selected) == "primary:Download/" + intent.getStringExtra("directory")) {
            if (data.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0 &&
                data.flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION != 0) {
                contentResolver.takePersistableUriPermission(selected,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                result = selected
            }
        }
        finish()
    }

    companion object { @Volatile var result: Uri? = null }
}

@EntryPoint
@InstallIn(SingletonComponent::class)
interface QaAccess {
    fun local(): LocalSyncStore
    fun remote(): SyncRemoteStore
    fun coordinator(): RunCoordinator
    fun accounts(): SambaUserRepository
    fun tasks(): SyncTaskRepository
    fun database(): AppDatabase
}
