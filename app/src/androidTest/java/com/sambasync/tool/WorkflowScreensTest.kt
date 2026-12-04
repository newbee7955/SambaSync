package com.sambasync.tool

import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.app.Activity
import android.os.SystemClock
import android.view.View
import android.widget.EditText
import android.widget.RadioButton
import android.widget.TextView
import android.widget.ScrollView
import androidx.core.view.children
import androidx.core.widget.doAfterTextChanged
import androidx.recyclerview.widget.ConcatAdapter
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.room.Room
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import android.accessibilityservice.AccessibilityService
import androidx.appcompat.widget.Toolbar
import com.google.gson.Gson
import com.sambasync.tool.core.sync.PlannedFile
import com.sambasync.tool.ui.monitor.SyncDetailActivity
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.sambasync.tool.data.local.AppDatabase
import com.sambasync.tool.data.model.*
import com.sambasync.tool.ui.MainActivity
import com.sambasync.tool.ui.tasks.TaskEditActivity
import com.sambasync.tool.ui.users.ConnectionEditorDialog
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WorkflowScreensTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun pressBack() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        assertTrue(instrumentation.uiAutomation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK))
        instrumentation.waitForIdleSync()
    }

    @Test fun eachBottomDestinationKeepsItsPageWhenSwitchingAndRecreating() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            awaitHome(scenario)
            screenshot(scenario, "sync-home")
            scenario.onActivity { activity ->
                val nav = activity.findViewById<BottomNavigationView>(R.id.bottom_navigation)
                assertEquals(3, nav.menu.size())
                nav.selectedItemId = R.id.nav_files
                activity.openPage("queue")
                assertTrue(activity.supportFragmentManager.primaryNavigationFragment is com.sambasync.tool.ui.upload.UploadQueueFragment)
                nav.selectedItemId = R.id.nav_monitor
                nav.selectedItemId = R.id.nav_files
                assertTrue(activity.supportFragmentManager.primaryNavigationFragment is com.sambasync.tool.ui.upload.UploadQueueFragment)
            }
            scenario.recreate()
            awaitHome(scenario)
            scenario.onActivity { activity ->
                assertTrue(activity.supportFragmentManager.primaryNavigationFragment is com.sambasync.tool.ui.upload.UploadQueueFragment)
                activity.onBackPressedDispatcher.onBackPressed()
                assertTrue(activity.supportFragmentManager.primaryNavigationFragment is com.sambasync.tool.ui.files.FileBrowserFragment)
            }
        }
    }

    @Test fun openingRunWith164FilesMakesTheFirstRowVisible() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        assumeTrue(InstrumentationRegistry.getArguments().getString("history_timing") == "true")
        val entries = List(164) { i -> "qa-file-" + i.toString().padStart(3, '0') + ".txt" to "PENDING" }
        withRun(fixture(), SyncLogStatus.RUNNING, entries) { _, id ->
            repeat(3) { pass ->
                val start = SystemClock.elapsedRealtime()
                ActivityScenario.launch<SyncDetailActivity>(SyncDetailActivity.intent(context, id)).use { scenario ->
                    await(scenario) { activity ->
                        val list = activity.findViewById<View>(R.id.files) ?: return@await false
                        val matches = ArrayList<View>()
                        list.findViewsWithText(matches, entries.first().first, View.FIND_VIEWS_WITH_TEXT)
                        matches.any { it.isShown && it.getGlobalVisibleRect(android.graphics.Rect()) }
                    }
                    val elapsed = SystemClock.elapsedRealtime() - start
                    instrumentation.sendStatus(2, android.os.Bundle().apply { putString("historyTiming", "${pass + 1},$elapsed") })
                }
            }
        }
    }

    @Test fun wizardRetainsDirectionAndNameAndDoesNotRestoreConnectionPassword() {
        ActivityScenario.launch(TaskEditActivity::class.java).use { s ->
            await(s) { it.findViewById<View>(R.id.next).isShown }
            screenshot(s, "new-sync-direction")
            s.onActivity {
                it.findViewById<EditText>(R.id.name).setText("向导草稿")
                it.findViewById<RadioButton>(R.id.download).performClick()
                it.findViewById<View>(R.id.next).performClick()
            }
            await(s) { it.findViewById<View>(R.id.stepRoots).isShown }
            screenshot(s, "new-sync-folders")
            s.onActivity { a ->
                a.findViewById<View>(R.id.addConnection).performClick()
                a.supportFragmentManager.executePendingTransactions()
                val dialog = (a.supportFragmentManager.findFragmentByTag("connection") as ConnectionEditorDialog).requireDialog()
                dialog.findViewById<EditText>(R.id.etUserAlias).setText("草稿中的连接")
                dialog.findViewById<EditText>(R.id.etPassword).setText("transient-test-input")
            }
            s.recreate()
            s.onActivity { a ->
                val dialog = (a.supportFragmentManager.findFragmentByTag("connection") as ConnectionEditorDialog).requireDialog()
                assertEquals("草稿中的连接", dialog.findViewById<EditText>(R.id.etUserAlias).text.toString())
                assertEquals("", dialog.findViewById<EditText>(R.id.etPassword).text.toString())
                dialog.findViewById<View>(R.id.btnCancel).performClick()
            }
            await(s) { it.findViewById<View>(R.id.stepRoots).isShown }
            s.onActivity { it.findViewById<View>(R.id.back).performClick() }
            await(s) { it.findViewById<View>(R.id.stepDirection).isShown }
            s.onActivity {
                assertEquals("向导草稿", it.findViewById<EditText>(R.id.name).text.toString())
                assertTrue(it.findViewById<RadioButton>(R.id.download).isChecked)
            }
        }
    }

    @Test fun wizardActionsRemainReachableInLargeDarkLandscape() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("large_workflow") == "true")
        ActivityScenario.launch(TaskEditActivity::class.java).use { scenario ->
            await(scenario) { it.findViewById<View>(R.id.next).isShown }
            scenario.onActivity { a ->
                val config = a.resources.configuration
                assertEquals(Configuration.ORIENTATION_LANDSCAPE, config.orientation)
                assertEquals(Configuration.UI_MODE_NIGHT_YES, config.uiMode and Configuration.UI_MODE_NIGHT_MASK)
                assertTrue(config.fontScale >= 2f)
                val dp = a.resources.displayMetrics.density
                for (id in listOf(R.id.backup, R.id.download, R.id.both, R.id.next)) {
                    val item = a.findViewById<TextView>(id)
                    assertTrue(item.text.isNotBlank() && item.height / dp >= 48f && item.isFocusable)
                }
                a.findViewById<RadioButton>(R.id.both).performClick()
                a.findViewById<View>(R.id.next).performClick()
            }
            await(scenario) { it.findViewById<View>(R.id.stepRoots).isShown }
            screenshot(scenario, "new-sync-large-dark-landscape")
            scenario.onActivity { it.findViewById<ScrollView>(R.id.scroll).fullScroll(View.FOCUS_DOWN) }
            await(scenario) { !it.findViewById<ScrollView>(R.id.scroll).canScrollVertically(1) }
            screenshot(scenario, "new-sync-large-dark-landscape-actions")
            scenario.recreate()
            await(scenario) { it.findViewById<View>(R.id.stepRoots).isShown }
            scenario.onActivity { it.findViewById<View>(R.id.back).performClick() }
            await(scenario) { it.findViewById<RadioButton>(R.id.both).isShown && it.findViewById<RadioButton>(R.id.both).isChecked }
            scenario.onActivity { it.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT }
            await(scenario) { it.resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT && it.findViewById<RadioButton>(R.id.both).isChecked }
            scenario.onActivity { assertTrue(it.resources.configuration.screenWidthDp <= 340) }
            screenshot(scenario, "new-sync-large-dark-portrait")
            scenario.onActivity { it.findViewById<ScrollView>(R.id.scroll).fullScroll(View.FOCUS_DOWN) }
            await(scenario) { !it.findViewById<ScrollView>(R.id.scroll).canScrollVertically(1) }
            screenshot(scenario, "new-sync-large-dark-portrait-actions")
        }
    }

    @Test fun renamingLegacyTaskPreservesStoredConfigurationAndHistory() {
        val original = fixture()
        withFixture(original) { db ->
            val intent = Intent(context, TaskEditActivity::class.java).putExtra(TaskEditActivity.EXTRA_TASK_ID, original.taskId)
            ActivityScenario.launch<TaskEditActivity>(intent).use { s ->
                await(s) { it.findViewById<EditText>(R.id.name).text.toString() == original.taskName }
                s.onActivity { it.findViewById<EditText>(R.id.name).setText("改名后的任务") }
                await(s) { it.findViewById<View>(R.id.save).isShown }
                s.onActivity { it.findViewById<View>(R.id.save).performClick() }
                val deadline = SystemClock.elapsedRealtime() + 8_000
                var saved = runBlocking { db.syncTaskDao().getTaskById(original.taskId)!! }
                while (saved.taskName == original.taskName && SystemClock.elapsedRealtime() < deadline) {
                    SystemClock.sleep(40)
                    saved = runBlocking { db.syncTaskDao().getTaskById(original.taskId)!! }
                }
                assertEquals(original.copy(taskName = "改名后的任务", updateTime = saved.updateTime), saved)
            }
        }
    }

    @Test fun saveFailureKeepsEditorAndUserInput() {
        val original = fixture()
        withFixture(original) { db ->
            val intent = Intent(context, TaskEditActivity::class.java).putExtra(TaskEditActivity.EXTRA_TASK_ID, original.taskId)
            ActivityScenario.launch<TaskEditActivity>(intent).use { s ->
                await(s) { it.findViewById<EditText>(R.id.name).text.toString() == original.taskName }
                s.onActivity { it.findViewById<EditText>(R.id.name).setText("仍可修改") }
                await(s) { it.findViewById<View>(R.id.save).isShown }
                runBlocking { db.syncTaskDao().deleteTaskById(original.taskId) }
                s.onActivity { it.findViewById<View>(R.id.save).performClick() }
                await(s) { it.findViewById<TextView>(R.id.status).text.contains("保存失败") }
                s.onActivity {
                    assertFalse(it.isFinishing)
                    assertEquals("仍可修改", it.findViewById<EditText>(R.id.name).text.toString())
                }
            }
        }
    }

    @Test fun activityShowsExactPartialResultAndOnlyFailedRetry() {
        val now = System.currentTimeMillis()
        val t = fixture().copy(isEnabled = true, triggerMode = TriggerMode.MANUAL, lastAttemptAt = now,
            lastSuccessfulSyncAt = now - 3_600_000)
        withRun(t, SyncLogStatus.PARTIAL_SUCCESS, List(10) { i -> "file-$i.txt" to if (i < 8) "DONE" else "FAILED" }) { _, id ->
            ActivityScenario.launch<SyncDetailActivity>(SyncDetailActivity.intent(context, id)).use { s ->
                await(s) { it.findViewById<View>(R.id.retry)?.isShown == true &&
                    it.findViewById<TextView>(R.id.fileCount)?.text.toString() == "10 项" && fileRows(it).itemCount == 10 }
                screenshot(s, "activity-eight-success-two-failed")
                s.onActivity {
                    assertTrue(it.findViewById<TextView>(R.id.counts).text.contains("成功 8 · 失败 2"))
                    assertEquals("只重试失败项", it.findViewById<TextView>(R.id.retry).text.toString())
                    assertEquals(10, fileRows(it).itemCount)
                    assertFalse(it.findViewById<View>(R.id.cancel).isShown)
                }
            }
        }
    }

    @Test fun viewOwningTaskShowsCurrentTaskByIdAndBackReturnsToTheSameRun() {
        val account = SambaUser(userAlias = "本地测试甲", serverAddress = "127.0.0.1", isAnonymous = true)
        val otherAccount = SambaUser(userAlias = "本地测试乙", serverAddress = "127.0.0.1", isAnonymous = true)
        val atRunTime = fixture().copy(taskName = "同名的旧任务", associatedUserId = account.userId,
            localFolderPath = "相册甲", remoteFolderPath = "/share/a")
        val owner = atRunTime.copy(taskName = "改名后的相册甲")
        val other = fixture().copy(taskName = atRunTime.taskName, associatedUserId = otherAccount.userId,
            localFolderPath = "相册乙", remoteFolderPath = "/share/b")
        withRun(atRunTime, SyncLogStatus.SUCCESS, emptyList()) { db, runId ->
            try {
                runBlocking {
                    db.sambaUserDao().insertUsers(listOf(account, otherAccount))
                    db.syncTaskDao().updateTask(owner)
                    db.syncTaskDao().insertTask(other)
                }
                ActivityScenario.launch<SyncDetailActivity>(SyncDetailActivity.intent(context, runId)).use { run ->
                    await(run) { it.findViewById<View>(R.id.task)?.isShown == true }
                    run.onActivity {
                        assertEquals(atRunTime.taskName, it.findViewById<TextView>(R.id.title).text.toString())
                        it.findViewById<View>(R.id.task).performClick()
                    }
                    try {
                        awaitForeground("打开所属任务") { activity ->
                            if (activity is SyncDetailActivity) return@awaitForeground false
                            assertEquals("查看所属任务应打开只读的任务详情", "任务详情",
                                activity.findViewById<Toolbar>(R.id.toolbar)?.title?.toString())
                            true
                        }
                        awaitForeground("显示当前任务名和两端目录") { activity ->
                            listOf(owner.taskName, owner.localFolderPath, owner.remoteFolderPath, account.userAlias).all { activity.showsText(it) }
                        }
                        onForeground { activity ->
                            assertFalse(activity.showsText(other.localFolderPath))
                            assertFalse(activity.showsText(otherAccount.userAlias))
                            assertFalse(activity.findViewById<View>(R.id.stepDirection)?.isShown == true)
                        }
                        pressBack()
                        awaitForeground("返回原运行") { it is SyncDetailActivity && it.intent.getStringExtra(SyncDetailActivity.EXTRA_SYNC_LOG_ID) == runId }
                        run.onActivity { assertEquals(atRunTime.taskName, it.findViewById<TextView>(R.id.title).text.toString()) }
                    } finally {
                        onForeground { if (it !is SyncDetailActivity) it.finish() }
                    }
                }
            } finally {
                runBlocking {
                    db.syncTaskDao().deleteTaskById(other.taskId)
                    db.sambaUserDao().deleteUserById(account.userId)
                    db.sambaUserDao().deleteUserById(otherAccount.userId)
                }
            }
        }
    }

    @Test fun removedOwnerLeavesRunReadableWithoutAnActionToCreateOrOpenAnotherTask() {
        val owner = fixture()
        withRun(owner, SyncLogStatus.SUCCESS, emptyList()) { db, runId ->
            val other = fixture().copy(taskName = owner.taskName)
            try {
                runBlocking {
                    db.syncTaskDao().insertTask(other)
                    db.syncTaskDao().deleteTaskById(owner.taskId)
                }
                ActivityScenario.launch<SyncDetailActivity>(SyncDetailActivity.intent(context, runId)).use { run ->
                    await(run) { it.findViewById<TextView>(R.id.title)?.text?.toString() == owner.taskName }
                    run.onActivity {
                        assertFalse(it.findViewById<View>(R.id.task).isShown)
                        assertTrue("应说明任务已移除且运行记录仍然保留", it.showsText("所属任务已移除"))
                        assertFalse(it.showsText(it.getString(R.string.new_sync)))
                    }
                }
            } finally {
                runBlocking { db.syncTaskDao().deleteTaskById(other.taskId) }
            }
        }
    }

    @Test fun nullEditIdentityCannotBecomeANewTaskDraft() {
        val invalid = Intent(context, TaskEditActivity::class.java)
            .putExtra(TaskEditActivity.EXTRA_TASK_ID, null as String?)
        ActivityScenario.launch<TaskEditActivity>(invalid).use { editor ->
            await(editor) { it.findViewById<View>(R.id.next).isShown ||
                it.findViewById<TextView>(R.id.status).text.isNotBlank() }
            editor.onActivity {
                assertFalse("缺少编辑目标时，不能显示新建向导", it.findViewById<View>(R.id.stepDirection).isShown)
                assertFalse(it.findViewById<View>(R.id.next).isShown)
                assertTrue(it.findViewById<TextView>(R.id.status).text.isNotBlank())
            }
        }
    }

    @Test fun waitingRunOpensTheTaskReadOnlyAndEditingKeepsItsId() {
        val owner = fixture().copy(taskName = "待处理的相册", isEnabled = true, triggerMode = TriggerMode.MANUAL)
        withRun(owner, SyncLogStatus.WAITING, emptyList()) { _, runId ->
            ActivityScenario.launch<SyncDetailActivity>(SyncDetailActivity.intent(context, runId)).use { run ->
                await(run) { it.findViewById<View>(R.id.task)?.isShown == true }
                run.onActivity { it.findViewById<View>(R.id.task).performClick() }
                try {
                    awaitForeground("待处理运行也应先进入任务详情") {
                        it.findViewById<Toolbar>(R.id.toolbar)?.title?.toString() == "任务详情" && it.showsText(owner.taskName)
                    }
                    val ui = WorkflowAccessibility()
                    ui.press(ui.label(context.getString(R.string.task_edit)))
                    awaitForeground("单独点编辑后加载同一任务") {
                        it is TaskEditActivity && it.intent.getStringExtra(TaskEditActivity.EXTRA_TASK_ID) == owner.taskId &&
                            it.findViewById<EditText>(R.id.name).text.toString() == owner.taskName
                    }
                } finally {
                    // Close any child activities even if a navigation assertion failed.
                    repeat(2) {
                        onForeground { if (it !is SyncDetailActivity) it.finish() }
                        InstrumentationRegistry.getInstrumentation().waitForIdleSync()
                    }
                }
            }
        }
    }

    @Test fun removingTaskWhileItIsOpenKeepsTheRunAndRemovesTheEditAction() {
        val owner = fixture()
        withRun(owner, SyncLogStatus.SUCCESS, emptyList()) { _, runId ->
            ActivityScenario.launch<SyncDetailActivity>(SyncDetailActivity.intent(context, runId)).use { run ->
                await(run) { it.findViewById<View>(R.id.task)?.isShown == true }
                run.onActivity { it.findViewById<View>(R.id.task).performClick() }
                try {
                    awaitForeground("显示当前任务与编辑入口") { it.showsText(context.getString(R.string.task_edit)) && it.showsText(owner.taskName) }
                    val db = (context.applicationContext as SambaSyncApplication).database.get()
                    runBlocking { db.syncTaskDao().deleteTaskById(owner.taskId) }
                    awaitForeground("任务删除后隐藏编辑入口") { it.showsText("此任务已移除") && !it.showsText(context.getString(R.string.task_edit)) }
                    pressBack()
                    awaitForeground("原运行保留删除说明") {
                        it is SyncDetailActivity && it.intent.getStringExtra(SyncDetailActivity.EXTRA_SYNC_LOG_ID) == runId &&
                            it.showsText("所属任务已移除") && it.findViewById<View>(R.id.task)?.isShown != true
                    }
                } finally {
                    onForeground { if (it !is SyncDetailActivity) it.finish() }
                }
            }
        }
    }

    private fun Activity.showsText(text: String): Boolean {
        val matches = ArrayList<View>()
        window.decorView.findViewsWithText(matches, text, View.FIND_VIEWS_WITH_TEXT)
        return matches.any { it.isShown }
    }

    private fun onForeground(action: (Activity) -> Unit) {
        var failure: Throwable? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            try {
                ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).singleOrNull()?.let(action)
            } catch (error: Throwable) { failure = error }
        }
        failure?.let { throw it }
    }

    private fun awaitForeground(description: String, condition: (Activity) -> Boolean) {
        val until = SystemClock.elapsedRealtime() + 8_000
        while (SystemClock.elapsedRealtime() < until) {
            var ready = false
            onForeground { ready = condition(it) }
            if (ready) return
            SystemClock.sleep(40)
        }
        fail(description)
    }

    @Test fun retainingDeletionInActivityPersistsThePerFileDecision() {
        val t = fixture().copy(isEnabled = true, triggerMode = TriggerMode.MANUAL)
        withRun(t, SyncLogStatus.WAITING, listOf("retain.txt" to "REVIEW")) { db, id ->
            ActivityScenario.launch<SyncDetailActivity>(SyncDetailActivity.intent(context, id)).use { s ->
                await(s) { it.findViewById<View>(R.id.resume)?.isShown == true && !it.findViewById<View>(R.id.resume).isEnabled &&
                    fileRows(it).itemCount == 1 }
                screenshot(s, "activity-review-delete")
                s.onActivity { a ->
                    assertFalse(a.findViewById<View>(R.id.resume).isEnabled)
                    a.findViewById<RecyclerView>(R.id.files).scrollToPosition(1)
                }
                await(s) { fileCell(it, 1)?.text?.contains("retain.txt") == true }
                s.onActivity { fileCell(it, 1)!!.performClick() }
                val controls = WorkflowAccessibility()
                controls.press(controls.label("保留此文件"))
                s.onActivity { it.findViewById<RecyclerView>(R.id.files).scrollToPosition(0) }
                await(s) { it.findViewById<View>(R.id.resume)?.isEnabled == true }
                val row = runBlocking { db.runDao().file(id, "retain.txt")!! }
                assertEquals("DELETE_REMOTE", row.originalAction)
                assertEquals("SKIP", row.action)
                assertEquals("PENDING", row.state)
            }
        }
    }

    @Test fun liveDetailBindsOnlyVisibleFilesAndOneChangedRowAndRestoresPage() {
        val entries = List(164) { i -> "file-%03d.txt".format(java.util.Locale.ROOT, i) to "PENDING" }
        withRun(fixture().copy(isEnabled = true), SyncLogStatus.RUNNING, entries) { _, id ->
            ActivityScenario.launch<SyncDetailActivity>(SyncDetailActivity.intent(context, id)).use { s ->
                await(s) { it.findViewById<TextView>(R.id.fileCount)?.text.toString() == "164 项" && fileRows(it).itemCount == 40 }
                s.onActivity { a ->
                    val list = a.findViewById<RecyclerView>(R.id.files)
                    assertTrue(list.children.filterIsInstance<TextView>().count() < 40)
                    (list.layoutManager as LinearLayoutManager).scrollToPositionWithOffset(21, 0)
                }
                await(s) { fileCell(it, 21)?.text?.startsWith("file-020.txt") == true }
                val changes = mutableListOf<Pair<Int, Int>>()
                val bindings = mutableListOf<String>()
                s.onActivity { a ->
                    fileRows(a).registerAdapterDataObserver(object : RecyclerView.AdapterDataObserver() {
                        override fun onItemRangeChanged(positionStart: Int, itemCount: Int, payload: Any?) {
                            changes += positionStart to itemCount
                        }
                    })
                    val visible = a.findViewById<RecyclerView>(R.id.files).children.filterIsInstance<TextView>().toList()
                    assertTrue(visible.size in 1 until 40)
                    visible.forEach { cell -> cell.doAfterTextChanged { bindings += it.toString().substringBefore('\n') } }
                }
                val appDb = (context.applicationContext as SambaSyncApplication).database.get()
                runBlocking {
                    val file = appDb.runDao().file(id, "file-020.txt")!!
                    appDb.runDao().update(file.copy(state = "DONE"))
                }
                await(s) { fileCell(it, 21)?.text?.contains("已完成") == true }
                s.onActivity { a ->
                    assertEquals(listOf(20 to 1), changes)
                    assertEquals(listOf("file-020.txt"), bindings)
                    a.findViewById<RecyclerView>(R.id.files).scrollToPosition(41)
                }
                await(s) { it.findViewById<View>(R.id.next)?.isShown == true }
                s.onActivity { it.findViewById<View>(R.id.next).performClick() }
                await(s) { fileCell(it, 1)?.text?.startsWith("file-040.txt") == true }
                s.recreate()
                await(s) { fileRows(it).itemCount == 40 }
                s.onActivity { (it.findViewById<RecyclerView>(R.id.files).layoutManager as LinearLayoutManager).scrollToPositionWithOffset(1, 0) }
                await(s) { fileCell(it, 1)?.text?.startsWith("file-040.txt") == true }
            }
        }
    }

    private fun fileRows(a: SyncDetailActivity) =
        (a.findViewById<RecyclerView>(R.id.files).adapter as ConcatAdapter).adapters[1]

    private fun fileCell(a: SyncDetailActivity, position: Int) =
        a.findViewById<RecyclerView>(R.id.files).findViewHolderForAdapterPosition(position)?.itemView as? TextView

    private fun withRun(t: SyncTask, status: SyncLogStatus, rows: List<Pair<String, String>>, verify: (AppDatabase, String) -> Unit) {
        withFixture(t) { db ->
            val id = java.util.UUID.randomUUID().toString()
            val now = System.currentTimeMillis()
            val successes = rows.count { it.second == "DONE" }
            val failures = rows.count { it.second == "FAILED" }
            val log = SyncLog(id, t.taskId, t.taskName, t.associatedUserId, "测试共享", t.syncDirection.name, now,
                if (status == SyncLogStatus.WAITING) null else now + 10, 10, status, rows.size, successes, failures, 0,
                rows.size.toLong(), successes.toLong(), "文件处理结果", null, triggerSource = "TEST")
            try {
                runBlocking {
                    db.syncLogDao().insert(log)
                    if (status == SyncLogStatus.WAITING) db.runDao().insert(ActiveRun(t.taskId, id, t.configRevision, phase = "WAITING", prepared = true))
                    db.runDao().insertFiles(rows.map { (path, state) ->
                        val action = if (state == "REVIEW") "DELETE_REMOTE" else "UPLOAD"
                        val plan = PlannedFile(path, action, "local", "remote", 1, localSize = 1, remoteSize = 1)
                        RunFile(id, path, action, action, state, plan.localHash, plan.remoteHash, 1, path, 1, 1, null, null,
                            Gson().toJson(plan), error = "测试失败原因".takeIf { state == "FAILED" })
                    })
                }
                verify(db, id)
            } finally {
                runBlocking { db.runDao().release(id); db.syncLogDao().delete(log) }
                db.openHelper.writableDatabase.execSQL("DELETE FROM run_files WHERE runId=?", arrayOf(id))
            }
        }
    }

    private fun fixture() = SyncTask(taskName = "仅测试编辑", associatedUserId = "test-no-server",
        localFolderPath = "/legacy/old", remoteFolderPath = "/test", syncDirection = SyncDirection.BIDIRECTIONAL,
        conflictStrategy = ConflictStrategy.MANUAL_CHOOSE, compareStrategy = FileCompareStrategy.STRICT,
        deleteSyncEnabled = true, incrementalSyncEnabled = false, isEnabled = false,
        fileFilterRules = """{"includeExtensions":["jpg"]}""", retryConfig = """{"retryCount":5}""",
        triggerMode = TriggerMode.SCHEDULED, scheduleConfig = """{"frequency":"DAILY","scheduleTime":"12:30"}""",
        configRevision = 7, lastAttemptAt = 1001, lastSuccessfulSyncAt = 950, lastSyncTime = 990, lastSyncStatus = SyncStatus.PARTIAL_SUCCESS)

    private fun withFixture(task: SyncTask, action: (AppDatabase) -> Unit) {
        val db = Room.databaseBuilder(context, AppDatabase::class.java, AppDatabase.DATABASE_NAME).build()
        try {
            runBlocking { db.syncTaskDao().insertTask(task) }
            action(db)
        } finally {
            runBlocking { db.syncTaskDao().deleteTaskById(task.taskId) }
            db.close()
        }
    }

    private fun <T : Activity> await(s: ActivityScenario<T>, condition: (T) -> Boolean) {
        val start = SystemClock.elapsedRealtime()
        while (SystemClock.elapsedRealtime() - start < 8_000) {
            var ok = false
            s.onActivity { ok = condition(it) }
            if (ok) return
            SystemClock.sleep(40)
        }
        fail("The expected editor state did not appear.")
    }

    private fun awaitHome(s: ActivityScenario<MainActivity>) {
        val deadline = SystemClock.elapsedRealtime() + 8_000
        while (SystemClock.elapsedRealtime() < deadline) {
            var ready = false
            s.onActivity { ready = it.findViewById<View>(R.id.bottom_navigation).isShown && it.supportFragmentManager.primaryNavigationFragment != null }
            if (ready) return
            SystemClock.sleep(40)
        }
        fail("The sync home did not open.")
    }
}
