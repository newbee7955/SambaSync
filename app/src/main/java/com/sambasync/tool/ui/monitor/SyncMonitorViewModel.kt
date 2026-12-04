package com.sambasync.tool.ui.monitor

import androidx.lifecycle.ViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.sambasync.tool.data.local.dao.HistoryCounts
import com.sambasync.tool.data.local.dao.HistoryRun
import com.sambasync.tool.data.repository.LogRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.*
import javax.inject.Inject

@HiltViewModel
class SyncMonitorViewModel @Inject constructor(logs: LogRepository, private val handle: SavedStateHandle) : ViewModel() {
    private val attentionOnly = handle.getStateFlow("attentionOnly", false)
    private val requested = handle.getStateFlow("historyPage", 0)
    internal val history = combine(attentionOnly, requested, logs.observeHistoryCounts().distinctUntilChanged()) { attention, page, counts ->
        val size = if (attention) counts.attention else counts.total
        HistoryWindow(attention, page.coerceIn(0, (size - 1).coerceAtLeast(0) / HISTORY_PAGE_SIZE), counts)
    }.distinctUntilChanged().flatMapLatest { window ->
        logs.observeHistoryPage(window.attention, HISTORY_PAGE_SIZE, window.index * HISTORY_PAGE_SIZE)
            .map { HistoryPage(window, it) }
    }.distinctUntilChanged().shareIn(viewModelScope, SharingStarted.WhileSubscribed(5000), replay = 1)

    fun filter(attention: Boolean) {
        if (attentionOnly.value != attention) {
            page(0)
            handle["attentionOnly"] = attention
        }
    }
    fun page(index: Int) { handle["historyPage"] = index.coerceAtLeast(0) }
}

internal data class HistoryWindow(val attention: Boolean, val index: Int, val counts: HistoryCounts) {
    val size get() = if (attention) counts.attention else counts.total
}
internal data class HistoryPage(val window: HistoryWindow, val rows: List<HistoryRun>)
