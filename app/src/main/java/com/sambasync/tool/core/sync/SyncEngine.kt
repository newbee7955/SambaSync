package com.sambasync.tool.core.sync

import com.sambasync.tool.core.samba.SyncRemoteStore
import com.sambasync.tool.core.storage.CopyProgress
import com.sambasync.tool.core.storage.LocalSyncStore
import com.sambasync.tool.core.storage.ReviewRequiredException
import com.sambasync.tool.core.storage.SyncStore
import com.sambasync.tool.data.model.SyncDirection
import com.sambasync.tool.data.model.SyncTask
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SyncEngine @Inject constructor(
    private val localStores: LocalSyncStore,
    private val remoteStores: SyncRemoteStore
) : SyncActions {
    override suspend fun scope(task: SyncTask): String = withStores(task) { local, remote ->
        syncScope(task, local, remote)
    }

    override suspend fun plan(
        task: SyncTask, baseline: Map<String, String>, expectedScope: String?
    ): List<PlannedFile> = withStores(task) { local, remote ->
        if (expectedScope != null && syncScope(task, local, remote) != expectedScope) {
            throw ReviewRequiredException("目录或连接已改变，请重新建立预览")
        }
        FileComparator.plan(task, local, remote, baseline)
    }

    override suspend fun apply(
        task: SyncTask, item: PlannedFile, onProgress: CopyProgress,
        beforeCommit: suspend () -> Unit
    ): Unit = withStores(task) { local, remote ->
        VerifiedOperation.apply(task, item, local, remote, onProgress, beforeCommit)
    }

    private suspend fun <T> withStores(
        task: SyncTask, action: suspend (SyncStore, SyncStore) -> T
    ): T = withContext(Dispatchers.IO) {
        val local = localStores.openTask(task.localTreeUri, task.localFolderPath, task.syncDirection != SyncDirection.LOCAL_TO_REMOTE)
        val remote = remoteStores.open(task.associatedUserId, task.remoteFolderPath)
        action(local, remote)
    }
}
