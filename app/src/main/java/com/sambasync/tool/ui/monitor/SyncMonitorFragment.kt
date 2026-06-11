package com.sambasync.tool.ui.monitor

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.AnimationUtils
import android.view.animation.LayoutAnimationController
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.sambasync.tool.R
import com.sambasync.tool.databinding.FragmentSyncMonitorBinding
import com.sambasync.tool.data.repository.LogRepository
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * 同步监控Fragment
 * 显示实时同步进度和历史记录
 */
@AndroidEntryPoint
class SyncMonitorFragment : Fragment() {
    private var _binding: FragmentSyncMonitorBinding? = null
    private val binding get() = _binding!!
    private val viewModel: SyncMonitorViewModel by viewModels()

    @Inject
    lateinit var logRepository: LogRepository

    private lateinit var runningTasksAdapter: RunningTasksAdapter
    private lateinit var taskHistoryAdapter: TaskHistoryAdapter

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentSyncMonitorBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        setupViews()
        observeViewModel()
    }

    private fun setupViews() {
        // 正在运行的任务列表
        runningTasksAdapter = RunningTasksAdapter(
            onCancelClick = { taskId ->
                viewModel.cancelTask(taskId)
                Toast.makeText(requireContext(), "正在取消同步任务...", Toast.LENGTH_SHORT).show()
            },
            onPauseClick = { taskId ->
                viewModel.pauseTask(taskId)
                Toast.makeText(requireContext(), "正在暂停同步任务...", Toast.LENGTH_SHORT).show()
            }
        )
        binding.rvRunningTasks.apply {
            layoutManager = LinearLayoutManager(requireContext())
            adapter = runningTasksAdapter
            layoutAnimation = AnimationUtils.loadLayoutAnimation(context, R.anim.item_animation_fall_down)
        }

        // 历史记录列表
        taskHistoryAdapter = TaskHistoryAdapter { task ->
            // 点击历史记录，打开详情页面
            openSyncDetail(task)
        }
        binding.rvTaskHistory.apply {
            layoutManager = LinearLayoutManager(requireContext())
            adapter = taskHistoryAdapter
            layoutAnimation = AnimationUtils.loadLayoutAnimation(context, R.anim.item_animation_fall_down)
        }

        // 刷新按钮
        binding.btnRefresh.setOnClickListener {
            viewModel.refresh()
        }

        // 下拉刷新
        binding.swipeRefresh.setOnRefreshListener {
            viewModel.refresh()
        }
    }

    private fun observeViewModel() {
        // 观察正在运行的任务
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.runningTasks.collect { tasks ->
                runningTasksAdapter.submitList(tasks)
                binding.tvNoRunningTasks.visibility =
                    if (tasks.isEmpty()) View.VISIBLE else View.GONE
            }
        }

        // 观察所有任务（历史记录）- 排除正在运行的任务
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.historyTasks.collect { tasks ->
                taskHistoryAdapter.submitList(tasks)
            }
        }

        // 观察加载状态
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.isLoading.collect { isLoading ->
                binding.swipeRefresh.isRefreshing = isLoading
            }
        }
    }
    
    /**
     * 打开同步详情页面
     */
    private fun openSyncDetail(task: com.sambasync.tool.data.model.SyncTask) {
        // 检查是否有同步记录
        if (task.lastSyncTime == null) {
            Toast.makeText(requireContext(), "该任务还没有执行过同步", Toast.LENGTH_SHORT).show()
            return
        }
        
        // 查询该任务的最新同步日志
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val logs = logRepository.getSyncLogsByTaskId(task.taskId).first()
                val latestLog = logs.firstOrNull()
                
                if (latestLog != null) {
                    val intent = Intent(requireContext(), SyncDetailActivity::class.java)
                    intent.putExtra(SyncDetailActivity.EXTRA_SYNC_LOG_ID, latestLog.logId)
                    intent.putExtra(SyncDetailActivity.EXTRA_TASK_NAME, task.taskName)
                    startActivity(intent)
                } else {
                    Toast.makeText(requireContext(), "未找到同步记录", Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                Toast.makeText(requireContext(), "加载同步记录失败: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
