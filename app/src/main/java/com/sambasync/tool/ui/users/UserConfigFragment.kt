package com.sambasync.tool.ui.users

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.first
import com.sambasync.tool.data.repository.SyncTaskRepository
import javax.inject.Inject
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.sambasync.tool.R
import com.sambasync.tool.data.model.SambaUser
import com.sambasync.tool.databinding.FragmentUserConfigBinding
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * 用户配置Fragment
 * 显示Samba用户列表，支持添加/编辑/删除/连接测试
 */
@AndroidEntryPoint
class UserConfigFragment : Fragment() {
    @Inject lateinit var tasks: SyncTaskRepository
    private var _binding: FragmentUserConfigBinding? = null
    private val binding get() = _binding!!
    private val viewModel: UserConfigViewModel by viewModels()
    
    private lateinit var userAdapter: UserConfigAdapter

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentUserConfigBinding.inflate(inflater, container, false)
        return binding.root
    }
    
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        setupUI()
        observeData()
    }
    
    private fun setupUI() {
        // 设置RecyclerView
        userAdapter = UserConfigAdapter(
            onTestClick = { user -> test(user) },
            onEditClick = { user -> showEditUserDialog(user) },
            onDeleteClick = { user -> showDeleteConfirmDialog(user) },
            onEnabledChanged = { user, enabled -> 
                if (enabled) viewModel.toggleUserEnabled(user.userId, true) else confirmAffected(user, false)
            }
        )
        
        binding.recyclerView.apply {
            layoutManager = LinearLayoutManager(requireContext())
            adapter = userAdapter
        }
        
        // 设置FAB点击事件
        binding.fabAddUser.setOnClickListener {
            showEditUserDialog(null)
        }
    }
    
    private fun observeData() {
        // 观察用户列表
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.users.collectLatest { users ->
                userAdapter.submitList(users)
                binding.tvEmpty.isVisible = users.isEmpty()
                binding.recyclerView.isVisible = users.isNotEmpty()
            }
        }
        
        // 观察UI状态
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.uiState.collectLatest { state ->
                when (state) {
                    is UserConfigViewModel.UiState.Loading -> {
                        binding.progressBar.isVisible = true
                    }
                    is UserConfigViewModel.UiState.Success -> {
                        binding.progressBar.isVisible = false
                        Toast.makeText(requireContext(), state.message, Toast.LENGTH_SHORT).show()
                        viewModel.resetUiState()
                    }
                    is UserConfigViewModel.UiState.Error -> {
                        binding.progressBar.isVisible = false
                        Toast.makeText(requireContext(), state.message, Toast.LENGTH_SHORT).show()
                        viewModel.resetUiState()
                    }
                    is UserConfigViewModel.UiState.TestSuccess -> {
                        binding.progressBar.isVisible = false
                        Toast.makeText(requireContext(), state.message, Toast.LENGTH_SHORT).show()
                        viewModel.resetUiState()
                    }
                    is UserConfigViewModel.UiState.TestFailure -> {
                        binding.progressBar.isVisible = false
                        Toast.makeText(requireContext(), state.message, Toast.LENGTH_LONG).show()
                        viewModel.resetUiState()
                    }
                    else -> {
                        binding.progressBar.isVisible = false
                    }
                }
            }
        }
    }
    
    private fun showEditUserDialog(user: SambaUser?) {
        ConnectionEditorDialog.create(user?.userId).show(childFragmentManager, "edit_connection")
    }

    private fun test(user: SambaUser) {
        MaterialAlertDialogBuilder(requireContext()).setTitle(user.userAlias)
            .setItems(arrayOf("读取共享并验证签名", "测试写入并清理临时文件")) { _, which ->
                if (which == 0) viewModel.testConnection(user, false)
                else MaterialAlertDialogBuilder(requireContext()).setTitle("测试此共享的写入能力？")
                    .setMessage("将在 ${user.serverAddress}:${user.serverPort}${user.defaultSharePath.orEmpty()} 创建应用拥有的临时文件，验证后清理。")
                    .setNegativeButton("取消", null).setPositiveButton("测试写入") { _, _ -> viewModel.testConnection(user, true) }.show()
            }.show()
    }

    private fun showDeleteConfirmDialog(user: SambaUser) = confirmAffected(user, true)

    private fun confirmAffected(user: SambaUser, remove: Boolean) {
        viewLifecycleOwner.lifecycleScope.launch {
            val linked = tasks.getTasksByUserId(user.userId).first()
            val verb = if (remove) "移除" else "停用"
            val names = if (linked.isEmpty()) "当前没有关联任务。" else linked.joinToString("\n") { it.taskName }
            MaterialAlertDialogBuilder(requireContext()).setTitle("$verb“${user.userAlias}”？")
                .setMessage("关联任务 ${linked.size} 个\n$names\n$verb 后将停止使用此连接发起新的文件操作。")
                .setNegativeButton("保留连接", null).setPositiveButton("$verb 连接") { _, _ ->
                    if (remove) viewModel.deleteUser(user) else viewModel.toggleUserEnabled(user.userId, false)
                }.show()
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
