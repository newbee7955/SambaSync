package com.sambasync.tool.data.local.dao

import androidx.room.*
import com.sambasync.tool.data.model.*
import kotlinx.coroutines.flow.Flow

@Dao
interface RunDao {
    @Query("SELECT * FROM active_runs WHERE taskId=:taskId") suspend fun active(taskId: String): ActiveRun?
    @Query("SELECT * FROM active_runs WHERE runId=:runId") suspend fun byRun(runId: String): ActiveRun?
    @Query("SELECT * FROM active_runs WHERE runId=:runId") fun observeRun(runId: String): Flow<ActiveRun?>
    @Query("SELECT * FROM active_runs") suspend fun activeRuns(): List<ActiveRun>
    @Insert suspend fun insert(active: ActiveRun)
    @Update suspend fun update(active: ActiveRun)
    @Query("""UPDATE active_runs SET foregroundDenials=0 WHERE runId=:id AND generation=:generation AND foregroundDenials>0
        AND phase IN ('QUEUED','RUNNING') AND (owner IS NULL OR owner=:worker)""")
    suspend fun foregroundAcquired(id: String, generation: Int, worker: String)
    @Query("DELETE FROM active_runs WHERE runId=:id") suspend fun release(id: String)
    @Query("SELECT runId FROM scheduled_triggers WHERE triggerKey=:key") suspend fun triggered(key: String): String?
    @Insert suspend fun remember(trigger: ScheduledTrigger)
    @Query("SELECT * FROM run_files WHERE runId=:id ORDER BY relativePath LIMIT :limit OFFSET :offset")
    suspend fun page(id: String, limit: Int, offset: Int): List<RunFile>
    @Query("SELECT * FROM run_files WHERE runId=:id ORDER BY relativePath")
    fun observe(id: String): Flow<List<RunFile>>
    @Query("SELECT * FROM run_files WHERE runId=:id ORDER BY relativePath LIMIT :limit OFFSET :offset")
    fun observePage(id: String, limit: Int, offset: Int): Flow<List<RunFile>>
    @Query("""SELECT relativePath, originalAction, action, state, targetPath, localSize, remoteSize, error
        FROM run_files WHERE runId=:id ORDER BY relativePath LIMIT :limit OFFSET :offset""")
    fun observeListPage(id: String, limit: Int, offset: Int): Flow<List<RunFileListRow>>
    @Query("""SELECT f.*, (SELECT COUNT(*) FROM run_files p
        WHERE p.runId=f.runId AND p.relativePath<f.relativePath) AS position
        FROM run_files f WHERE f.runId=:id AND f.state='REVIEW' ORDER BY f.relativePath LIMIT 1""")
    suspend fun firstReviewWithPosition(id: String): PositionedRunFile?
    @Query("SELECT COUNT(*) FROM run_files WHERE runId=:id") fun observeCount(id: String): Flow<Int>
    @Query("SELECT COUNT(*) FROM run_files WHERE runId=:id AND state='REVIEW'") fun observeReviewCount(id: String): Flow<Int>
    @Query("SELECT * FROM run_files WHERE runId=:id AND relativePath=:path")
    suspend fun file(id: String, path: String): RunFile?
    @Query("SELECT * FROM run_files WHERE runId=:id AND state='FAILED' ORDER BY relativePath")
    suspend fun failed(id: String): List<RunFile>
    @Query("SELECT COUNT(*) FROM run_files WHERE runId=:id AND state='REVIEW'") suspend fun pendingReview(id: String): Int
    @Query("SELECT COUNT(*) FROM run_files WHERE runId=:id AND state='RETRY'") suspend fun pendingRetry(id: String): Int
    @Insert suspend fun insertFiles(files: List<RunFile>)
    @Update suspend fun update(file: RunFile)
    @Query("SELECT * FROM verified_files WHERE taskId=:id AND scope=:scope")
    suspend fun baseline(id: String, scope: String): List<VerifiedFile>
    @Query("DELETE FROM verified_files WHERE taskId=:id") suspend fun clearBaseline(id: String)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun verify(rows: List<VerifiedFile>)
    @Query("DELETE FROM run_files WHERE runId NOT IN (SELECT logId FROM sync_logs)") suspend fun pruneOperations()
    @Query("DELETE FROM sync_file_details WHERE syncLogId NOT IN (SELECT logId FROM sync_logs)") suspend fun pruneDetails()
    @Query("DELETE FROM scheduled_triggers WHERE runId NOT IN (SELECT logId FROM sync_logs)") suspend fun pruneTriggers()
    @Query("${RUN_TOTALS_SELECT} :id")
    suspend fun totals(id: String): RunTotals

