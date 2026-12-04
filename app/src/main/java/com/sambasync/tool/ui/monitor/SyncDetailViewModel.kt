package com.sambasync.tool.ui.monitor

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.asFlow
import androidx.work.WorkManager
import com.sambasync.tool.worker.liveSyncProgress
import com.sambasync.tool.ui.common.RunConditions
import com.sambasync.tool.core.sync.RunCoordinator
import com.sambasync.tool.data.local.dao.RunFileListRow
import com.sambasync.tool.data.model.*
import com.sambasync.tool.data.repository.*
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject

@HiltViewModel
class SyncDetailViewModel @Inject constructor(
    val coordinator: RunCoordinator, logs: LogRepository, tasks: SyncTaskRepository,
    history: SyncFileDetailRepository, work: WorkManager, conditions: RunConditions, private val handle: SavedStateHandle
) : ViewModel() {
    val id = requireNotNull(handle.get<String>(SyncDetailActivity.EXTRA_SYNC_LOG_ID))
    private val sharing = SharingStarted.WhileSubscribed(5000)
    val log = logs.observeSyncLog(id).distinctUntilChanged().shareIn(viewModelScope, sharing, replay = 1)
    val task = log.map { it?.taskId }.distinctUntilChanged().flatMapLatest { owner ->
        owner?.let { tasks.observeTask(it) } ?: flowOf(null)
    }.distinctUntilChanged().shareIn(viewModelScope, sharing, replay = 1)
    val reviewCount = log.map { it?.status == SyncLogStatus.WAITING }.distinctUntilChanged().flatMapLatest { waiting ->
        if (waiting) coordinator.observeReviewCount(id).distinctUntilChanged() else flowOf(0)
    }
    val waiting = combine(log, task, conditions.device) { run, t, device -> conditions.waiting(run, t, device) }.distinctUntilChanged()
    // A retry can have old WorkInfo entries for this run. Follow the current Room claim only.
    private val progressOwner = log.map { it?.status == SyncLogStatus.RUNNING }.distinctUntilChanged().flatMapLatest { running ->
        if (!running) flowOf(null) else coordinator.observeActiveRun(id).map { active ->
            if (active?.phase != "RUNNING") null else active.owner?.let { owner ->
                runCatching { UUID.fromString(owner) }.getOrNull()?.let { it to active.generation }
            }
        }
    }.distinctUntilChanged()
    val liveProgress = progressOwner.flatMapLatest { owner ->
        if (owner == null) flowOf(null) else work.getWorkInfoByIdLiveData(owner.first).asFlow()
            .map { it?.liveSyncProgress(id, owner.second) }.onStart { emit(null) }
    }.distinctUntilChanged()
    private val index = handle.getStateFlow("page", 0)
    // Current writers commit totalFiles with the plan. Imported logs can mix the old and new formats.
    val count = log.map { run -> if (run == null) 0 else run.totalFiles.takeIf { run.triggerSource != null } }
        .distinctUntilChanged().flatMapLatest { stored ->
            if (stored != null) flowOf(stored) else coordinator.observePlanCount(id)
        }.distinctUntilChanged().shareIn(viewModelScope, sharing, replay = 1)
    private val legacy = combine(log.map { it != null && it.triggerSource == null }.distinctUntilChanged(), count) { old, n ->
        old && n == 0
    }.distinctUntilChanged()
    private val rawPage = combine(index, legacy) { i, old -> i to old }.flatMapLatest { (i, old) ->
        val offset = i * HISTORY_PAGE_SIZE
        if (old) combine(history.observeDetailCount(id).distinctUntilChanged(), history.observeDetailPage(id, HISTORY_PAGE_SIZE, offset)) { n, rows ->
            RawFilePage(i, n, historic = rows)
        } else combine(count, coordinator.observeFileListPage(id, HISTORY_PAGE_SIZE, offset)) { n, rows ->
            RawFilePage(i, n, planned = rows)
        }
    }.distinctUntilChanged()
    // Byte progress and counters change far more often than file labels or page boundaries.
    private val style = log.map { run ->
        run?.let { FileStyle(it.status, SyncDirection.values().firstOrNull { d -> d.name == it.syncDirection } ?: SyncDirection.BIDIRECTIONAL,
            it.status == SyncLogStatus.SUCCESS && it.totalFiles == 0) }
    }.distinctUntilChanged()
    internal val files = combine(rawPage, style) { p, display ->
        if (display == null) DetailFilePage(0, 0, emptyList(), null, false) else DetailFilePage(
            p.index, p.count,
            if (p.historic.isNotEmpty()) p.historic.map { it.historyRow() }
            else p.planned.map { it.historyRow(display.status, display.direction) },
            p.planned.firstOrNull { it.state == "REVIEW" }?.relativePath, display.noChanges
        )
    }.distinctUntilChanged().flowOn(Dispatchers.Default).shareIn(viewModelScope, sharing, replay = 1)
    val busy = MutableStateFlow(false)
    val message = MutableStateFlow("")
    val child = MutableStateFlow<String?>(null)
    fun page(index: Int) { handle["page"] = index.coerceAtLeast(0) }

    suspend fun file(path: String) = coordinator.file(id, path)
    suspend fun firstReview(): Pair<Int, RunFile>? =
        coordinator.firstReview(id)?.let { it.position / HISTORY_PAGE_SIZE to it.file }

    fun act(action: suspend () -> Unit) {
        if (busy.value) return
        busy.value = true
        message.value = ""
        viewModelScope.launch {
            try { action() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { message.value = e.localizedMessage ?: "操作尚未完成，请重新检查本次活动。" }
            finally { busy.value = false }
        }
    }
}

private data class RawFilePage(val index: Int, val count: Int, val planned: List<RunFileListRow> = emptyList(),
                               val historic: List<SyncFileDetail> = emptyList())
private data class FileStyle(val status: SyncLogStatus, val direction: SyncDirection, val noChanges: Boolean)
internal data class DetailFilePage(val index: Int, val count: Int, val rows: List<HistoryFileRow>,
                                   val firstReview: String?, val noChanges: Boolean)
