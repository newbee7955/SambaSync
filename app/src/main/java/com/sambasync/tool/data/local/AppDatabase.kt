package com.sambasync.tool.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.sambasync.tool.data.local.dao.*
import com.sambasync.tool.data.model.*

/**
 * 应用数据库
 * 版本3：新增文件快照和日志表
 * 版本4：SyncTask表新增isEnabled字段
 * 版本5：新增同步文件明细表
 * 版本6：SyncTask表新增compareStrategy字段（文件比对策略）
 * 版本7：新增上传任务表
 */
@Database(
    entities = [
        SambaUser::class,
        SyncTask::class,
        FileSnapshot::class,
        SyncLog::class,
        FileOperationLog::class,
        SyncFileDetail::class,
        UploadTask::class, ActiveRun::class, RunFile::class, VerifiedFile::class, ScheduledTrigger::class
    ],
    version = 10,
    exportSchema = true
)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {
    
    abstract fun sambaUserDao(): SambaUserDao
    abstract fun syncTaskDao(): SyncTaskDao
    abstract fun fileSnapshotDao(): FileSnapshotDao
    abstract fun syncLogDao(): SyncLogDao
    abstract fun fileOperationLogDao(): FileOperationLogDao
    abstract fun syncFileDetailDao(): SyncFileDetailDao
    abstract fun uploadTaskDao(): UploadTaskDao
    abstract fun runDao(): RunDao
    
    companion object {
        const val DATABASE_NAME = "samba_sync.db"

        val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE active_runs ADD COLUMN ioRetries INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE active_runs ADD COLUMN foregroundDenials INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE INDEX index_sync_logs_startTime_logId ON sync_logs(startTime,logId)")
                db.execSQL("CREATE INDEX index_sync_logs_status_startTime_logId ON sync_logs(status,startTime,logId)")
                db.execSQL("CREATE INDEX index_sync_logs_taskId_startTime ON sync_logs(taskId ASC,startTime DESC)")
                db.execSQL("CREATE INDEX index_sync_file_details_syncLogId_startTime_detailId ON sync_file_details(syncLogId,startTime,detailId)")
                db.execSQL("CREATE INDEX index_run_files_runId_state_relativePath ON run_files(runId,state,relativePath)")
                db.execSQL("DROP INDEX index_run_files_runId_state")
                db.execSQL(RECONCILE_RECORDED_RUNS)
            }
        }

        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                fun add(table: String, vararg columns: String) {
                    for (column in columns) db.execSQL("ALTER TABLE $table ADD COLUMN $column")
                }
                add("sync_tasks", "localTreeUri TEXT", "localGrantFlags INTEGER NOT NULL DEFAULT 0",
                    "configRevision INTEGER NOT NULL DEFAULT 0", "lastAttemptAt INTEGER", "lastSuccessfulSyncAt INTEGER")
                add("samba_users", "requireEncryption INTEGER NOT NULL DEFAULT 0", "credentialVersion INTEGER NOT NULL DEFAULT 0")
                add("sync_logs", "parentRunId TEXT", "triggerKey TEXT", "triggerSource TEXT")
                add("upload_tasks", "credentialVersion INTEGER", "sourceSha256 TEXT", "commitIntent INTEGER NOT NULL DEFAULT 0",
                    "transferDirection TEXT NOT NULL DEFAULT 'UPLOAD'", "localTreeUri TEXT", "sourceVersion TEXT", "endpointIdentity TEXT")
                db.execSQL("CREATE UNIQUE INDEX index_sync_logs_triggerKey ON sync_logs(triggerKey)")
                db.execSQL("CREATE TABLE scheduled_triggers (triggerKey TEXT NOT NULL PRIMARY KEY, runId TEXT NOT NULL)")
                db.execSQL("""CREATE TABLE active_runs (taskId TEXT NOT NULL PRIMARY KEY, runId TEXT NOT NULL,
                    revision INTEGER NOT NULL, generation INTEGER NOT NULL, phase TEXT NOT NULL, scope TEXT,
                    prepared INTEGER NOT NULL, owner TEXT)""")
                db.execSQL("CREATE UNIQUE INDEX index_active_runs_runId ON active_runs(runId)")
                db.execSQL("""CREATE TABLE run_files (runId TEXT NOT NULL, relativePath TEXT NOT NULL, originalAction TEXT NOT NULL,
                    action TEXT NOT NULL, state TEXT NOT NULL, localHash TEXT, remoteHash TEXT, size INTEGER NOT NULL,
                    targetPath TEXT NOT NULL, localSize INTEGER, remoteSize INTEGER, localModifiedAt INTEGER,
                    remoteModifiedAt INTEGER, payload TEXT NOT NULL, error TEXT, PRIMARY KEY(runId,relativePath))""")
                db.execSQL("CREATE INDEX index_run_files_runId_state ON run_files(runId,state)")
                db.execSQL("""CREATE TABLE verified_files (taskId TEXT NOT NULL, scope TEXT NOT NULL, relativePath TEXT NOT NULL,
                    sha256 TEXT NOT NULL, PRIMARY KEY(taskId,scope,relativePath))""")
                // A pre-upgrade worker cannot provide a verified file result.
                db.execSQL("UPDATE sync_tasks SET lastSyncStatus='CANCELLED' WHERE lastSyncStatus IN ('RUNNING','PENDING')")
                db.execSQL("UPDATE sync_logs SET status='CANCELLED', detailMessage='升级前运行已中断，文件结果待核验' WHERE status IN ('RUNNING','STARTED')")
            }
        }
        
        /**
         * 版本5到6的迁移：添加compareStrategy字段
         * 默认值为 STANDARD (ordinal = 1)
         */
        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE sync_tasks ADD COLUMN compareStrategy TEXT NOT NULL DEFAULT 'STANDARD'")
            }
        }
        
        /**
         * 版本6到7的迁移：添加上传任务表
         */
        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS upload_tasks (
                        taskId TEXT NOT NULL PRIMARY KEY,
                        userId TEXT NOT NULL,
                        localFilePath TEXT NOT NULL,
                        remoteFilePath TEXT NOT NULL,
                        fileName TEXT NOT NULL,
                        fileSize INTEGER NOT NULL,
                        transferredBytes INTEGER NOT NULL DEFAULT 0,
                        status TEXT NOT NULL DEFAULT 'PENDING',
                        retryCount INTEGER NOT NULL DEFAULT 0,
                        maxRetries INTEGER NOT NULL DEFAULT 3,
                        createTime INTEGER NOT NULL,
                        startTime INTEGER,
                        endTime INTEGER,
                        errorMessage TEXT,
                        uploadSpeed INTEGER,
                        estimatedTimeRemaining INTEGER
                    )
                """.trimIndent())
            }
        }
    }
}
