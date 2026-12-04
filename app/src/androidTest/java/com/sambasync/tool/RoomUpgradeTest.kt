package com.sambasync.tool

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.sambasync.tool.data.local.AppDatabase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RoomUpgradeTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext

    @Test fun preservationsFrom5to10() = checkVersion(5)
    @Test fun preservationsFrom6to10() = checkVersion(6)
    @Test fun preservationsFrom7to10() = checkVersion(7)

    @Test fun historicalAndCurrentFilesSurviveMigrationFromExported8Schema() = checkExportedSchema(8)
    @Test fun activeOwnerGenerationAndFilesSurviveMigrationFromExported9Schema() = checkExportedSchema(9)

    private fun checkExportedSchema(version: Int) = runBlocking {
        val name = "history-$version-to-10.db"
        context.deleteDatabase(name)
        try {
            val schema = instrumentation.context.assets.open("${AppDatabase::class.java.name}/$version.json").bufferedReader()
                .use { JSONObject(it.readText()).getJSONObject("database") }
            context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { old ->
                val entities = schema.getJSONArray("entities")
                for (i in 0 until entities.length()) {
                    val entity = entities.getJSONObject(i)
                    val table = entity.getString("tableName")
                    fun apply(sql: String) = old.execSQL(sql.replace("\${TABLE_NAME}", table))
                    apply(entity.getString("createSql"))
                    val indices = entity.getJSONArray("indices")
                    for (j in 0 until indices.length()) apply(indices.getJSONObject(j).getString("createSql"))
                }
                val setup = schema.getJSONArray("setupQueries")
                for (i in 0 until setup.length()) old.execSQL(setup.getString(i))
                for (id in listOf("old","new")) {
                    old.execSQL("""INSERT INTO sync_logs (logId,taskId,taskName,userId,userAlias,syncDirection,startTime,
                        status,totalFiles,successFiles,failedFiles,skippedFiles,totalBytes,transferredBytes,conflictCount,createTime)
                        VALUES(?,'t','任务','u','共享','LOCAL_TO_REMOTE',83,'WAITING',1,0,0,0,10,0,1,83)""", arrayOf(id))
                }
                old.execSQL("""INSERT INTO sync_file_details(detailId,syncLogId,taskId,fileName,relativePath,fullPath,
                    fileSize,operationType,syncDirection,result,startTime,createTime)
                    VALUES('d','old','t','old.txt','old.txt','old.txt',10,'UPLOAD','LOCAL_TO_REMOTE','SUCCESS',83,83)""")
                old.execSQL("""INSERT INTO run_files(runId,relativePath,originalAction,action,state,size,targetPath,payload)
                    VALUES('new','new.txt','CONFLICT','CONFLICT','REVIEW',10,'new.txt','existing-plan')""")
                old.execSQL("""INSERT INTO active_runs(taskId,runId,revision,generation,phase,scope,prepared,owner)
                    VALUES('t','new',4,2,'RUNNING','old-scope',1,'old-worker')""")
                old.version = schema.getInt("version")
            }
            val db = Room.databaseBuilder(context, AppDatabase::class.java, name)
                .addMigrations(AppDatabase.MIGRATION_8_9, AppDatabase.MIGRATION_9_10).build()
            try {
                assertEquals(10, db.openHelper.readableDatabase.version)
                assertEquals(listOf("old", "new"), db.syncLogDao().observeHistoryPage(40, 0).first().map { it.logId })
                assertEquals("old.txt", db.syncFileDetailDao().observeDetailPage("old", 40, 0).first().single().relativePath)
                val pending = db.runDao().firstReviewWithPosition("new")!!
                assertEquals(0, pending.position)
                assertEquals("existing-plan", pending.file.payload)
                val active = requireNotNull(db.runDao().byRun("new"))
                assertEquals("old-worker", active.owner)
                assertEquals(2, active.generation)
                assertEquals("old-scope", active.scope)
                assertEquals(0, active.ioRetries)
                assertEquals(0, active.foregroundDenials)
            } finally { db.close() }
        } finally { context.deleteDatabase(name) }
    }

    private fun checkVersion(version: Int) = runBlocking {
        val name = "upgrade-test-$version.db"
        context.deleteDatabase(name)
        try {
            context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { old ->
                instrumentation.context.assets.open("db-v7.sql").bufferedReader().useLines { lines ->
                    lines.filter { it.startsWith("CREATE") }.forEach { ddl ->
                        if (version == 7 || !ddl.contains("`upload_tasks`")) {
                            old.execSQL(if (version == 5) ddl.replace("`compareStrategy` TEXT NOT NULL, ", "") else ddl)
                        }
                    }
                }
                old.execSQL("""INSERT INTO samba_users (userId,userAlias,serverAddress,serverPort,passwordKey,isAnonymous,
                    isEnabled,createTime,updateTime) VALUES ('account','家庭','example.invalid',445,'kept',0,1,1,1)""")
                val compare = if (version == 5) "" else ",compareStrategy"
                val value = if (version == 5) "" else ",'STRICT'"
                old.execSQL("""INSERT INTO sync_tasks (taskId,taskName,associatedUserId,localFolderPath,remoteFolderPath,
                    syncDirection,conflictStrategy,deleteSyncEnabled,incrementalSyncEnabled,isEnabled,fileFilterRules,retryConfig,
                    triggerMode,lastSyncTime,lastSyncStatus,createTime,updateTime$compare)
                    VALUES ('t','相册','account','Pictures','qa','LOCAL_TO_REMOTE','KEEP_BOTH',1,1,1,'filter','retry',
                    'MANUAL',12,'SUCCESS',1,1$value)""")
                for ((id, status) in listOf("previous" to "SUCCESS", "interrupted" to "RUNNING")) {
                    old.execSQL("""INSERT INTO sync_logs
                        (logId,taskId,taskName,userId,userAlias,syncDirection,startTime,status,totalFiles,successFiles,
                        failedFiles,skippedFiles,totalBytes,transferredBytes,conflictCount,createTime)
                        VALUES(?, 't','相册','account','家庭','LOCAL_TO_REMOTE',10,?,1,1,0,0,4,4,0,10)""", arrayOf(id, status))
                }
                old.execSQL("""INSERT INTO sync_file_details (detailId,syncLogId,taskId,fileName,relativePath,
                    fullPath,fileSize,operationType,syncDirection,result,startTime,createTime)
                    VALUES('detail','previous','t','old.jpg','old.jpg','Pictures/old.jpg',4,'UPLOAD','LOCAL_TO_REMOTE','SUCCESS',10,10)""")
                if (version == 7) old.execSQL("""INSERT INTO upload_tasks
                    (taskId,userId,localFilePath,remoteFilePath,fileName,fileSize,transferredBytes,status,retryCount,maxRetries,createTime)
                    VALUES('q','account','Pictures','qa','old',100,80,'PAUSED',0,3,1)""")
                old.version = version
            }
            val db = Room.databaseBuilder(context, AppDatabase::class.java, name)
                .addMigrations(AppDatabase.MIGRATION_5_6, AppDatabase.MIGRATION_6_7, AppDatabase.MIGRATION_7_8,
                    AppDatabase.MIGRATION_8_9, AppDatabase.MIGRATION_9_10).build()
            try {
                val task = db.syncTaskDao().getTaskById("t")!!
                assertEquals("filter", task.fileFilterRules)
                assertEquals("retry", task.retryConfig)
                assertEquals(if (version == 5) "STANDARD" else "STRICT", task.compareStrategy.name)
                assertEquals(12L, task.lastSyncTime)
                assertNull(task.lastSuccessfulSyncAt)
                assertNull(task.localTreeUri)
                assertEquals("kept", db.sambaUserDao().getUserById("account")!!.passwordKey)
                assertEquals("SUCCESS", db.syncLogDao().getLogById("previous")!!.status.name)
                assertEquals("CANCELLED", db.syncLogDao().getLogById("interrupted")!!.status.name)
                db.openHelper.readableDatabase.query(
                    "SELECT d.fileName FROM sync_file_details d JOIN sync_logs l ON d.syncLogId=l.logId " +
                        "JOIN sync_tasks t ON l.taskId=t.taskId WHERE d.detailId='detail'"
                ).use { rows -> assertTrue(rows.moveToFirst()); assertEquals("old.jpg", rows.getString(0)) }
                assertTrue(db.runDao().baseline("t","scope").isEmpty())
                if (version == 7) db.openHelper.readableDatabase.query("SELECT credentialVersion,transferredBytes FROM upload_tasks WHERE taskId='q'").use {
                    assertTrue(it.moveToFirst()); assertTrue(it.isNull(0)); assertEquals(80L,it.getLong(1))
                }
            } finally { db.close() }
        } finally { context.deleteDatabase(name) }
    }

    @Test fun missingMigrationPreservesOldDatabase() {
        val name = "upgrade-blocked.db"
        context.deleteDatabase(name)
        try {
            context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { old ->
                old.execSQL("CREATE TABLE preserved(marker TEXT)")
                old.execSQL("INSERT INTO preserved VALUES ('kept')")
                old.version = 4
            }
            val db = Room.databaseBuilder(context, AppDatabase::class.java, name).build()
            try { assertTrue(runCatching { db.openHelper.writableDatabase }.isFailure) } finally { db.close() }
            SQLiteDatabase.openDatabase(context.getDatabasePath(name).path, null, SQLiteDatabase.OPEN_READONLY).use { original ->
                original.rawQuery("SELECT marker FROM preserved", null).use { assertTrue(it.moveToFirst()); assertEquals("kept", it.getString(0)) }
            }
        } finally { context.deleteDatabase(name) }
    }
}
