package com.sambasync.tool

import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.gson.Gson
import com.sambasync.tool.core.storage.SyncStore
import com.sambasync.tool.core.storage.sha256
import com.sambasync.tool.data.model.SambaUser
import com.sambasync.tool.qa.QaAccess
import com.sambasync.tool.ui.MainActivity
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class BrowserDeletionReviewTest {
    private data class Endpoint(val host: String, val port: Int, val share: String, val user: String, val password: String)
    private data class Owned(val name: String, val operation: String, val hash: String)

    @Test fun cancelledBatchKeepsFilesAndStaleSingleApprovalKeepsReplacement() = runBlocking(Dispatchers.IO) {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val config = File(ctx.filesDir, "qa-local-share.json")
        assumeTrue("Needs the private local Samba test fixture", config.isFile)
        val cfg = Gson().fromJson(config.readText(), Endpoint::class.java)
        require(cfg.host in setOf("localhost", "127.0.0.1", "10.0.2.2") && cfg.share == "qa")
        val app = EntryPointAccessors.fromApplication(ctx, QaAccess::class.java)
        val token = UUID.randomUUID().toString()
        val account = SambaUser(userAlias = "文件核对 QA " + token.take(8), serverAddress = cfg.host, serverPort = cfg.port,
            loginAccount = cfg.user, defaultSharePath = cfg.share)
        val created = mutableListOf<Owned>()
        app.accounts().addUser(account, cfg.password).getOrThrow()
        try {
            val share = app.remote().open(account.userId, cfg.share)
            val first = create(share, "a-$token.txt", "first temporary file").also(created::add)
            val second = create(share, "b-$token.txt", "second temporary file").also(created::add)
            val ui = WorkflowAccessibility()
            ActivityScenario.launch(MainActivity::class.java).use {
                ui.press(ui.id("nav_files"))
                ui.press(ui.id("connection"))
                ui.press(ui.label(account.userAlias))
                fun fileNode(name: String) = ui.find(name) { node ->
                    node.isClickable && node.contentDescription?.startsWith("$name，") == true
                }
                assertTrue(fileNode(first.name).performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK))
                ui.press(fileNode(second.name))
                fun startReview() {
                    ui.press(ui.id("selected"))
                    ui.press(ui.label("核对并删除"))
                    ui.find("two selected paths") { node -> node.text?.contains("上的 2 项") == true }
                }
                fun checkedPath(name: String) = ui.find(name) { node ->
                    node.isCheckable && node.isChecked && node.text?.endsWith("/$name") == true
                }

                startReview()
                checkedPath(first.name)
                checkedPath(second.name)
                ui.press(ui.label("核对所选项目"))
                ui.label("从 NAS 删除 2 项？")
                ui.find("destination and both filenames") { node ->
                    node.text?.contains(account.userAlias) == true && node.text?.contains(first.name) == true && node.text?.contains(second.name) == true
                }
                ui.press(ui.label("保留文件"))
                for (file in listOf(first, second)) {
                    assertTrue(share.committed(file.name, file.operation, file.hash))
                    assertEquals(file.hash, share.read(file.name).use { input -> sha256(input) })
                }

                startReview()
                ui.press(checkedPath(first.name))
                ui.press(ui.label("核对所选项目"))
                ui.label("从 NAS 删除 1 项？")
                ui.find("only the remaining selected path") { node -> node.text?.contains(account.userAlias) == true &&
                    node.text?.contains(second.name) == true && node.text?.contains(first.name) == false }
                removeOwned(share, second)
                val replacement = create(share, second.name, "new content written after approval was presented").also(created::add)
                ui.press(ui.label("从 NAS 删除"))
                ui.find("stale file rejected") { node -> node.text?.contains("已删除 0 项") == true &&
                    node.text?.contains("失败 1 项") == true && node.text?.contains(second.name) == true }
                assertTrue(share.committed(replacement.name, replacement.operation, replacement.hash))
                assertTrue(share.committed(first.name, first.operation, first.hash))
            }
        } finally {
            try {
                val share = app.remote().open(account.userId, cfg.share)
                for (file in created.asReversed()) removeOwned(share, file)
            } finally { app.accounts().deleteUser(account).getOrThrow() }
        }
    }

    private suspend fun create(share: SyncStore, path: String, text: String): Owned {
        assertNull(share.stat(path))
        val data = text.encodeToByteArray()
        val item = Owned(path, UUID.randomUUID().toString(), sha256(data.inputStream()))
        share.put(path, null, null, item.hash, data.size.toLong(), item.operation, { data.inputStream() }, {}, {})
        return item
    }

    private suspend fun removeOwned(share: SyncStore, item: Owned) {
        if (share.committed(item.name, item.operation, item.hash)) {
            share.remove(item.name, requireNotNull(share.stat(item.name)), item.hash, {}, UUID.randomUUID().toString())
        }
    }
}
