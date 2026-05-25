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
        UploadTask::class
    ],
    version = 7,
    exportSchema = false  // 开发阶段关闭schema导出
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
    
    companion object {
        const val DATABASE_NAME = "samba_sync.db"
        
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
