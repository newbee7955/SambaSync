package com.sambasync.tool

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.os.SystemClock
import android.view.View
import android.widget.ImageView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.gson.Gson
import com.sambasync.tool.data.model.SambaUser
import com.sambasync.tool.qa.QaAccess
import com.sambasync.tool.ui.MainActivity
import com.sambasync.tool.ui.files.FileAdapter
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class BrowserThumbnailTest {
    private data class Fixture(val host: String, val port: Int, val share: String, val user: String, val password: String)

    @Test fun visiblePhotosAndVideoShowTheirContentsAcrossDirectoryChanges() = runBlocking(Dispatchers.IO) {
        assumeTrue(InstrumentationRegistry.getArguments().getString("thumbnail_fixture") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val fixture = File(context.filesDir, "qa-local-share.json").bufferedReader().use { Gson().fromJson(it, Fixture::class.java) }
        require(fixture.host in setOf("127.0.0.1", "10.0.2.2") && fixture.port in 1024..65535 && fixture.share == "qa")
        val accounts = EntryPointAccessors.fromApplication(context, QaAccess::class.java).accounts()
        val account = SambaUser(userAlias = "Thumbnail QA " + UUID.randomUUID().toString().take(8),
            serverAddress = fixture.host, serverPort = fixture.port, defaultSharePath = "qa/thumbs", loginAccount = fixture.user)
        accounts.addUser(account, fixture.password).getOrThrow()
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                val ui = WorkflowAccessibility()
                ui.press(ui.id("nav_files"))
                ui.press(ui.id("connection"))
                ui.press(ui.label(account.userAlias))
                awaitList(scenario, "a directory larger than the viewport") { list, adapter ->
                    list.childCount > 0 && adapter.itemCount > list.childCount + 10
                }

                fun red(pixel: Int) = Color.red(pixel) > 150 && Color.green(pixel) < 90 && Color.blue(pixel) < 90
                fun blue(pixel: Int) = Color.blue(pixel) > 150 && Color.red(pixel) < 90 && Color.green(pixel) < 110
                checkImage(scenario, "red.jpg", ::red)
                checkImage(scenario, "blue.png", ::blue)
                checkImage(scenario, "clip.mp4") { Color.green(it) > 150 && Color.red(it) < 100 && Color.blue(it) < 100 }
                screenshot(scenario, "visible-thumbnails")

                reveal(scenario, "nested")
                awaitRow(scenario, "nested", "open the subdirectory") { it.performClick() }
                awaitList(scenario, "the nested directory") { _, adapter ->
                    adapter.currentList.any { it.filePath.endsWith("/nested/red.jpg") }
                }
                checkImage(scenario, "red.jpg", ::blue)
                scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
                awaitList(scenario, "the parent directory") { _, adapter ->
                    adapter.currentList.any { it.fileName == "nested" && it.isDirectory }
                }
                checkImage(scenario, "red.jpg", ::red)
            }
        } finally {
            accounts.getUserById(account.userId)?.let { accounts.deleteUser(it).getOrThrow() }
        }
        Unit
    }

    private fun checkImage(scenario: ActivityScenario<MainActivity>, name: String, colorMatches: (Int) -> Boolean) {
        reveal(scenario, name)
        awaitRow(scenario, name, "decoded thumbnail for $name") { row ->
            val icon = row.findViewById<ImageView>(R.id.ivFileIcon)
            if (icon.width <= 0 || icon.height <= 0) return@awaitRow false
            val image = Bitmap.createBitmap(icon.width, icon.height, Bitmap.Config.ARGB_8888)
            try {
                icon.draw(Canvas(image))
                colorMatches(image.getPixel(image.width / 2, image.height / 2))
            } finally { image.recycle() }
        }
    }

    private fun reveal(scenario: ActivityScenario<MainActivity>, name: String) {
        awaitList(scenario, "listing $name") { list, adapter ->
            val index = adapter.currentList.indexOfFirst { it.fileName == name }
            if (index < 0) return@awaitList false
            // A real swipe collapses the header. A layout-manager jump alone can leave the last rows clipped.
            if (list.startNestedScroll(View.SCROLL_AXIS_VERTICAL)) {
                list.dispatchNestedPreScroll(0, list.height, null, null)
                list.stopNestedScroll()
            }
            (list.layoutManager as LinearLayoutManager).scrollToPositionWithOffset(index, 0)
            true
        }
    }

    private fun awaitRow(scenario: ActivityScenario<MainActivity>, name: String, expectation: String, test: (View) -> Boolean) {
        awaitList(scenario, expectation) { list, adapter ->
            val position = adapter.currentList.indexOfFirst { it.fileName == name }
            val row = list.findViewHolderForAdapterPosition(position)?.itemView ?: return@awaitList false
            row.getGlobalVisibleRect(Rect()) && test(row)
        }
    }

    private fun awaitList(scenario: ActivityScenario<MainActivity>, expectation: String,
                          test: (RecyclerView, FileAdapter) -> Boolean) {
        val until = SystemClock.elapsedRealtime() + 30_000
        var matched = false
        while (!matched && SystemClock.elapsedRealtime() < until) {
            scenario.onActivity { activity ->
                val list = activity.findViewById<RecyclerView>(R.id.files) ?: return@onActivity
                val adapter = list.adapter as? FileAdapter ?: return@onActivity
                matched = test(list, adapter)
            }
            if (!matched) SystemClock.sleep(100)
        }
        assertTrue("Timed out waiting for $expectation", matched)
    }
}
