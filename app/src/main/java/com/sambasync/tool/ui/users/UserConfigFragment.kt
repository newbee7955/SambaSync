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
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.sambasync.tool.R
import com.sambasync.tool.data.model.SambaUser
import com.sambasync.tool.databinding.DialogUserEditBinding
import com.sambasync.tool.databinding.FragmentUserConfigBinding
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.util.*

/**
 * 用户配置Fragment
 * 显示Samba用户列表，支持添加/编辑/删除/连接测试
 */
@AndroidEntryPoint
class UserConfigFragment : Fragment() {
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
            onTestClick = { user -> viewModel.testConnection(user) },
            onEditClick = { user -> showEditUserDialog(user) },
            onDeleteClick = { user -> showDeleteConfirmDialog(user) },
            onEnabledChanged = { user, enabled -> 
                viewModel.toggleUserEnabled(user.userId, enabled)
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
        val dialogBinding = DialogUserEditBinding.inflate(layoutInflater)
        
        // 如果是编辑模式，填充数据
        user?.let {
            dialogBinding.etUserAlias.setText(it.userAlias)
            dialogBinding.etServerAddress.setText(it.serverAddress)
            dialogBinding.etPort.setText(it.serverPort.toString())
            dialogBinding.switchAnonymous.isChecked = it.isAnonymous
            dialogBinding.etLoginAccount.setText(it.loginAccount)
            // 密码不显示
            dialogBinding.etDefaultSharePath.setText(it.defaultSharePath)
        }
        
        // 监听匿名访问开关
        dialogBinding.switchAnonymous.setOnCheckedChangeListener { _, isChecked ->
            dialogBinding.tilLoginAccount.isEnabled = !isChecked
            dialogBinding.tilPassword.isEnabled = !isChecked
        }
        
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setView(dialogBinding.root)
            .create()
        
        dialogBinding.btnCancel.setOnClickListener {
            dialog.dismiss()
        }
        
        dialogBinding.btnSave.setOnClickListener {
            val alias = dialogBinding.etUserAlias.text.toString().trim()
            val address = dialogBinding.etServerAddress.text.toString().trim()
            val port = dialogBinding.etPort.text.toString().toIntOrNull() ?: 445
            val isAnonymous = dialogBinding.switchAnonymous.isChecked
            val account = dialogBinding.etLoginAccount.text.toString().trim()
            val password = dialogBinding.etPassword.text.toString()
            val sharePath = dialogBinding.etDefaultSharePath.text.toString().trim()
            
            // 验证必填字段
            if (alias.isEmpty()) {
                Toast.makeText(requireContext(), "请输入用户别名", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (address.isEmpty()) {
                Toast.makeText(requireContext(), "请输入服务器地址", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (!isAnonymous && account.isEmpty()) {
                Toast.makeText(requireContext(), "请输入登录账号", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            
            val sambaUser = SambaUser(
                userId = user?.userId ?: UUID.randomUUID().toString(),
                userAlias = alias,
                serverAddress = address,
                serverPort = port,
                loginAccount = if (isAnonymous) null else account,
                passwordKey = user?.passwordKey, // 保留原密钥，密码单独传递
                isAnonymous = isAnonymous,
                defaultSharePath = sharePath,
                isEnabled = user?.isEnabled ?: true,
                lastTestTime = user?.lastTestTime,
                lastTestResult = user?.lastTestResult,
                createTime = user?.createTime ?: System.currentTimeMillis(),
                updateTime = System.currentTimeMillis()
            )
            
            // 密码单独传递，如果为空表示不修改密码
            val newPassword = if (password.isNotEmpty()) password else null
            
            if (user == null) {
                viewModel.addUser(sambaUser, newPassword)
            } else {
                viewModel.updateUser(sambaUser, newPassword)
            }
            
            dialog.dismiss()
        }
        
        dialog.show()
    }
    
    private fun showDeleteConfirmDialog(user: SambaUser) {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("删除用户")
            .setMessage(getString(R.string.user_delete_confirm))
            .setPositiveButton("删除") { _, _ ->
                viewModel.deleteUser(user)
            }
            .setNegativeButton("取消", null)
            .show()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
