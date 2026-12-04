package com.sambasync.tool.core.sync

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.sambasync.tool.data.repository.SyncTaskRepository
import com.sambasync.tool.worker.SyncWorker
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject

/** Handoff for the class name serialized by older WorkManager versions. */
@HiltWorker
class ForegroundSyncWorker @AssistedInject constructor(
    @Assisted context: Context, @Assisted params: WorkerParameters,
    private val tasks: SyncTaskRepository, private val coordinator: RunCoordinator
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val id = inputData.getString(SyncWorker.KEY_TASK_ID) ?: return Result.failure()
        tasks.getTaskById(id)?.let { coordinator.handoffLegacyWorker(it, this.id, tags) }
        return Result.success()
    }
}
