package com.sambasync.tool.ui.upload

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.tabs.TabLayout
import com.sambasync.tool.databinding.FragmentUploadQueueBinding
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch

/**
 * 上传队列管理 Fragment
 */
@AndroidEntryPoint
class UploadQueueFragment : Fragment() {

    private var _binding: FragmentUploadQueueBinding? = null
    private val binding get() = _binding!!
    private val viewModel: UploadQueueViewModel by viewModels()

    private lateinit var uploadTaskAdapter: UploadTaskAdapter

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentUploadQueueBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        setupViews()
        observeViewModel()
    }

    private fun setupViews() {
        // 设置适配器
        uploadTaskAdapter = UploadTaskAdapter(
            onPauseClick = { taskId -> viewModel.pauseTask(taskId) },
            onResumeClick = { taskId -> viewModel.resumeTask(taskId) },
            onCancelClick = { taskId -> viewModel.cancelTask(taskId) },
            onRetryClick = { taskId -> viewModel.retryTask(taskId) },
            onDeleteClick = { taskId -> viewModel.deleteTask(taskId) }
        )

        binding.recyclerView.apply {
            layoutManager = LinearLayoutManager(requireContext())
            adapter = uploadTaskAdapter
        }

        // 标签页切换
        binding.tabLayout.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) {
                viewModel.setTab(tab.position)
            }
            override fun onTabUnselected(tab: TabLayout.Tab) {}
            override fun onTabReselected(tab: TabLayout.Tab) {}
        })

        // 清除已完成按钮
        binding.btnClearCompleted.setOnClickListener {
            viewModel.clearCompleted()
        }

        // 下拉刷新
        binding.swipeRefresh.setOnRefreshListener {
            viewModel.resetUiState()
            binding.swipeRefresh.isRefreshing = false
        }
    }

    private fun observeViewModel() {
        // 观察当前标签页
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.currentTab.collect { tab ->
                updateListForTab(tab)
            }
        }

        // 观察所有任务
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.allTasks.collect { tasks ->
                if (viewModel.currentTab.value == 0) {
                    uploadTaskAdapter.submitList(tasks)
                    updateEmptyView(tasks.isEmpty())
                }
            }
        }

        // 观察正在上传的任务
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.uploadingTasks.collect { tasks ->
                if (viewModel.currentTab.value == 1) {
                    uploadTaskAdapter.submitList(tasks)
                    updateEmptyView(tasks.isEmpty())
                }
            }
        }

        // 观察等待中的任务
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.pendingTasks.collect { tasks ->
                if (viewModel.currentTab.value == 2) {
                    uploadTaskAdapter.submitList(tasks)
                    updateEmptyView(tasks.isEmpty())
                }
            }
        }

        // 观察已完成的任务
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.completedTasks.collect { tasks ->
                if (viewModel.currentTab.value == 3) {
                    uploadTaskAdapter.submitList(tasks)
                    updateEmptyView(tasks.isEmpty())
                }
            }
        }

        // 观察失败的任务
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.failedTasks.collect { tasks ->
                if (viewModel.currentTab.value == 4) {
                    uploadTaskAdapter.submitList(tasks)
                    updateEmptyView(tasks.isEmpty())
                }
            }
        }

        // 观察 UI 状态
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.uiState.collect { state ->
                when (state) {
                    is UploadQueueViewModel.UiState.Success -> {
                        Toast.makeText(requireContext(), state.message, Toast.LENGTH_SHORT).show()
                        viewModel.resetUiState()
                    }
                    is UploadQueueViewModel.UiState.Error -> {
                        Toast.makeText(requireContext(), state.message, Toast.LENGTH_SHORT).show()
                        viewModel.resetUiState()
                    }
                    else -> {}
                }
            }
        }
    }

    private fun updateListForTab(tab: Int) {
        viewLifecycleOwner.lifecycleScope.launch {
            val tasks = when (tab) {
                0 -> viewModel.allTasks.value
                1 -> viewModel.uploadingTasks.value
                2 -> viewModel.pendingTasks.value
                3 -> viewModel.completedTasks.value
                4 -> viewModel.failedTasks.value
                else -> emptyList()
            }
            uploadTaskAdapter.submitList(tasks)
            updateEmptyView(tasks.isEmpty())
        }
    }

    private fun updateEmptyView(isEmpty: Boolean) {
        binding.tvEmpty.visibility = if (isEmpty) View.VISIBLE else View.GONE
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
