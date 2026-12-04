package com.sambasync.tool.ui.monitor

import android.content.Context
import android.content.res.Configuration
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.sambasync.tool.R
import com.sambasync.tool.core.sync.LiveSyncProgress
import com.sambasync.tool.core.sync.RunTransferFrame
import com.sambasync.tool.core.sync.SyncTransferPhase
import com.sambasync.tool.data.model.SyncLog
import com.sambasync.tool.data.model.SyncLogStatus
import com.sambasync.tool.databinding.HistoryDetailHeaderBinding
import com.sambasync.tool.ui.common.notificationText
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Locale
import kotlin.math.roundToInt

@RunWith(AndroidJUnit4::class)
class SyncProgressHeaderTest {
    private val log = SyncLog("run", "task", "同步测试", "user", "测试连接", "LOCAL_TO_REMOTE", 1, null, null,
        SyncLogStatus.RUNNING, 2, 1, 0, 0, 6144, 2048, null, null)

    private fun copying(speed: Long? = 1536L) = LiveSyncProgress(RunTransferFrame(
        phase = SyncTransferPhase.TRANSFERRING, fileName = "私人照片.jpg", fileBytes = 1024L, fileTotalBytes = 4096L,
        committedBytes = 2048L, totalBytes = 6144L, finishedFiles = 1, totalFiles = 2, copiedThisAttempt = 1024L
    ), speed)

    @Test fun liveHeaderShowsFileAndOverallBytesAndPrivateNamesStayOffNotifications() = withHeader { context, b, header ->
        val transfer = copying()
        header.show(log, transfer)
        assertEquals(50, b.progress.progress)
        assertEquals("50%", b.overallPercent.text.toString())
        assertTrue(b.overallBytes.text.contains("3 KiB / 6 KiB"))
        assertTrue(b.currentFileName.text.contains("私人照片.jpg"))
        assertEquals(25, b.fileProgress.progress)
        assertTrue(b.currentFileBytes.text.contains("1 KiB / 4 KiB"))
        assertTrue(b.currentFileBytes.text.contains("25%"))
        assertTrue(b.transferSpeed.text.contains("1.5 KiB/s"))
        val notification = transfer.notificationText(context)
        assertTrue(notification.contains("50%") && notification.contains("1.5 KiB/s"))
        assertFalse(notification.contains("私人照片"))
        assertEquals(View.ACCESSIBILITY_LIVE_REGION_NONE, b.transferSpeed.accessibilityLiveRegion)
        assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO, b.fileProgress.importantForAccessibility)
    }

    @Test fun measuringAndAStallAreDistinctAndVerificationClearsSpeed() = withHeader { context, b, header ->
        val measuring = copying(null)
        header.show(log, measuring)
        assertTrue(b.transferSpeed.text.contains("测量中"))
        assertTrue(measuring.notificationText(context).contains("测量中"))
        val stalled = copying(0)
        header.show(log, stalled)
        assertTrue(b.transferSpeed.text.contains("0 B/s"))
        assertTrue(b.transferPhase.text.contains("暂未传输新数据"))
        assertTrue(stalled.notificationText(context).contains("0 B/s"))
        val verifying = stalled.copy(frame = stalled.frame.copy(phase = SyncTransferPhase.VERIFYING), bytesPerSecond = 1536)
        header.show(log, verifying)
        assertTrue(b.transferPhase.text.contains("校验"))
        assertEquals(View.GONE, b.transferSpeed.visibility)
        assertTrue(b.transferSpeed.text.isEmpty())
        assertFalse(verifying.notificationText(context).contains("/s"))
    }

    @Test fun unknownTotalsNeverBecomeAFabricatedPercentageAndOldFramesCannotSurviveAStop() = withHeader { context, b, header ->
        val early = copying().let { it.copy(frame = it.frame.copy(phase = SyncTransferPhase.PREPARING, fileName = null,
            totalBytes = null, fileTotalBytes = null, fileBytes = 0L, totalFiles = 0, finishedFiles = 0)) }
        header.show(log, early)
        assertTrue(b.progress.isIndeterminate)
        assertEquals(View.GONE, b.overallPercent.visibility)
        assertEquals(View.GONE, b.currentFileName.visibility)
        assertEquals(View.GONE, b.transferSpeed.visibility)
        header.show(log, copying())
        header.show(log, null)
        assertEquals(View.GONE, b.transferSpeed.visibility)
        assertTrue(b.currentFileName.text.isEmpty())
        for (state in listOf(SyncLogStatus.STARTED, SyncLogStatus.WAITING, SyncLogStatus.CANCELLED,
                SyncLogStatus.PARTIAL_SUCCESS, SyncLogStatus.FAILED, SyncLogStatus.SUCCESS)) {
            header.show(log, copying())
            header.show(log.copy(status = state), copying())
            assertEquals(View.GONE, b.transferPanel.visibility)
            assertTrue(b.transferSpeed.text.isEmpty())
            assertTrue(b.currentFileName.text.isEmpty())
        }
        val stopped = log.copy(status = SyncLogStatus.CANCELLED).committed(context)
        assertTrue(stopped.contains("已提交 2 KiB（2048 字节）"))
        assertTrue(stopped.contains("计划传输 6 KiB"))
    }

    @Test fun largeTextFitsNarrowHeadersAndAnIncompleteTransferDoesNotAnnounceEveryTick() = withHeader(2f) { context, b, header ->
        val transfer = copying().let { it.copy(frame = it.frame.copy(fileName = "相册备份".repeat(30) + ".jpg")) }
        header.show(log, transfer)
        val width = (280 * context.resources.displayMetrics.density).roundToInt()
        b.root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        b.root.layout(0, 0, width, b.root.measuredHeight)
        for (text in listOf(b.overallTitle, b.overallPercent, b.overallBytes, b.currentFileBytes, b.transferSpeed, b.transferPhase)) {
            assertTrue(text.measuredWidth > 0)
            assertTrue(text.measuredHeight > 0)
            val layout = requireNotNull(text.layout)
            assertEquals(text.text.length, layout.getLineEnd(layout.lineCount - 1))
            assertEquals(0, layout.getEllipsisCount(layout.lineCount - 1))
        }
        assertTrue(b.currentFileName.text.endsWith(".jpg"))
        assertEquals(View.ACCESSIBILITY_LIVE_REGION_POLITE, b.transferPhase.accessibilityLiveRegion)
        for (metric in listOf(b.overallPercent, b.overallBytes, b.currentFileBytes, b.transferSpeed)) {
            assertEquals(View.ACCESSIBILITY_LIVE_REGION_NONE, metric.accessibilityLiveRegion)
        }
    }

    private fun withHeader(fontScale: Float = 1f, test: (Context, HistoryDetailHeaderBinding, SyncProgressHeader) -> Unit) {
        val runner = InstrumentationRegistry.getInstrumentation()
        var result: Result<Unit>? = null
        runner.runOnMainSync {
            result = runCatching {
                val base = runner.targetContext
                val config = Configuration(base.resources.configuration).apply {
                    setLocale(Locale.SIMPLIFIED_CHINESE)
                    this.fontScale = fontScale
                }
                val context = ContextThemeWrapper(base.createConfigurationContext(config), R.style.Theme_SambaSyncTool)
                val binding = HistoryDetailHeaderBinding.inflate(LayoutInflater.from(context))
                test(context, binding, SyncProgressHeader(binding))
            }
        }
        requireNotNull(result).getOrThrow()
    }
}
