package com.sambasync.tool.ui.files

import android.app.Dialog
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.sambasync.tool.R
import com.sambasync.tool.data.model.SmbFileInfo
import com.sambasync.tool.ui.MainActivity
import kotlinx.coroutines.awaitCancellation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class FileThumbnailViewportTest {
    private val files = (0..10).map { n ->
        SmbFileInfo("$n.jpg", "/photos/$n.jpg", 100L, 123L, false, mimeType = "image/jpeg")
    }

    private fun clippedList(activity: MainActivity, adapter: FileAdapter): RecyclerView {
        val list = RecyclerView(activity)
        list.layoutManager = LinearLayoutManager(activity)
        list.itemAnimator = null
        list.adapter = adapter
        val sample = adapter.onCreateViewHolder(list, 0)
        sample.bind(files.first())
        sample.itemView.measure(
            View.MeasureSpec.makeMeasureSpec(activity.resources.displayMetrics.widthPixels, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        val margin = (sample.itemView.layoutParams as ViewGroup.MarginLayoutParams).bottomMargin
        val rowHeight = sample.itemView.measuredHeight + margin
        // RecyclerView lays out seven rows. Its parent exposes one and a half rows on screen.
        val host = FrameLayout(activity)
        host.addView(list, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 7 * rowHeight))
        activity.addContentView(host, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, rowHeight + rowHeight / 2))
        return list
    }

    @Test
    fun clippedListReadsPartialRowsAndClearsReusedPathsAcrossCredentialsAndAccounts() {
        val dirs = listOf(
            ThumbnailDirectory("first", 1, "/photos"),
            ThumbnailDirectory("first", 2, "/photos"),
            ThumbnailDirectory("second", 2, "/photos")
        )
        val reads = mutableListOf<Pair<ThumbnailDirectory, String>>()
        val started = dirs.associateWith { CountDownLatch(2) }
        val pictures = dirs.associateWith { Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888) }
        lateinit var viewport: FileThumbnailViewport
        lateinit var list: RecyclerView
        lateinit var adapter: FileAdapter
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                adapter = FileAdapter({}, { false })
                list = clippedList(activity, adapter)
                viewport = FileThumbnailViewport(list, adapter, activity.lifecycleScope) { id, version, file, _ ->
                    val dir = ThumbnailDirectory(id, version, "/photos")
                    reads += dir to file.fileName
                    started.getValue(dir).countDown()
                    pictures.getValue(dir)
                }
            }
            try {
                for (dir in dirs) {
                    scenario.onActivity {
                        val previous = list.findViewHolderForAdapterPosition(0) as? FileAdapter.FileViewHolder
                        viewport.setDirectory(dir)
                        assertTrue(adapter.currentList.isEmpty())
                        if (previous != null) {
                            assertFalse(previous.itemView.findViewById<ImageView>(R.id.ivFileIcon).drawable is BitmapDrawable)
                        }
                        adapter.submitList(files)
                        viewport.start()
                    }
                    assertTrue("Visible thumbnails were not requested", started.getValue(dir).await(10, TimeUnit.SECONDS))
                    InstrumentationRegistry.getInstrumentation().waitForIdleSync()
                    scenario.onActivity {
                        assertTrue(list.childCount > 2)
                        assertEquals(listOf("0.jpg", "1.jpg"), reads.filter { it.first == dir }.map { it.second })
                        val second = list.findViewHolderForAdapterPosition(1) as FileAdapter.FileViewHolder
                        val icon = second.itemView.findViewById<ImageView>(R.id.ivFileIcon)
                        assertSame(pictures.getValue(dir), (icon.drawable as BitmapDrawable).bitmap)
                        val original = icon.drawable
                        adapter.enterSelectionMode()
                        adapter.onBindViewHolder(second, 1)
                        assertSame(original, icon.drawable)
                    }
                }
            } finally {
                scenario.onActivity { viewport.stop() }
            }
        }
    }

    @Test
    fun coveringDialogCancelsReadsAndReusesCompletedThumbnailsOnDismiss() {
        val pending = CountDownLatch(1)
        val cancelled = CountDownLatch(1)
        val resumed = CountDownLatch(1)
        val reads = mutableListOf<String>()
        val image = Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888)
        lateinit var viewport: FileThumbnailViewport
        lateinit var list: RecyclerView
        var dialog: Dialog? = null
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val adapter = FileAdapter({}, { false })
                list = clippedList(activity, adapter)
                viewport = FileThumbnailViewport(list, adapter, activity.lifecycleScope) { _, _, file, _ ->
                    reads += file.fileName
                    if (file.fileName == "1.jpg") {
                        if (pending.count > 0) {
                            pending.countDown()
                            try {
                                awaitCancellation()
                            } finally {
                                cancelled.countDown()
                            }
                        } else {
                            resumed.countDown()
                        }
                    }
                    image
                }
                viewport.setDirectory(ThumbnailDirectory("account", 1, "/photos"))
                adapter.submitList(files)
                viewport.start()
            }
            try {
                assertTrue(pending.await(10, TimeUnit.SECONDS))
                scenario.onActivity { activity ->
                    dialog = Dialog(activity).apply {
                        setContentView(FrameLayout(activity))
                        show()
                        window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                    }
                }
                assertTrue("Covering the list must cancel the unfinished read", cancelled.await(10, TimeUnit.SECONDS))
                scenario.onActivity {
                    assertFalse(list.hasWindowFocus())
                    list.scrollBy(0, list.height)
                    list.scrollBy(0, -list.height)
                    assertEquals(listOf("0.jpg", "1.jpg"), reads)
                    dialog?.dismiss()
                }
                assertTrue(resumed.await(10, TimeUnit.SECONDS))
                scenario.onActivity {
                    assertEquals(listOf("0.jpg", "1.jpg", "1.jpg"), reads)
                    val holder = list.findViewHolderForAdapterPosition(0) as FileAdapter.FileViewHolder
                    val icon = holder.itemView.findViewById<ImageView>(R.id.ivFileIcon)
                    assertSame(image, (icon.drawable as BitmapDrawable).bitmap)
                }
            } finally {
                scenario.onActivity { dialog?.dismiss(); viewport.stop() }
            }
        }
    }
}
