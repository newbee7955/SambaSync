package com.sambasync.tool.ui.monitor

import android.os.Bundle
import android.view.View
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.addTextChangedListener
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.tabs.TabLayout
import com.sambasync.tool.databinding.ActivitySyncDetailBinding
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch

/**
 * 同步文件明细查看页面
 */
@AndroidEntryPoint
class SyncDetailActivity : AppCompatActivity() {
    
    private lateinit var binding: ActivitySyncDetailBinding
    private val viewModel: SyncDetailViewModel by viewModels()
    private lateinit var adapter: SyncFileDetailAdapter
    
    companion object {
        const val EXTRA_SYNC_LOG_ID = "sync_log_id"
        const val EXTRA_TASK_NAME = "task_name"
    }
    
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySyncDetailBinding.inflate(layoutInflater)
        setContentView(binding.root)
        
        // 获取参数
        val syncLogId = intent.getStringExtra(EXTRA_SYNC_LOG_ID)
        val taskName = intent.getStringExtra(EXTRA_TASK_NAME)
        
        if (syncLogId == null) {
            finish()
            return
        }
        
        setupToolbar(taskName)
        setupRecyclerView()
        setupTabs()
        setupSearch()
        setupSummaryToggle()
        observeData()
        
        // 设置同步日志ID
        viewModel.setSyncLogId(syncLogId)
    }
    
    private fun setupToolbar(taskName: String?) {
        setSupportActionBar(binding.toolbar)
        supportActionBar?.apply {
            setDisplayHomeAsUpEnabled(true)
            setDisplayShowHomeEnabled(true)
            title = taskName ?: "同步明细"
        }
        
        binding.toolbar.setNavigationOnClickListener {
            finish()
        }
    }
    
    private fun setupRecyclerView() {
        adapter = SyncFileDetailAdapter()
        binding.recyclerView.apply {
            layoutManager = LinearLayoutManager(this@SyncDetailActivity)
            adapter = this@SyncDetailActivity.adapter
        }
    }
    
    private fun setupTabs() {
        binding.tabLayout.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab?) {
                val filterType = when (tab?.position) {
                    0 -> SyncDetailViewModel.FilterType.ALL
                    1 -> SyncDetailViewModel.FilterType.UPLOAD
                    2 -> SyncDetailViewModel.FilterType.DOWNLOAD
                    3 -> SyncDetailViewModel.FilterType.FAILED
                    else -> SyncDetailViewModel.FilterType.ALL
                }
                viewModel.setFilterType(filterType)
            }
            
            override fun onTabUnselected(tab: TabLayout.Tab?) {}
            override fun onTabReselected(tab: TabLayout.Tab?) {}
        })
    }
    
    private fun setupSearch() {
        binding.etSearch.addTextChangedListener { text ->
            viewModel.setSearchKeyword(text?.toString() ?: "")
        }
    }

    private fun setupSummaryToggle() {
        binding.layoutSummaryHeader.setOnClickListener {
            val isExpanded = binding.tvSummary.visibility == View.VISIBLE
            if (isExpanded) {
                binding.tvSummary.visibility = View.GONE
                binding.ivSummaryArrow.animate().rotation(180f).setDuration(200).start()
            } else {
                binding.tvSummary.visibility = View.VISIBLE
                binding.ivSummaryArrow.animate().rotation(270f).setDuration(200).start()
            }
        }
    }
    
    private fun observeData() {
        // 观察统计信息
        lifecycleScope.launch {
            viewModel.statistics.collect { statistics ->
                updateStatistics(statistics)
            }
        }
        
        // 观察日志详情
        lifecycleScope.launch {
            viewModel.syncLog.collect { log ->
                if (log?.detailMessage != null && log.detailMessage.isNotBlank()) {
                    binding.layoutSummaryHeader.visibility = View.VISIBLE
                    binding.tvSummary.text = log.detailMessage
                    // 默认折叠
                    binding.tvSummary.visibility = View.GONE
                    binding.ivSummaryArrow.rotation = 180f
                } else {
                    binding.layoutSummaryHeader.visibility = View.GONE
                    binding.tvSummary.visibility = View.GONE
                }
            }
        }
        
        // 观察文件列表
        lifecycleScope.launch {
            viewModel.fileDetails.collect { details ->
                adapter.submitList(details)
                
                // 显示/隐藏空状态
                if (details.isEmpty()) {
                    binding.recyclerView.visibility = View.GONE
                    binding.tvEmpty.visibility = View.VISIBLE
                } else {
                    binding.recyclerView.visibility = View.VISIBLE
                    binding.tvEmpty.visibility = View.GONE
                }
            }
        }
    }
    
    private fun updateStatistics(statistics: com.sambasync.tool.data.local.dao.SyncFileDetailStatistics?) {
        if (statistics == null) {
            return
        }
        
        binding.apply {
            // 总文件数
            tvTotalFiles.text = statistics.totalFiles.toString()
            
            // 成功文件数
            val successFiles = statistics.uploadedFiles + statistics.downloadedFiles
            tvSuccessFiles.text = successFiles.toString()
            
            // 失败文件数
            tvFailedFiles.text = statistics.failedFiles.toString()
            
            // 传输数据量
            tvTransferredData.text = formatFileSize(statistics.transferredBytes)
        }
    }
    
    /**
     * 格式化文件大小
     */
    private fun formatFileSize(bytes: Long): String {
        return when {
            bytes < 1024 -> "$bytes B"
            bytes < 1024 * 1024 -> String.format("%.2f KB", bytes / 1024.0)
            bytes < 1024 * 1024 * 1024 -> String.format("%.2f MB", bytes / (1024.0 * 1024))
            else -> String.format("%.2f GB", bytes / (1024.0 * 1024 * 1024))
        }
    }
}
