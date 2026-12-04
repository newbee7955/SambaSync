package com.sambasync.tool.ui.monitor

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.text.format.Formatter
import android.widget.TextView
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.ConcatAdapter
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.sambasync.tool.R
import com.sambasync.tool.core.sync.LiveSyncProgress
import com.sambasync.tool.data.model.RunFile
import com.sambasync.tool.data.model.SyncDirection
import com.sambasync.tool.data.model.SyncFileDetail
import com.sambasync.tool.data.model.SyncLog
import com.sambasync.tool.data.model.SyncLogStatus
import com.sambasync.tool.data.model.SyncTask
import com.sambasync.tool.databinding.ActivitySyncDetailBinding
import com.sambasync.tool.databinding.HistoryDetailHeaderBinding
import com.sambasync.tool.databinding.HistoryDetailFooterBinding
import com.sambasync.tool.ui.common.formatWhen
import com.sambasync.tool.ui.common.line
import com.sambasync.tool.ui.common.showPlanItem
import com.sambasync.tool.ui.tasks.TaskDetailActivity
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch

@AndroidEntryPoint
class SyncDetailActivity : AppCompatActivity() {
    private lateinit var b: ActivitySyncDetailBinding
    private lateinit var h: HistoryDetailHeaderBinding
    private lateinit var progressHeader: SyncProgressHeader
    private lateinit var f: HistoryDetailFooterBinding
    private val fileAdapter = HistoryFileAdapter(::openRow)
    private val model: SyncDetailViewModel by viewModels()
    private var log: SyncLog? = null
    private var task: SyncTask? = null
    private var review = 0
    private var total = 0
    private var busy = false
    private var loaded = false
    private var openingReview = false
    private var liveProgress: LiveSyncProgress? = null
    private var waiting: String? = null
    private var currentPage: DetailFilePage? = null
    private var scrollToPage: Int? = null
    private var routeKey: Triple<Long, String, String>? = null
    private var shownTimes: RunTimes? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent.getStringExtra(EXTRA_SYNC_LOG_ID).isNullOrBlank()) {
            finish()
            return
        }
        b = ActivitySyncDetailBinding.inflate(layoutInflater)
        setContentView(b.root)
        b.files.layoutManager = LinearLayoutManager(this)
        h = HistoryDetailHeaderBinding.inflate(layoutInflater, b.files, false)
        progressHeader = SyncProgressHeader(h)
        f = HistoryDetailFooterBinding.inflate(layoutInflater, b.files, false)
        fileAdapter.stateRestorationPolicy = RecyclerView.Adapter.StateRestorationPolicy.PREVENT_WHEN_EMPTY
        // Progress changes should preserve scroll position and accessibility focus on the current row.
        b.files.itemAnimator = null
        b.files.adapter = ConcatAdapter(HistorySection(h.root), fileAdapter, HistorySection(f.root))

        b.toolbar.setNavigationOnClickListener { finish() }
        ViewCompat.setAccessibilityHeading(h.title, true)
        ViewCompat.setAccessibilityHeading(h.filesHeading, true)
        ViewCompat.setAccessibilityHeading(f.infoHeading, true)

        h.retry.setOnClickListener { model.act { model.child.value = model.coordinator.retryFailed(model.id) } }
        h.reviewShortcut.setOnClickListener { openNextReview() }
        h.resume.setOnClickListener { model.act { model.coordinator.resume(model.id) } }
        h.cancel.setOnClickListener { confirmCancellation() }
        h.task.setOnClickListener {
            task?.let { startActivity(TaskDetailActivity.intent(this, it.taskId)) }
        }
        h.parent.setOnClickListener { log?.parentRunId?.let { startActivity(intent(this, it)) } }
        f.pager.root.isVisible = false
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    combine(model.log, model.task, model.reviewCount, model.busy, model.count) { run, owner, count, working, files ->
                        log = run
                        task = owner?.takeIf { it.taskId.isNotBlank() && it.taskId == run?.taskId }
                        review = count
                        busy = working
                        total = files
                        loaded = true
                    }.collect { header() }
                }
                launch { model.files.collect(::showPage) }
                launch {
                    model.message.collect {
                        h.feedback.text = it
                        h.feedback.isVisible = it.isNotBlank()
                    }
                }
                launch {
                    model.liveProgress.collect { sample ->
                        val presenceChanged = (liveProgress == null) != (sample == null)
                        liveProgress = sample
                        progressHeader.show(log, sample)
                        if (presenceChanged) log?.let(::showPhase)
                    }
                }
                launch { model.waiting.collect { waiting = it; header() } }
                launch {
                    model.child.filterNotNull().collect { id ->
                        model.child.value = null
                        startActivity(intent(this@SyncDetailActivity, id))
                    }
                }
            }
        }
    }

    override fun onStop() {
        super.onStop()
        liveProgress = null
        if (::progressHeader.isInitialized) progressHeader.show(log, null)
    }

    private fun header() {
        if (!loaded) return
        val run = log
        val present = run != null
        listOf(h.state, h.summaryDivider, h.counts, h.transferred, h.filesSectionHeading, f.times, f.infoHeading)
            .forEach { it.isVisible = present }
        if (run == null) {
            h.title.setText(R.string.history_not_found)
            progressHeader.show(null, null)
            listOf(h.route, h.phase, h.task, h.ownerRemoved, h.parent, h.retry, h.reviewShortcut, h.resume, h.cancel, f.pager.root, h.emptyFiles)
                .forEach { it.isVisible = false }
            return
        }
        h.emptyFiles.isVisible = currentPage?.count == 0
        h.title.showText(run.taskName)
        h.state.showRunStatus(run.status)
        val route = Triple(run.startTime, run.userAlias, run.syncDirection)
        if (route != routeKey) {
            routeKey = route
            h.route.text = listOfNotNull(run.routeLabel().takeIf { it.isNotBlank() }, formatWhen(run.startTime)).joinToString(" · ")
        }
        h.route.isVisible = true
        showPhase(run)
        h.counts.showText(run.counts(this))
        h.transferred.showText(run.committed(this))
        progressHeader.show(run, liveProgress)
        val times = RunTimes(run.startTime, run.endTime, task != null, task?.lastAttemptAt, task?.lastSuccessfulSyncAt)
        if (shownTimes != times) {
            shownTimes = times
            f.times.text = buildString {
                append("本次开始  ${formatWhen(times.start)}")
                times.end?.let { append("\n本次结束  ${formatWhen(it)}") }
                if (times.hasTask) append("\n上次尝试  ${formatWhen(times.attempt)}\n上次成功  ${formatWhen(times.success)}")
            }
        }
        val canReview = run.status == SyncLogStatus.WAITING && task?.isEnabled == true
        h.reviewShortcut.isVisible = canReview && review > 0
        h.reviewShortcut.isEnabled = !busy && !openingReview
        h.reviewShortcut.showText(getString(R.string.history_review, review))
        h.resume.isVisible = canReview
        h.resume.isEnabled = !busy && review == 0
        h.retry.isVisible = (run.status == SyncLogStatus.FAILED || run.status == SyncLogStatus.PARTIAL_SUCCESS)
            && run.failedFiles > 0 && total > 0 && task?.isEnabled == true
        h.retry.isEnabled = !busy
        h.cancel.isVisible = (run.status.active || run.status == SyncLogStatus.WAITING) && task != null
        h.cancel.isEnabled = !busy
        h.task.isVisible = task != null
        h.ownerRemoved.isVisible = task == null
        h.parent.isVisible = run.parentRunId != null
    }

    private fun showPhase(run: SyncLog) {
        val phase = listOfNotNull(
            waiting?.takeIf { run.status == SyncLogStatus.STARTED },
            run.detailMessage?.takeIf { it.isNotBlank() && (run.status != SyncLogStatus.RUNNING || liveProgress == null) },
            run.errorMessage?.takeIf { it.isNotBlank() }
        ).distinct().joinToString("\n")
        h.phase.showText(phase)
        h.phase.isVisible = phase.isNotBlank()
    }

    private fun confirmCancellation() {
        val run = log ?: return
        MaterialAlertDialogBuilder(this)
            .setTitle("取消本次运行？")
            .setMessage("已经提交的文件保留，尚未提交的操作将停止。")
            .setNegativeButton("保留运行", null)
            .setPositiveButton("取消本次运行") { _, _ ->
                model.act {
                    if (!model.coordinator.cancelRun(run.logId)) model.message.value = "本次运行已结束。"
                }
            }.show()
    }

    private fun openNextReview() {
        if (busy || openingReview) return
        val displayed = currentPage
        openingReview = true
        h.reviewShortcut.isEnabled = false
        lifecycleScope.launch {
            try {
                val match = displayed?.let { page ->
                    page.firstReview?.let { path -> model.file(path)?.takeIf { it.state == "REVIEW" } }
                        ?.let { page.index to it }
                } ?: model.firstReview()
                if (match != null && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) && log?.status == SyncLogStatus.WAITING && task?.isEnabled == true) {
                    if (match.first != currentPage?.index) navigateToPage(match.first)
                    openFile(match.second)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                model.message.value = error.localizedMessage ?: "暂时无法读取待选择文件"
            } finally {
                openingReview = false
                header()
            }
        }
    }

    private fun navigateToPage(page: Int) {
        scrollToPage = page
        model.page(page)
    }

    private fun showPage(data: DetailFilePage) {
        val lastPage = (data.count - 1).coerceAtLeast(0) / HISTORY_PAGE_SIZE
        if (data.index > lastPage) {
            navigateToPage(lastPage)
            return
        }
        currentPage = data
        h.emptyFiles.showText(getString(if (data.noChanges) R.string.history_no_changes else R.string.history_no_files))
        h.emptyFiles.isVisible = log != null && data.count == 0
        h.fileCount.showText(getString(R.string.history_file_count, data.count))
        f.pager.show(data.index, data.count, ::navigateToPage)
        fileAdapter.submitList(data.rows) {
            if (scrollToPage == data.index) {
                scrollToPage = null
                (b.files.layoutManager as LinearLayoutManager).scrollToPositionWithOffset(if (data.rows.isEmpty()) 0 else 1, 0)
            }
        }
    }

    private fun openRow(row: HistoryFileRow) {
        row.historic?.let { showHistoricFile(it); return }
        lifecycleScope.launch {
            try {
                val file = model.file(row.path)
                if (!lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return@launch
                if (file == null) model.message.value = "找不到这项文件记录" else openFile(file)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                model.message.value = error.localizedMessage ?: "暂时无法读取文件明细"
            }
        }
    }

    private fun openFile(file: RunFile) {
        val run = log ?: return
        val item = file.line()
        val direction = SyncDirection.values().firstOrNull { it.name == run.syncDirection } ?: SyncDirection.BIDIRECTIONAL
        val editable = run.status == SyncLogStatus.WAITING && task?.isEnabled == true && file.state == "REVIEW" && !busy
        showPlanItem(this, item,
            item.localRoot ?: task?.localFolderPath ?: "手机目录",
            run.userAlias + " " + (item.remoteRoot ?: task?.remoteFolderPath.orEmpty()),
            direction, editable
        ) { action -> model.act { model.coordinator.decide(model.id, file.relativePath, action) } }
    }

    private fun showHistoricFile(file: SyncFileDetail) {
        val details = buildString {
            val row = file.historyRow()
            append("${row.status.label} · ${row.action}")
            append("\n\n文件大小  ${Formatter.formatFileSize(this@SyncDetailActivity, file.fileSize)}（${file.fileSize} 字节）")
            append("\n开始  ${formatWhen(file.startTime)}")
            file.endTime?.let { append("\n结束  ${formatWhen(it)}") }
            file.errorMessage?.takeIf { it.isNotBlank() }?.let { append("\n\n$it") }
        }
        MaterialAlertDialogBuilder(this).setTitle(file.relativePath).setMessage(details).setPositiveButton("关闭", null).show()
    }

    companion object {
        const val EXTRA_SYNC_LOG_ID = "sync_log_id"
        const val EXTRA_TASK_NAME = "task_name"
        fun intent(context: Context, id: String) = Intent(context, SyncDetailActivity::class.java).putExtra(EXTRA_SYNC_LOG_ID, id)
    }
}

private data class RunTimes(val start: Long, val end: Long?, val hasTask: Boolean, val attempt: Long?, val success: Long?)

private fun TextView.showText(value: String) {
    if (text.toString() != value) text = value
}