    @Query("${RECONCILE_RUN_TOTALS} WHERE logId=:id")
    suspend fun refreshTotals(id: String)

    @Query("""UPDATE run_files SET state='APPLYING', error=NULL WHERE runId=:id AND relativePath=:path
        AND state IN ('PENDING','RETRY','APPLYING')""")
    suspend fun beginFile(id: String, path: String): Int

    @Query("UPDATE run_files SET state=:state, error=:error WHERE runId=:id AND relativePath=:path AND state='APPLYING'")
    suspend fun finishApplying(id: String, path: String, state: String, error: String?): Int

    @Query("""UPDATE sync_logs SET successFiles=successFiles + (:state='DONE'),
        failedFiles=failedFiles + (:state='FAILED'), skippedFiles=skippedFiles + (:state='SKIPPED'),
        transferredBytes=transferredBytes + CASE WHEN :state='DONE' AND :action IN $TRANSFER_ACTIONS THEN :size ELSE 0 END
        WHERE logId=:id""")
    suspend fun countResult(id: String, state: String, action: String, size: Long)

    // The file and the summary become visible together. A replay of a settled row contributes nothing.
    @Transaction
    suspend fun recordResult(file: RunFile, state: String, error: String?): Boolean {
        require(state == "DONE" || state == "FAILED" || state == "SKIPPED")
        if (finishApplying(file.runId, file.relativePath, state, error) == 0) return false
        countResult(file.runId, state, file.action, file.size)
        return true
    }

    @Query("""UPDATE sync_logs SET conflictCount=max(0,conflictCount-1),
        totalBytes=totalBytes - CASE WHEN :oldAction IN $TRANSFER_ACTIONS THEN :oldSize ELSE 0 END
            + CASE WHEN :action IN $TRANSFER_ACTIONS THEN :size ELSE 0 END WHERE logId=:id""")
    suspend fun countDecision(id: String, oldAction: String, oldSize: Long, action: String, size: Long)
}
data class RunTotals(val total: Int, val succeeded: Int, val failed: Int, val skipped: Int,
    val review: Int, val totalBytes: Long, val bytes: Long)

private const val TRANSFER_ACTIONS = "('UPLOAD','DOWNLOAD','KEEP_BOTH')"
private const val RUN_TOTALS_SELECT = """SELECT COUNT(*) AS total, COUNT(CASE WHEN state='DONE' THEN 1 END) AS succeeded,
    COUNT(CASE WHEN state='FAILED' THEN 1 END) AS failed, COUNT(CASE WHEN state='SKIPPED' THEN 1 END) AS skipped,
    COUNT(CASE WHEN state='REVIEW' THEN 1 END) AS review,
    COALESCE(SUM(CASE WHEN action IN $TRANSFER_ACTIONS THEN size ELSE 0 END),0) AS totalBytes,
    COALESCE(SUM(CASE WHEN state='DONE' AND action IN $TRANSFER_ACTIONS THEN size ELSE 0 END),0) AS bytes
    FROM run_files WHERE runId="""
private const val RECONCILE_RUN_TOTALS = """UPDATE sync_logs SET
    (totalFiles, successFiles, failedFiles, skippedFiles, conflictCount, totalBytes, transferredBytes)
    = (${RUN_TOTALS_SELECT} sync_logs.logId)"""

// v8 already finalized completed runs. Repair interrupted runs and old cancellations with a retained plan.
// Logs imported from earlier versions have no run_files and keep their original results.
internal const val RECONCILE_RECORDED_RUNS = """$RECONCILE_RUN_TOTALS
    WHERE status IN ('STARTED','RUNNING','WAITING','CANCELLED')
      AND EXISTS (SELECT 1 FROM run_files WHERE runId=sync_logs.logId)"""

data class RunFileListRow(
    val relativePath: String, val originalAction: String, val action: String, val state: String,
    val targetPath: String, val localSize: Long?, val remoteSize: Long?, val error: String?
)

data class PositionedRunFile(@Embedded val file: RunFile, val position: Int)
