package com.sambasync.tool.core.sync

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.provider.DocumentsContract
import android.util.AtomicFile
import android.widget.TextView
import android.view.accessibility.AccessibilityNodeInfo
import androidx.room.withTransaction
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.gson.Gson
import com.sambasync.tool.SambaSyncApplication
import com.sambasync.tool.R
import com.sambasync.tool.screenshot
import com.sambasync.tool.ui.monitor.SyncDetailActivity
import com.sambasync.tool.core.storage.ReviewRequiredException
import com.sambasync.tool.core.storage.sha256
import com.sambasync.tool.data.model.*
import com.sambasync.tool.qa.GrantFixtureActivity
import com.sambasync.tool.qa.QaAccess
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class LocalSyncIntegrationTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val automation = instrumentation.uiAutomation
    private val app get() = EntryPointAccessors.fromApplication(context, QaAccess::class.java)

    @Test fun documentsTreeRoundTrip() = fixture { _, tree ->
        val root = app.local().open(tree.toString(), requireWrite = true)
        val payload = "a verified document".encodeToByteArray()
        val hash = sha256(payload.inputStream())
        val op = UUID.randomUUID().toString()
        val name = "nested/new.txt"
        root.put(name, null, null, hash, payload.size.toLong(), op, { payload.inputStream() }, {}, {})
        assertArrayEquals(payload, root.read(name).use { it.readBytes() })
        val reopened = app.local().open(tree.toString(), requireWrite = true)
        assertEquals(root.identity, reopened.identity)
        assertTrue(reopened.committed(name, op, hash))
        assertEquals(listOf("new.txt"), reopened.children("nested").map { it.name })
        val before = reopened.stat(name)
        val emptyHash = sha256(byteArrayOf().inputStream())
        val error = runCatching {
            reopened.put(name, before, hash, emptyHash, 0, UUID.randomUUID().toString(),
                { byteArrayOf().inputStream() }, {}, {})
        }.exceptionOrNull()
        assertTrue("An existing SAF object requires a separate copy", error is ReviewRequiredException)
        assertArrayEquals(payload, reopened.read(name).use { it.readBytes() })
        assertTrue(runCatching { root.stat("../outside") }.exceptionOrNull() is ReviewRequiredException)
        val emptyOp = UUID.randomUUID().toString()
        reopened.put("nested/empty.txt", null, null, emptyHash, 0, emptyOp, { byteArrayOf().inputStream() }, {}, {})
        assertTrue(reopened.committed("nested/empty.txt", emptyOp, emptyHash))
        val interrupted = runCatching {
            reopened.put("nested/interrupted.txt", null, null, hash, payload.size.toLong(), UUID.randomUUID().toString(),
                { payload.inputStream() }, {}, {}, { throw kotlinx.coroutines.CancellationException("before publication") })
        }.exceptionOrNull()
        assertTrue(interrupted is kotlinx.coroutines.CancellationException)
        assertNull(reopened.stat("nested/interrupted.txt"))
        assertEquals(setOf("new.txt", "empty.txt"), reopened.children("nested").map { it.name }.toSet())
        val refusedParent = runCatching {
            reopened.put("unpublished/subdir/file.txt", null, null, hash, payload.size.toLong(),
                UUID.randomUUID().toString(), { payload.inputStream() }, {}, {},
                { throw kotlinx.coroutines.CancellationException("task disabled before creating directories") })
        }.exceptionOrNull()
        assertTrue(refusedParent is kotlinx.coroutines.CancellationException)
        assertNull(reopened.stat("unpublished"))
    }

    private data class Endpoint(val host: String, val port: Int, val share: String, val user: String, val password: String)

    @Test fun coordinatorAuthenticatedUpload() = authenticatedUpload(1)

    @Test fun runningDetailReportsCommittedFilesDuringAuthenticatedUpload() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("live_counter_fixture") == "true")
        authenticatedUpload(6)
    }

    private fun authenticatedUpload(fileCount: Int) {
        val trigger = InstrumentationRegistry.getArguments().getString("qaSyncTrigger") ?: "manual"
        require(trigger in setOf("manual", "scheduled"))
        val scheduled = trigger == "scheduled"
        val configFile = File(context.filesDir, "qa-local-share.json")
        assumeTrue("Supply the private localhost QA share fixture to enable this test", configFile.isFile)
        val cfg = Gson().fromJson(configFile.readText(), Endpoint::class.java)
        require(cfg.host in setOf("10.0.2.2", "127.0.0.1", "localhost") && cfg.share == "qa" && cfg.port in 1..65535)
        fixture { directory, tree ->
            val id = UUID.randomUUID().toString()
            val extension = "qa" + id.replace("-", "")
            val name = "old.$extension"
            val names = listOf(name) + (1 until fileCount).map { "extra-$it.$extension" }
            val bytes = if (fileCount == 1) "SambaSync QA $id".encodeToByteArray()
                else ByteArray(256 * 1024) { (it % 251).toByte() }
            val hash = sha256(bytes.inputStream())
            val account = SambaUser(userAlias = "QA $id", serverAddress = cfg.host, serverPort = cfg.port,
                loginAccount = cfg.user, defaultSharePath = cfg.share)
            var task = SyncTask(taskName = "QA $id", associatedUserId = account.userId, localFolderPath = directory,
                localTreeUri = tree.toString(), localGrantFlags = GRANT_FLAGS, remoteFolderPath = cfg.share,
                syncDirection = SyncDirection.LOCAL_TO_REMOTE, conflictStrategy = ConflictStrategy.MANUAL_CHOOSE,
                compareStrategy = FileCompareStrategy.STRICT, retryConfig = """{"retryCount":0}""",
                fileFilterRules = Gson().toJson(FileFilterRules(includeExtensions = listOf(extension))))
            val coordinator = app.coordinator()
            val db = app.database()
            val scheduler = (context.applicationContext as SambaSyncApplication).scheduleManager
            val registrations = context.getSharedPreferences("schedule_registration", android.content.Context.MODE_PRIVATE)
            app.accounts().addUser(account, cfg.password).getOrThrow()
            // The emulator exposes adb reverse as loopback even when Android reports CELLULAR.
            val preferences = context.getSharedPreferences("app_settings", android.content.Context.MODE_PRIVATE)
            val wifiOnly = preferences.all["only_wifi_sync"] as? Boolean
            val wasScheduled = preferences.all["scheduled_sync_enabled"] as? Boolean
            try {
                val overrides = preferences.edit().putBoolean("only_wifi_sync", false)
                if (scheduled) overrides.putBoolean("scheduled_sync_enabled", true)
                check(overrides.commit())
                val phone = app.local().open(tree.toString(), true)
                for (source in names) {
                    phone.put(source, null, null, hash, bytes.size.toLong(), UUID.randomUUID().toString(),
                        { bytes.inputStream() }, {}, {})
                }
                assertEquals("", shell("touch -t 200101010000 /sdcard/Download/$directory/$name"))
                assertTrue("Source must predate the first run",
                    requireNotNull(phone.stat(name)).modifiedAt in 1..1_100_000_000_000L)
                val due = if (scheduled) nextMinuteSlot() else null
                if (due != null) {
                    val config = ScheduleConfig(frequency = ScheduleFrequency.DAILY,
                        scheduleTime = due.format(DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)), requireWiFi = false)
                    task = task.copy(triggerMode = TriggerMode.SCHEDULED, scheduleConfig = Gson().toJson(config))
                }
                app.tasks().addTask(task).getOrThrow()
                assertTrue(coordinator.observeRuns(task.taskId).first().isEmpty())
                if (due != null) {
                    scheduler.register(task)
                    assertEquals(due.toInstant().toEpochMilli(), registrations.getLong("due-" + task.taskId, 0))
                } else {
                    val plan = coordinator.preview(task)
                    assertEquals(names.toSet(), plan.mapTo(mutableSetOf()) { it.relativePath })
                    assertTrue(plan.all { it.action == "UPLOAD" })
                    val runId = coordinator.start(task, plan)
                    if (fileCount > 1) checkRunningDetail(runId, fileCount, bytes.size)
                }
                // An alarm run must be created by ScheduledSyncReceiver and plan from its own first scan.
                val active = setOf(SyncLogStatus.STARTED, SyncLogStatus.RUNNING)
                val log = withTimeout(if (scheduled) 160_000L else 90_000L) {
                    coordinator.observeRuns(task.taskId).first { logs -> logs.any { it.status !in active } }.single()
                }
                assertEquals(if (scheduled) "SCHEDULED" else "MANUAL", log.triggerSource)
                val runId = log.logId
                if (due != null) {
                    val timestamp = due.toInstant().toEpochMilli()
                    assertTrue(log.triggerKey.orEmpty().endsWith(":" + timestamp))
                    assertTrue("Run started before the registered alarm", log.startTime >= timestamp)
                    assertEquals(runId, db.runDao().triggered(requireNotNull(log.triggerKey)))
                }
                assertEquals(log.detailMessage, SyncLogStatus.SUCCESS, log.status)
                assertEquals(fileCount, log.successFiles)
                assertEquals(fileCount * bytes.size.toLong(), log.transferredBytes)
                assertNotNull(app.tasks().getTaskById(task.taskId)?.lastSuccessfulSyncAt)
                val row = requireNotNull(db.runDao().file(runId, name))
                assertEquals("UPLOAD", row.originalAction)
                val item = Gson().fromJson(row.payload, PlannedFile::class.java)
                assertEquals(hash, item.localHash)
                val remote = app.remote().open(account.userId, cfg.share)
                assertArrayEquals(bytes, remote.read(name).use { it.readBytes() })
                assertTrue(remote.committed(name, item.operationId, hash))
                val secondPlan = app.coordinator().preview(task)
                assertEquals(fileCount, secondPlan.size)
                assertTrue(secondPlan.all { it.action == "SKIP" })
                instrumentation.sendStatus(0, Bundle().apply {
                    putString("qa_sync_run", runId)
                    putString("qa_sync_trigger", log.triggerSource)
                    putLong("qa_run_started", log.startTime)
                    if (due != null) putLong("qa_alarm_due", due.toInstant().toEpochMilli())
                    putLong("qa_verified_bytes", log.transferredBytes)
                    putInt("qa_verified_files", log.successFiles)
                })
            } finally {
                try {
                    if (scheduled) scheduler.cancelScheduledTask(task.taskId)
                    coordinator.cancelTask(task.taskId)
                    val logs = coordinator.observeRuns(task.taskId).first()
                    for (log in logs) for (source in names) {
                        val row = db.runDao().file(log.logId, source) ?: continue
                        val item = Gson().fromJson(row.payload, PlannedFile::class.java)
                        val remote = app.remote().open(account.userId, cfg.share)
                        if (item.relativePath == source && item.localHash == hash && remote.committed(source, item.operationId, hash)) {
                            remote.remove(source, requireNotNull(remote.stat(source)), hash, {}, UUID.randomUUID().toString())
                            assertNull(remote.stat(source))
                        }
                    }
                    db.withTransaction {
                        for (log in logs) {
                            db.openHelper.writableDatabase.delete("scheduled_triggers", "runId=?", arrayOf(log.logId))
                            db.openHelper.writableDatabase.delete("run_files", "runId=?", arrayOf(log.logId))
                        }
                        db.syncFileDetailDao().deleteDetailsByTaskId(task.taskId)
                        db.syncLogDao().deleteLogsByTaskId(task.taskId)
                    }
                } finally {
                    val restore = preferences.edit()
                    if (wifiOnly == null) restore.remove("only_wifi_sync") else restore.putBoolean("only_wifi_sync", wifiOnly)
                    if (scheduled) {
                        if (wasScheduled == null) restore.remove("scheduled_sync_enabled")
                        else restore.putBoolean("scheduled_sync_enabled", wasScheduled)
                    }
                    check(restore.commit())
                    app.tasks().deleteTaskById(task.taskId).getOrThrow()
                    if (scheduled) {
                        scheduler.cancelScheduledTask(task.taskId)
                        assertFalse(registrations.contains("due-" + task.taskId))
                        assertFalse(registrations.contains("signature-" + task.taskId))
                    }
                    app.accounts().deleteUser(account).getOrThrow()
                }
            }
        }
    }

    private suspend fun nextMinuteSlot(): ZonedDateTime {
        var now = ZonedDateTime.now()
        val next = now.plusMinutes(1).withSecond(0).withNano(0)
        val remaining = next.toInstant().toEpochMilli() - now.toInstant().toEpochMilli()
        if (remaining > 5_000) return next
        delay(remaining + 100)
        now = ZonedDateTime.now()
        return now.plusMinutes(1).withSecond(0).withNano(0)
    }

    private data class ReleaseSeed(
        val taskId: String, val userId: String, val directory: String, val tree: String,
        val file: String, val hash: String, val bytes: Long, val sourceOperation: String, val previousWifi: Boolean?,
        val download: Boolean = false
    )

    /** Only runs for a deliberate prepare / verify / cleanup argument on the dedicated emulator. */
    @Test fun releaseSmokeFixture() {
        val action = InstrumentationRegistry.getArguments().getString("qaReleaseFixture")
        assumeTrue("Opt-in release-fixture command", action in setOf("prepare", "verify", "cleanup"))
        requireEmulator()
        val manifest = AtomicFile(File(context.filesDir, "qa-release-smoke.json"))
        val gson = Gson()
        val prefs = context.getSharedPreferences("app_settings", android.content.Context.MODE_PRIVATE)
        if (action == "cleanup" && !manifest.baseFile.exists()) return
        if (action == "prepare") {
            check(!manifest.baseFile.exists()) { "A release fixture already exists. Verify or clean that fixture first." }
            val file = File(context.filesDir, "qa-local-share.json")
            require(file.isFile) { "The private QA connection is missing" }
            val endpoint = gson.fromJson(file.readText(), Endpoint::class.java)
            require(endpoint.host in setOf("10.0.2.2", "127.0.0.1", "localhost") && endpoint.share == "qa")
            val direction = InstrumentationRegistry.getArguments().getString("qaReleaseDirection") ?: "upload"
            require(direction in setOf("upload", "download"))
            val download = direction == "download"
            fixture(retain = true) { directory, tree ->
                require(app.tasks().getAllTasksList().none { it.taskName == RELEASE_NAME }) { "QA task name is already in use" }
                val seedText = UUID.randomUUID().toString()
                // A larger source lets the host press Home during a real transfer in the uninstrumented release.
                val backgroundProbe = InstrumentationRegistry.getArguments().getString("qaReleaseBackground") == "true"
                val bytes = if (backgroundProbe) ByteArray(4 * 1024 * 1024).also {
                    java.util.Random(UUID.fromString(seedText).mostSignificantBits).nextBytes(it)
                } else "Release worker QA $seedText".encodeToByteArray()
                val name = "release-" + seedText + ".qasource"
                val seed = ReleaseSeed(UUID.randomUUID().toString(), UUID.randomUUID().toString(), directory,
                    tree.toString(), name, sha256(bytes.inputStream()), bytes.size.toLong(), UUID.randomUUID().toString(),
                    prefs.all["only_wifi_sync"] as? Boolean, download)
                val out = manifest.startWrite()
                try {
                    out.write(gson.toJson(seed).encodeToByteArray())
                    manifest.finishWrite(out)
                } catch (error: Exception) { manifest.failWrite(out); throw error }
                val account = SambaUser(userId = seed.userId, userAlias = "QA release " + seed.userId,
                    serverAddress = endpoint.host, serverPort = endpoint.port, loginAccount = endpoint.user, defaultSharePath = "qa")
                app.accounts().addUser(account, endpoint.password).getOrThrow()
                val remote = app.remote().open(seed.userId, "qa")
                require(remote.stat(name) == null)
                val phone = app.local().open(seed.tree, true)
                val source = if (download) remote else phone
                source.put(name, null, null, seed.hash, seed.bytes, seed.sourceOperation, { bytes.inputStream() }, {}, {})
                val task = SyncTask(taskId = seed.taskId, taskName = RELEASE_NAME, associatedUserId = seed.userId,
                    localFolderPath = directory, localTreeUri = seed.tree, localGrantFlags = GRANT_FLAGS, remoteFolderPath = "qa",
                    syncDirection = if (download) SyncDirection.REMOTE_TO_LOCAL else SyncDirection.LOCAL_TO_REMOTE,
                    conflictStrategy = ConflictStrategy.MANUAL_CHOOSE,
                    compareStrategy = FileCompareStrategy.STRICT, retryConfig = """{"retryCount":0}""",
                    fileFilterRules = gson.toJson(FileFilterRules(includeExtensions = listOf("qasource"),
                        excludePathPatterns = listOf("^(?!" + Regex.escape(name) + "$).+"))))
                app.tasks().addTask(task).getOrThrow()
                assertEquals(if (download) "DOWNLOAD" else "UPLOAD", app.coordinator().preview(task).single().action)
                check(prefs.edit().putBoolean("only_wifi_sync", false).commit())
                instrumentation.sendStatus(0, Bundle().apply {
                    putString("qa_release_task", task.taskId)
                    putString("qa_release_file", name)
                    putString("qa_release_direction", direction)
                    putString("qa_release_directory", directory)
                    putString("qa_source_sha256", seed.hash)
                    putLong("qa_source_bytes", seed.bytes)
                })
            }
            return
        }
        val seed = gson.fromJson(manifest.openRead().bufferedReader().use { it.readText() }, ReleaseSeed::class.java)
        check(Regex("SambaSyncQA-[a-f0-9-]{36}").matches(seed.directory))
        val tree = Uri.parse(seed.tree)
        check(DocumentsContract.getTreeDocumentId(tree) == "primary:Download/" + seed.directory)
        runBlocking(Dispatchers.IO) {
            val task = app.tasks().getTaskById(seed.taskId)
            check(task == null || task.taskName == RELEASE_NAME && task.associatedUserId == seed.userId && task.localTreeUri == seed.tree)
            val account = app.accounts().getUserById(seed.userId)
            check(account == null || account.userAlias == "QA release " + seed.userId &&
                account.serverAddress in setOf("10.0.2.2", "127.0.0.1", "localhost") && account.defaultSharePath == "qa")
            val logs = app.coordinator().observeRuns(seed.taskId).first()
            val remote = account?.let { app.remote().open(it.userId, "qa") }
            val localGranted = context.contentResolver.persistedUriPermissions.any { it.uri == tree }
            val phone = if (localGranted) app.local().open(seed.tree, true) else null
            val destination = if (seed.download) phone else remote
            val receipt = logs.firstNotNullOfOrNull { log ->
                val row = app.database().runDao().file(log.logId, seed.file) ?: return@firstNotNullOfOrNull null
                val plan = gson.fromJson(row.payload, PlannedFile::class.java)
                log.takeIf { plan.relativePath == seed.file &&
                    (if (seed.download) plan.remoteHash else plan.localHash) == seed.hash &&
                    destination?.committed(seed.file, plan.operationId, seed.hash) == true }
            }
            if (action == "verify") {
                val log = requireNotNull(receipt) { "No release run has a matching committed-file receipt" }
                assertEquals(SyncLogStatus.SUCCESS, log.status)
                assertEquals(1, log.successFiles)
                assertEquals(seed.bytes, log.transferredBytes)
                assertEquals(seed.hash, requireNotNull(destination).read(seed.file).use { sha256(it) })
                assertNotNull(task?.lastSuccessfulSyncAt)
                instrumentation.sendStatus(0, Bundle().apply {
                    putString("qa_release_run", log.logId)
                    putLong("qa_verified_bytes", log.transferredBytes)
                    putInt("qa_verified_files", log.successFiles)
                })
            } else {
                check(app.coordinator().findActiveRun(seed.taskId) == null) { "Stop the active QA task before cleanup" }
                val existing = remote?.stat(seed.file)
                if (existing != null) {
                    check(if (seed.download) remote.committed(seed.file, seed.sourceOperation, seed.hash)
                        else receipt != null) { "Unconfirmed remote object was preserved" }
                    remote.remove(seed.file, existing, seed.hash, {}, UUID.randomUUID().toString())
                }
                if (phone != null) {
                    val local = phone.stat(seed.file)
                    if (local != null) {
                        check(if (seed.download) receipt != null else phone.committed(seed.file, seed.sourceOperation, seed.hash)) {
                            "Changed local file was preserved"
                        }
                        val uri = DocumentsContract.buildDocumentUriUsingTree(tree, requireNotNull(local.identity))
                        check(DocumentsContract.deleteDocument(context.contentResolver, uri))
                    }
                    check(phone.children("").isEmpty()) { "The QA directory contains additional files and was preserved" }
                    check(DocumentsContract.deleteDocument(context.contentResolver,
                        DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))))
                    if (context.contentResolver.persistedUriPermissions.any { it.uri == tree }) {
                        context.contentResolver.releasePersistableUriPermission(tree, GRANT_FLAGS)
                    }
                }
                app.database().syncFileDetailDao().deleteDetailsByTaskId(seed.taskId)
                for (log in logs) app.database().openHelper.writableDatabase.delete("run_files", "runId=?", arrayOf(log.logId))
                app.database().runDao().clearBaseline(seed.taskId)
                app.database().syncLogDao().deleteLogsByTaskId(seed.taskId)
                task?.let { app.tasks().deleteTaskById(it.taskId).getOrThrow() }
                account?.let { app.accounts().deleteUser(it).getOrThrow() }
                val restore = prefs.edit()
                if (seed.previousWifi == null) restore.remove("only_wifi_sync") else restore.putBoolean("only_wifi_sync", seed.previousWifi)
                check(restore.commit())
                manifest.delete()
            }
        }
    }

    private fun checkRunningDetail(runId: String, fileCount: Int, bytesPerFile: Int) {
        ActivityScenario.launch<SyncDetailActivity>(SyncDetailActivity.intent(context, runId)).use { scenario ->
            val deadline = SystemClock.elapsedRealtime() + 90_000
            var observed = 0
            while (observed == 0 && SystemClock.elapsedRealtime() < deadline) {
                scenario.onActivity { activity ->
                    val header = activity.findViewById<TextView>(R.id.counts) ?: return@onActivity
                    val state = activity.findViewById<TextView>(R.id.state)?.text?.toString()
                    val count = Regex("成功 (\\d+)").find(header.text)?.groupValues?.get(1)?.toInt() ?: return@onActivity
                    if (state == "运行中" && count in 1 until fileCount) {
                        val bytes = activity.findViewById<TextView>(R.id.transferred).text
                        assertTrue(bytes.contains("${count * bytesPerFile} 字节"))
                        observed = count
                    }
                }
                if (observed == 0) SystemClock.sleep(30)
            }
            assertTrue("Expected nonzero committed files and bytes in the running detail screen", observed > 0)
            instrumentation.sendStatus(2, Bundle().apply { putString("observedWhileRunning", "$observed,${observed * bytesPerFile}") })
            screenshot(scenario, "running-committed-files")
        }
    }

    private fun requireEmulator() {
        assumeTrue("The QA fixture only creates directories on an emulator",
            Build.FINGERPRINT.contains("emulator", true) || Build.MODEL.contains("sdk", true) ||
                shell("getprop ro.kernel.qemu") == "1" || shell("getprop ro.boot.qemu") == "1")
    }

    internal fun fixture(retain: Boolean = false, body: suspend (String, Uri) -> Unit) {
        requireEmulator()
        val directory = "SambaSyncQA-" + UUID.randomUUID()
        assertEquals("", shell("mkdir /sdcard/Download/$directory"))
        var granted: Uri? = null
        var completed = false
        try {
            GrantFixtureActivity.result = null
            automation.serviceInfo = automation.serviceInfo.apply {
                flags = flags or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
            }
            context.startActivity(Intent(context, GrantFixtureActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("directory", directory))
            var sawDirectory = false
            val deadline = SystemClock.uptimeMillis() + 60_000
            while (GrantFixtureActivity.result == null && SystemClock.uptimeMillis() < deadline) {
                val nodes = flatten(automation.rootInActiveWindow).toList()
                if (nodes.any { it.text?.toString() == directory || it.contentDescription?.toString()?.contains(directory) == true }) {
                    sawDirectory = true
                }
                if (sawDirectory) {
                    val choice = nodes.firstOrNull {
                        val label = it.text?.toString()?.trim()?.lowercase()
                        val namedFolder = label?.contains(directory.lowercase()) == true &&
                            (label.startsWith("select ") || label.startsWith("选择"))
                        it.isEnabled && (namedFolder || label in setOf("use this folder", "select", "select folder", "选择",
                            "选择此文件夹", "使用此文件夹", "使用此文件夹中的文件", "allow", "允许"))
                    }
                    if (choice != null) {
                        var clickable: AccessibilityNodeInfo? = choice
                        while (clickable != null && !clickable.isClickable) clickable = clickable.parent
                        clickable?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                    }
                }
                SystemClock.sleep(150)
            }
            val selected = requireNotNull(GrantFixtureActivity.result) { "The system picker did not grant the dedicated QA directory" }
            granted = selected
            assertEquals("primary:Download/$directory", DocumentsContract.getTreeDocumentId(selected))
            runBlocking(Dispatchers.IO) { body(directory, selected) }
            completed = true
        } finally {
            if (retain && completed) {
                // The opt-in release smoke keeps this exact grant across a signed APK update.
            } else if (granted != null && DocumentsContract.getTreeDocumentId(granted) == "primary:Download/$directory") {
                val doc = DocumentsContract.buildDocumentUriUsingTree(granted, DocumentsContract.getTreeDocumentId(granted))
                DocumentsContract.deleteDocument(context.contentResolver, doc)
                if (context.contentResolver.persistedUriPermissions.any { it.uri == granted }) {
                    context.contentResolver.releasePersistableUriPermission(granted, GRANT_FLAGS)
                }
                assertTrue(runCatching { app.local().open(granted.toString(), false) }.exceptionOrNull() is SecurityException)
            } else {
                shell("rmdir /sdcard/Download/$directory")
            }
        }
    }

    private fun flatten(node: AccessibilityNodeInfo?): Sequence<AccessibilityNodeInfo> = sequence {
        if (node != null) {
            yield(node)
            for (i in 0 until node.childCount) yieldAll(flatten(node.getChild(i)))
        }
    }

    private fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command)).bufferedReader().use { it.readText().trim() }

    private companion object {
        const val RELEASE_NAME = "QA 发布版首次同步"
        const val GRANT_FLAGS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    }
}
