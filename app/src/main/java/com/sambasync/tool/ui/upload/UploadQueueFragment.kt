package com.sambasync.tool.ui.upload

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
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
            MaterialAlertDialogBuilder(requireContext()).setTitle("清除已完成的队列记录？").setMessage("手机和 NAS 上的文件都会保留。")
                .setNegativeButton("保留记录", null).setPositiveButton("清除记录") { _, _ -> viewModel.clearCompleted() }.show()
        }

        binding.swipeRefresh.isEnabled = false
    }

    private fun observeViewModel() {
        binding.tabLayout.getTabAt(viewModel.currentTab.value)?.select()
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.visibleTasks.collect { tasks ->
                        uploadTaskAdapter.submitList(tasks)
                        updateEmptyView(tasks.isEmpty())
                        binding.btnClearCompleted.visibility = if (tasks.any { it.status == com.sambasync.tool.data.model.UploadStatus.SUCCESS }) View.VISIBLE else View.GONE
                        binding.swipeRefresh.isRefreshing = false
                    }
                }
                launch {
                    viewModel.uiState.collect { state ->
                        val message = when (state) {
                            is UploadQueueViewModel.UiState.Success -> state.message
                            is UploadQueueViewModel.UiState.Error -> state.message
                            UploadQueueViewModel.UiState.Idle -> null
                        }
                        if (message != null) {
                            Toast.makeText(requireContext(), message, Toast.LENGTH_SHORT).show()
                            viewModel.resetUiState()
                        }
                    }
                }
            }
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
