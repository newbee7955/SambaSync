package com.sambasync.tool.ui.monitor

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sambasync.tool.data.local.dao.SyncFileDetailStatistics
import com.sambasync.tool.data.model.SyncFileDetail
import com.sambasync.tool.data.model.SyncFileResult
import com.sambasync.tool.data.model.SyncOperationType
import com.sambasync.tool.data.model.SyncLog
import com.sambasync.tool.data.repository.LogRepository
import com.sambasync.tool.data.repository.SyncFileDetailRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * 同步文件明细 ViewModel
 */
@HiltViewModel
class SyncDetailViewModel @Inject constructor(
    private val syncFileDetailRepository: SyncFileDetailRepository,
    private val logRepository: LogRepository
) : ViewModel() {
    
    private val _syncLogId = MutableStateFlow<String?>(null)
    
    private val _syncLog = MutableStateFlow<SyncLog?>(null)
    val syncLog: StateFlow<SyncLog?> = _syncLog.asStateFlow()
    
    private val _filterType = MutableStateFlow<FilterType>(FilterType.ALL)
    val filterType: StateFlow<FilterType> = _filterType.asStateFlow()
    
    private val _searchKeyword = MutableStateFlow("")
    val searchKeyword: StateFlow<String> = _searchKeyword.asStateFlow()
    
    private val _statistics = MutableStateFlow<SyncFileDetailStatistics?>(null)
    val statistics: StateFlow<SyncFileDetailStatistics?> = _statistics.asStateFlow()
    
    /**
     * 文件明细列表
     */
    val fileDetails: StateFlow<List<SyncFileDetail>> = combine(
        _syncLogId,
        _filterType,
        _searchKeyword
    ) { syncLogId, filterType, searchKeyword ->
        Triple(syncLogId, filterType, searchKeyword)
    }.flatMapLatest { (syncLogId, filterType, searchKeyword) ->
        if (syncLogId == null) {
            flowOf(emptyList())
        } else {
            getFilteredDetails(syncLogId, filterType, searchKeyword)
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )
    
    /**
     * 设置同步日志ID
     */
    fun setSyncLogId(syncLogId: String) {
        _syncLogId.value = syncLogId
        loadStatistics(syncLogId)
        loadSyncLog(syncLogId)
    }
    
    /**
     * 加载同步日志
     */
    private fun loadSyncLog(syncLogId: String) {
        viewModelScope.launch {
            val log = logRepository.getLogById(syncLogId)
            _syncLog.value = log
        }
    }
    
    /**
     * 设置筛选类型
     */
    fun setFilterType(filterType: FilterType) {
        _filterType.value = filterType
    }
    
    /**
     * 设置搜索关键词
     */
    fun setSearchKeyword(keyword: String) {
        _searchKeyword.value = keyword
    }
    
    /**
     * 加载统计信息
     */
    private fun loadStatistics(syncLogId: String) {
        viewModelScope.launch {
            val result = syncFileDetailRepository.getStatisticsBySyncLogId(syncLogId)
            if (result.isSuccess) {
                _statistics.value = result.getOrNull()
            }
        }
    }
    
    /**
     * 获取筛选后的文件明细
     */
    private fun getFilteredDetails(
        syncLogId: String,
        filterType: FilterType,
        searchKeyword: String
    ): Flow<List<SyncFileDetail>> {
        val baseFlow = when (filterType) {
            FilterType.ALL -> {
                if (searchKeyword.isNotEmpty()) {
                    syncFileDetailRepository.searchDetails(syncLogId, searchKeyword)
                } else {
                    syncFileDetailRepository.getDetailsBySyncLogId(syncLogId)
                }
            }
            FilterType.UPLOAD -> {
                syncFileDetailRepository.getDetailsByType(syncLogId, SyncOperationType.UPLOAD)
            }
            FilterType.DOWNLOAD -> {
                syncFileDetailRepository.getDetailsByType(syncLogId, SyncOperationType.DOWNLOAD)
            }
            FilterType.FAILED -> {
                syncFileDetailRepository.getDetailsByResult(syncLogId, SyncFileResult.FAILED)
            }
        }
        
        return if (searchKeyword.isNotEmpty() && filterType != FilterType.ALL) {
            baseFlow.map { list ->
                list.filter { it.fileName.contains(searchKeyword, ignoreCase = true) }
            }
        } else {
            baseFlow
        }
    }
    
    /**
     * 筛选类型
     */
    enum class FilterType {
        ALL,        // 全部
        UPLOAD,     // 上传
        DOWNLOAD,   // 下载
        FAILED      // 失败
    }
}
