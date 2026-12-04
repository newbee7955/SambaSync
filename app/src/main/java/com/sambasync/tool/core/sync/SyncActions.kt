package com.sambasync.tool.core.sync

import com.sambasync.tool.core.storage.CopyProgress

import com.sambasync.tool.data.model.SyncTask
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

interface SyncActions {
    suspend fun scope(task: SyncTask): String
    suspend fun plan(task: SyncTask, baseline: Map<String, String>, expectedScope: String? = null): List<PlannedFile>
    suspend fun apply(task: SyncTask, item: PlannedFile, onProgress: CopyProgress = CopyProgress {},
                      beforeCommit: suspend () -> Unit = {})
}

@Module
@InstallIn(SingletonComponent::class)
abstract class SyncActionsModule {
    @Binds abstract fun bind(engine: SyncEngine): SyncActions
}
