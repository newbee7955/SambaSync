package com.sambasync.tool

import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.widget.TextView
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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

/** Read-only UI timing on the 164-file loopback fixture. Uses the same input on both APKs. */
@RunWith(AndroidJUnit4::class)
class DirectoryListingTimingTest {
    private data class Fixture(val host: String, val port: Int, val share: String, val user: String, val password: String)

    @Test fun openAndReenterDirectoryUsingSavedConnection() = runBlocking(Dispatchers.IO) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        assumeTrue(InstrumentationRegistry.getArguments().getString("listing_fixture") == "true")
        val context = instrumentation.targetContext
        val fixture = File(context.filesDir, "qa-local-share.json").bufferedReader().use { Gson().fromJson(it, Fixture::class.java) }
        require(fixture.host == "127.0.0.1" && fixture.port in 1024..65535 && fixture.share == "qa")
        val accounts = EntryPointAccessors.fromApplication(context, QaAccess::class.java).accounts()
        val user = SambaUser(userAlias = "Listing QA " + UUID.randomUUID().toString().take(8),
            serverAddress = fixture.host, serverPort = fixture.port, defaultSharePath = "qa", loginAccount = fixture.user)
        accounts.addUser(user, fixture.password).getOrThrow()
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                val ui = WorkflowAccessibility()
                ui.press(ui.id("nav_files"))
                ui.press(ui.id("connection"))
                ui.press(ui.label(user.userAlias))
                val expected = (0 until 164).mapTo(mutableSetOf("child")) { "row-" + it.toString().padStart(3, '0') + ".txt" }
                repeat(3) { pass ->
                    var start = 0L
                    await(scenario) { list, adapter ->
                        val index = adapter.currentList.indexOfFirst { it.fileName == "listing" && it.isDirectory }
                        val row = if (index >= 0) list.findViewHolderForAdapterPosition(index)?.itemView else null
                        if (row == null || !row.isShown) return@await false
                        start = SystemClock.elapsedRealtime()
                        row.performClick()
                    }
                    await(scenario) { list, _ ->
                        list.isShown && list.getChildAt(0)?.findViewById<TextView>(R.id.tvFileName)?.text?.toString() in expected
                    }
                    val firstRowMillis = SystemClock.elapsedRealtime() - start
                    await(scenario) { list, adapter ->
                        if (adapter.itemCount < expected.size) {
                            list.rootView.findViewById<View>(R.id.more)?.takeIf { it.isShown && it.isEnabled }?.performClick()
                            return@await false
                        }
                        assertEquals(expected.size, adapter.itemCount)
                        assertEquals(expected, adapter.currentList.mapTo(mutableSetOf()) { it.fileName })
                        true
                    }
                    val fullMillis = SystemClock.elapsedRealtime() - start
                    instrumentation.sendStatus(2, Bundle().apply {
                        putString("listingTiming", "${pass + 1},$firstRowMillis,$fullMillis")
                    })
                    scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
                }
            }
        } finally {
            accounts.getUserById(user.userId)?.let { accounts.deleteUser(it).getOrThrow() }
        }
        Unit
    }

    private fun await(scenario: ActivityScenario<MainActivity>, ready: (RecyclerView, FileAdapter) -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 150_000
        var complete = false
        while (!complete && SystemClock.elapsedRealtime() < deadline) {
            scenario.onActivity { activity ->
                val list = activity.findViewById<RecyclerView>(R.id.files) ?: return@onActivity
                val adapter = list.adapter as? FileAdapter ?: return@onActivity
                complete = ready(list, adapter)
            }
            if (!complete) SystemClock.sleep(16)
        }
        assertTrue("Timed out waiting for the benchmark directory page", complete)
    }
}
