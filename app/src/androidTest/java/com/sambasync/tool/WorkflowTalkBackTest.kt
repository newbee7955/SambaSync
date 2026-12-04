package com.sambasync.tool

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.provider.DocumentsContract
import android.view.accessibility.AccessibilityManager
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.gson.Gson
import com.sambasync.tool.core.sync.LocalSyncIntegrationTest
import com.sambasync.tool.core.sync.PlannedFile
import com.sambasync.tool.core.sync.syncScope
import com.sambasync.tool.data.model.*
import com.sambasync.tool.qa.QaAccess
import com.sambasync.tool.ui.MainActivity
import com.sambasync.tool.ui.monitor.SyncDetailActivity
import com.sambasync.tool.ui.tasks.TaskEditActivity
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

/** Opt-in on the dedicated emulator. The Android screen reader runs alongside the automation. */
@RunWith(AndroidJUnit4::class)
class WorkflowTalkBackTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val app get() = EntryPointAccessors.fromApplication(context, QaAccess::class.java)
    private data class Endpoint(val host: String, val port: Int, val share: String, val user: String, val password: String)

    @Test fun screenReaderCreatesTaskChoosesConflictAndRetriesOnlyFailedRows() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("talkback_samba") == "true")
        val config = File(context.filesDir, "qa-local-share.json")
        assumeTrue("Needs the private localhost Samba fixture", config.isFile)
        val cfg = Gson().fromJson(config.readText(), Endpoint::class.java)
        require(cfg.host in setOf("localhost", "127.0.0.1", "10.0.2.2") && cfg.share == "qa")
        LocalSyncIntegrationTest().fixture { directory, tree ->
            val dir = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
            val sample = requireNotNull(DocumentsContract.createDocument(context.contentResolver, dir, "text/plain", "读屏预览样本.txt"))
            requireNotNull(context.contentResolver.openOutputStream(sample)).use { it.write("workflow preview".encodeToByteArray()) }
            val ui = WorkflowAccessibility(checkFocus = true)
            fun shell(cmd: String): String = ParcelFileDescriptor.AutoCloseInputStream(ui.automation.executeShellCommand(cmd))
                .bufferedReader().use { it.readText().trim() }
            val service = "com.google.android.marvin.talkback/.TalkBackService"
            val previous = listOf("enabled_accessibility_services", "accessibility_enabled", "touch_exploration_enabled")
                .associateWith { shell("settings get secure $it") }
            val services = previous.getValue("enabled_accessibility_services").takeUnless { it.isBlank() || it == "null" }
                ?.split(':').orEmpty().plus(service).distinct().joinToString(":")
            val id = UUID.randomUUID().toString()
            val alias = "读屏 QA " + id.take(8)
            val account = SambaUser(userAlias = alias, serverAddress = cfg.host, serverPort = cfg.port,
                defaultSharePath = cfg.share, loginAccount = cfg.user)
            app.accounts().addUser(account, cfg.password).getOrThrow()
            val screenReader = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
            try {
                shell("settings put secure enabled_accessibility_services $services")
                shell("settings put secure accessibility_enabled 1")
                await { screenReader.isTouchExplorationEnabled && screenReader.getEnabledAccessibilityServiceList(-1).any {
                    it.id.startsWith("com.google.android.marvin.talkback/")
                } }
                val task = create(ui, tree, directory, account, "无障碍任务 " + id.take(8))
                val local = app.local().open(tree.toString(), true)
                val remote = app.remote().open(account.userId, cfg.share)
                val scope = syncScope(task, local, remote)
                val conflict = PlannedFile("待核对.txt", "CONFLICT", "left", "right", 1, targetPath = "待核对 (手机副本).txt",
                    localSize = 1, remoteSize = 1, planScope = scope, allowedActions = listOf("SKIP", "KEEP_BOTH"))
                val review = seededRun(task, alias, SyncLogStatus.WAITING, listOf(conflict to "REVIEW"))
                val notice = Intent(context, MainActivity::class.java).putExtra(SyncDetailActivity.EXTRA_SYNC_LOG_ID, review)
                ActivityScenario.launch<MainActivity>(notice).use { main ->
                    ui.press(ui.find("待核对.txt") { node -> node.isClickable && node.text?.startsWith("待核对.txt") == true })
                    ui.press(ui.label("跳过此项"))
                    await { app.database().runDao().file(review, conflict.relativePath)?.action == "SKIP" }
                    ui.press(ui.label(context.getString(R.string.back_up)))
                    main.onActivity { assertEquals(R.id.nav_monitor, it.findViewById<com.google.android.material.bottomnavigation.BottomNavigationView>(R.id.bottom_navigation).selectedItemId) }
                }
                assertTrue(app.coordinator().cancelRun(review))
                val items = (1..10).map { i -> PlannedFile("核验-$i.txt", "SKIP", null, null, 0, planScope = scope,
                    localRoot = local.identity, remoteRoot = remote.identity) to if (i <= 8) "DONE" else "FAILED" }
                val partial = seededRun(task, alias, SyncLogStatus.PARTIAL_SUCCESS, items)
                ActivityScenario.launch<SyncDetailActivity>(SyncDetailActivity.intent(context, partial)).use {
                    ui.press(ui.id("retry"))
                    await { app.database().syncLogDao().getLogsByTaskId(task.taskId).first().any { it.parentRunId == partial } }
                }
                val child = app.database().syncLogDao().getLogsByTaskId(task.taskId).first().single { it.parentRunId == partial }
                assertEquals(setOf("核验-9.txt", "核验-10.txt"), app.database().runDao().page(child.logId, 20, 0).map { it.relativePath }.toSet())
                assertEquals(10, app.database().runDao().page(partial, 20, 0).size)
                instrumentation.sendStatus(0, Bundle().apply {
                    putString("qa_accessibility", "TalkBack enabled; focused/app-activated task save, conflict skip and two-file retry")
                })
            } finally {
                try {
                    val db = app.database()
                    for (task in app.tasks().getTasksByUserId(account.userId).first()) {
                        app.coordinator().cancelTask(task.taskId)
                        for (log in db.syncLogDao().getLogsByTaskId(task.taskId).first()) {
                            db.runDao().release(log.logId)
                            db.openHelper.writableDatabase.execSQL("DELETE FROM run_files WHERE runId=?", arrayOf(log.logId))
                            db.syncLogDao().delete(log)
                        }
                        app.tasks().deleteTaskById(task.taskId).getOrThrow()
                    }
                    app.accounts().deleteUser(account).getOrThrow()
                } finally {
                    previous.forEach { (key, value) ->
                        if (value == "null") shell("settings delete secure $key") else shell("settings put secure $key $value")
                    }
                }
            }
        }
    }

    private suspend fun create(ui: WorkflowAccessibility, tree: Uri, directory: String, account: SambaUser, name: String): SyncTask {
        ActivityScenario.launch(TaskEditActivity::class.java).use { scenario ->
            ui.type(ui.id("name"), name)
            ui.press(ui.id("both"))
            ui.press(ui.id("next"))
            ui.press(ui.id("connection"))
            ui.press(ui.label(account.userAlias))
            ui.press(ui.id("pickLocal"))
            // The system remembers the fixture's exact, freshly granted directory for this caller.
            ui.find(directory, documents = true) { it.text?.contains(directory) == true || it.contentDescription?.contains(directory) == true }
            val choose = setOf("use this folder", "select", "select folder", "选择", "选择此文件夹", "使用此文件夹")
            ui.press(ui.find("Use this folder", documents = true) { it.isEnabled && it.text?.toString()?.lowercase() in choose })
            ui.find("the requested directory in the grant confirmation", documents = true) {
                it.packageName != context.packageName && it.text?.contains(directory) == true
            }
            ui.press(ui.find("Allow folder access", documents = true) { it.isEnabled && it.text?.toString()?.lowercase() in setOf("allow", "允许") })
            ui.label(directory)
            ui.press(ui.id("next"))
            ui.label("预览变更")
            val save = ui.id("save")
            ui.find("the actual upload group") { it.text?.startsWith("上传到 NAS") == true }
            screenshot(scenario, "new-sync-real-preview")
            ui.press(save)
            await { app.tasks().getTasksByUserId(account.userId).first().any { it.taskName == name } }
        }
        val persisted = app.tasks().getTasksByUserId(account.userId).first().single { it.taskName == name }
        assertEquals(DocumentsContract.getTreeDocumentId(tree), DocumentsContract.getTreeDocumentId(Uri.parse(persisted.localTreeUri)))
        assertEquals(SyncDirection.BIDIRECTIONAL, persisted.syncDirection)
        return persisted
    }

    private suspend fun seededRun(task: SyncTask, alias: String, state: SyncLogStatus, files: List<Pair<PlannedFile, String>>): String {
        val id = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        val db = app.database()
        val waiting = state == SyncLogStatus.WAITING
        val log = SyncLog(id, task.taskId, task.taskName, task.associatedUserId, alias, task.syncDirection.name, now,
            if (waiting) null else now + 1, 1, state, files.size, files.count { it.second == "DONE" }, files.count { it.second == "FAILED" },
            0, 0, 0, "读屏验收", null)
        db.syncLogDao().insert(log)
        if (waiting) db.runDao().insert(ActiveRun(task.taskId, id, task.configRevision, phase = "WAITING", prepared = true))
        db.runDao().insertFiles(files.map { (f, result) ->
            RunFile(id, f.relativePath, f.action, f.action, result, f.localHash, f.remoteHash, f.size, f.targetPath,
                f.localSize, f.remoteSize, null, null, Gson().toJson(f))
        })
        return id
    }

    private suspend fun await(condition: suspend () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 25_000
        while (SystemClock.elapsedRealtime() < deadline) {
            if (condition()) return
            delay(100)
        }
        error("The expected workflow transition was not recorded.")
    }
}
