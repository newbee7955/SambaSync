package com.sambasync.tool.ui.tasks

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.AnimationUtils
import android.widget.PopupMenu
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.sambasync.tool.R
import com.sambasync.tool.data.model.SyncStatus
import com.sambasync.tool.data.model.SyncTask
import com.sambasync.tool.data.repository.LogRepository
import com.sambasync.tool.databinding.FragmentTaskManagementBinding
import com.sambasync.tool.ui.monitor.SyncDetailActivity
import com.sambasync.tool.worker.SyncWorker
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * 同步任务管理Fragment
 * 功能：显示任务列表、创建/编辑/删除任务、配置同步规则
 */
@AndroidEntryPoint
class TaskManagementFragment : Fragment() {

    private var _binding: FragmentTaskManagementBinding? = null
    private val binding get() = _binding!!
    
    private val viewModel: TaskViewModel by viewModels()
    private lateinit var taskAdapter: TaskAdapter

    @Inject
    lateinit var logRepository: LogRepository

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentTaskManagementBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        setupUI()
        observeData()
    }

    private fun setupUI() {
        // 设置RecyclerView
        taskAdapter = TaskAdapter(
            onItemClick = { task ->
                openSyncDetail(task)
            },
            onMenuClick = { task, view ->
                showTaskMenu(task, view)
            }
        )
        
        binding.recyclerView.apply {
            layoutManager = LinearLayoutManager(requireContext())
            adapter = taskAdapter
            layoutAnimation = AnimationUtils.loadLayoutAnimation(context, R.anim.item_animation_fall_down)
        }
        
        // 设置FAB
        binding.fabAddTask.setOnClickListener {
            // 打开创建任务Activity
            val intent = Intent(requireContext(), TaskEditActivity::class.java)
            startActivity(intent)
        }
    }

    private fun observeData() {
        // 观察任务列表
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.tasks.collect { tasks ->
                taskAdapter.submitList(tasks)
                
                // 显示/隐藏空状态
                if (tasks.isEmpty()) {
                    binding.recyclerView.visibility = View.GONE
                    binding.tvEmpty.visibility = View.VISIBLE
                } else {
                    binding.recyclerView.visibility = View.VISIBLE
                    binding.tvEmpty.visibility = View.GONE
                }
            }
        }
        
        // 观察UI状态
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.uiState.collect { state ->
                when (state) {
                    is TaskViewModel.UiState.Loading -> {
                        binding.progressBar.visibility = View.VISIBLE
                    }
                    is TaskViewModel.UiState.Success -> {
                        binding.progressBar.visibility = View.GONE
                        Toast.makeText(requireContext(), state.message, Toast.LENGTH_SHORT).show()
                        viewModel.resetUiState()
                    }
                    is TaskViewModel.UiState.Error -> {
                        binding.progressBar.visibility = View.GONE
                        Toast.makeText(requireContext(), state.message, Toast.LENGTH_SHORT).show()
                        viewModel.resetUiState()
                    }
                    is TaskViewModel.UiState.Idle -> {
                        binding.progressBar.visibility = View.GONE
                    }
                }
            }
        }
    }
    
    private fun showTaskMenu(task: SyncTask, view: View) {
        val popup = PopupMenu(requireContext(), view)
        popup.menuInflater.inflate(R.menu.menu_task_options, popup.menu)
        
        // 根据任务状态显示/隐藏按钮
        val isRunning = task.lastSyncStatus == SyncStatus.RUNNING
        popup.menu.findItem(R.id.action_run).isVisible = !isRunning
        popup.menu.findItem(R.id.action_cancel).isVisible = isRunning
        
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.action_edit -> {
                    // 编辑任务
                    val intent = Intent(requireContext(), TaskEditActivity::class.java)
                    intent.putExtra(TaskEditActivity.EXTRA_TASK_ID, task.taskId)
                    startActivity(intent)
                    true
                }
                R.id.action_delete -> {
                    // 删除任务
                    viewModel.deleteTask(task)
                    true
                }
                R.id.action_run -> {
                    // 立即运行任务
                    runTask(task)
                    true
                }
                R.id.action_cancel -> {
                    // 取消同步
                    viewModel.cancelTask(task.taskId)
                    Toast.makeText(requireContext(), "正在取消同步任务...", Toast.LENGTH_SHORT).show()
                    true
                }
                else -> false
            }
        }
        popup.show()
    }
    
    /**
     * 运行同步任务
     */
    private fun runTask(task: SyncTask) {
        try {
            // 立即更新任务状态为运行中
            viewModel.updateTaskStatus(task.taskId, SyncStatus.RUNNING)
            
            // 创建 WorkRequest
            val workRequest = OneTimeWorkRequestBuilder<SyncWorker>()
                .setInputData(
                    workDataOf(
                        SyncWorker.KEY_TASK_ID to task.taskId
                    )
                )
                .addTag("sync_task")
                .build()
            
            // 使用 enqueueUniqueWork 提交到 WorkManager
            val workName = "${SyncWorker.WORK_NAME_PREFIX}${task.taskId}"
            WorkManager.getInstance(requireContext())
                .enqueueUniqueWork(
                    workName,
                    ExistingWorkPolicy.REPLACE,
                    workRequest
                )
            
            Toast.makeText(
                requireContext(),
                "已启动同步任务: ${task.taskName}",
                Toast.LENGTH_SHORT
            ).show()
            
            android.util.Log.d("TaskManagement", "启动同步任务: taskId=${task.taskId}, workName=$workName")
            
        } catch (e: Exception) {
            android.util.Log.e("TaskManagement", "启动任务失败", e)
            // 恢复状态
            viewModel.updateTaskStatus(task.taskId, SyncStatus.FAILED)
            Toast.makeText(
                requireContext(),
                "启动失败: ${e.message}",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    /**
     * 打开任务详情页面
     */
    private fun openSyncDetail(task: SyncTask) {
        if (task.lastSyncTime == null) {
            Toast.makeText(requireContext(), "该任务还没有执行过同步", Toast.LENGTH_SHORT).show()
            return
        }

        viewLifecycleOwner.lifecycleScope.launch {
            try {
                // 查询该任务的最新同步日志
                val logs = logRepository.getSyncLogsByTaskId(task.taskId).first()
                val latestLog = logs.firstOrNull()

                if (latestLog != null) {
                    val intent = Intent(requireContext(), SyncDetailActivity::class.java).apply {
                        putExtra(SyncDetailActivity.EXTRA_SYNC_LOG_ID, latestLog.logId)
                        putExtra(SyncDetailActivity.EXTRA_TASK_NAME, task.taskName)
                    }
                    startActivity(intent)
                } else {
                    Toast.makeText(requireContext(), "未找到同步记录", Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                android.util.Log.e("TaskManagement", "打开详情失败", e)
                Toast.makeText(requireContext(), "打开详情失败: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
