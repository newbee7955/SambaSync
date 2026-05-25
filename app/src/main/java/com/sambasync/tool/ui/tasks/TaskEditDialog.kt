package com.sambasync.tool.ui.tasks

import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.sambasync.tool.R
import com.sambasync.tool.data.model.*
import com.sambasync.tool.databinding.DialogTaskEditBinding
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import java.util.*

/**
 * 任务创建/编辑Dialog
 */
@AndroidEntryPoint
class TaskEditDialog : DialogFragment() {
    
    private var _binding: DialogTaskEditBinding? = null
    private val binding get() = _binding!!
    
    private val viewModel: TaskEditViewModel by viewModels()
    
    private var editingTask: SyncTask? = null
    private var availableUsers: List<SambaUser> = emptyList()

    // 本地文件夹选择器
    private val localFolderLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri: Uri? ->
        uri?.let {
            // 转换为绝对路径（简化处理，实际可能需要更复杂的转换）
            // 在Android 10+中，通过DocumentFile获取路径
            val path = it.path ?: ""
            binding.etLocalFolder.setText(path)
        }
    }

    // 远程文件夹选择器
    private val remoteFolderLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val path = result.data?.getStringExtra("selected_path")
            path?.let {
                binding.etRemoteFolder.setText(it)
            }
        }
    }
    
    companion object {
        private const val ARG_TASK_ID = "task_id"
        
        fun newInstance(taskId: String? = null): TaskEditDialog {
            return TaskEditDialog().apply {
                arguments = Bundle().apply {
                    taskId?.let { putString(ARG_TASK_ID, it) }
                }
            }
        }
    }
    
    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = DialogTaskEditBinding.inflate(inflater, container, false)
        return binding.root
    }
    
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        
        // 设置对话框透明背景，显示MaterialCardView
        dialog?.window?.setBackgroundDrawableResource(android.R.color.transparent)
        
        val taskId = arguments?.getString(ARG_TASK_ID)
        
        setupUI()
        observeData()
        
        if (taskId != null) {
            viewModel.loadTask(taskId)
        } else {
            viewModel.loadUsers()
        }
    }
    
    private fun setupUI() {
        // 同步方向选择
        ArrayAdapter.createFromResource(
            requireContext(),
            R.array.sync_directions,
            android.R.layout.simple_spinner_item
        ).also { adapter ->
            adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            binding.spinnerDirection.adapter = adapter
        }
        
        // 冲突策略选择
        ArrayAdapter.createFromResource(
            requireContext(),
            R.array.conflict_strategies,
            android.R.layout.simple_spinner_item
        ).also { adapter ->
            adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            binding.spinnerConflictStrategy.adapter = adapter
        }
        
        // 触发模式选择
        ArrayAdapter.createFromResource(
            requireContext(),
            R.array.trigger_modes,
            android.R.layout.simple_spinner_item
        ).also { adapter ->
            adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            binding.spinnerTriggerMode.adapter = adapter
        }
        
        // 保存按钮
        binding.btnSave.setOnClickListener {
            saveTask()
        }
        
        // 取消按钮
        binding.btnCancel.setOnClickListener {
            dismiss()
        }
        
        // 选择本地文件夹
        binding.btnSelectLocalFolder.setOnClickListener {
            localFolderLauncher.launch(null)
        }
        
        // 选择远程文件夹
        binding.btnSelectRemoteFolder.setOnClickListener {
            val userIndex = binding.spinnerUser.selectedItemPosition
            if (userIndex < 0 || userIndex >= availableUsers.size) {
                Toast.makeText(requireContext(), "请先选择Samba用户", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            
            val user = availableUsers[userIndex]
            val intent = Intent(requireContext(), RemoteFolderPickerActivity::class.java).apply {
                putExtra("user_id", user.userId)
            }
            remoteFolderLauncher.launch(intent)
        }
    }
    
    private fun observeData() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.users.collect { users ->
                availableUsers = users
                updateUserSpinner()
            }
        }
        
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.task.collect { task ->
                task?.let {
                    editingTask = it
                    fillTaskData(it)
                }
            }
        }
    }
    
    private fun updateUserSpinner() {
        val userNames = availableUsers.map { it.userAlias }
        ArrayAdapter(
            requireContext(),
            android.R.layout.simple_spinner_item,
            userNames
        ).also { adapter ->
            adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            binding.spinnerUser.adapter = adapter
        }
    }
    
    private fun fillTaskData(task: SyncTask) {
        binding.etTaskName.setText(task.taskName)
        binding.etLocalFolder.setText(task.localFolderPath)
        binding.etRemoteFolder.setText(task.remoteFolderPath)
        
        // 设置用户选择
        val userIndex = availableUsers.indexOfFirst { it.userId == task.associatedUserId }
        if (userIndex >= 0) {
            binding.spinnerUser.setSelection(userIndex)
        }
        
        // 设置同步方向
        binding.spinnerDirection.setSelection(task.syncDirection.ordinal)
        
        // 设置冲突策略
        binding.spinnerConflictStrategy.setSelection(task.conflictStrategy.ordinal)
        
        // 设置开关
        binding.switchDeleteSync.isChecked = task.deleteSyncEnabled
        binding.switchIncrementalSync.isChecked = task.incrementalSyncEnabled
        
        // 设置触发模式
        binding.spinnerTriggerMode.setSelection(task.triggerMode.ordinal)
    }
    
    private fun saveTask() {
        val taskName = binding.etTaskName.text.toString().trim()
        if (taskName.isEmpty()) {
            binding.etTaskName.error = "请输入任务名称"
            return
        }
        
        val localFolder = binding.etLocalFolder.text.toString().trim()
        if (localFolder.isEmpty()) {
            binding.etLocalFolder.error = "请选择本地文件夹"
            return
        }
        
        val remoteFolder = binding.etRemoteFolder.text.toString().trim()
        if (remoteFolder.isEmpty()) {
            binding.etRemoteFolder.error = "请选择远程文件夹"
            return
        }
        
        val userIndex = binding.spinnerUser.selectedItemPosition
        if (userIndex < 0 || userIndex >= availableUsers.size) {
            Toast.makeText(requireContext(), "请选择关联用户", Toast.LENGTH_SHORT).show()
            return
        }
        
        val task = SyncTask(
            taskId = editingTask?.taskId ?: UUID.randomUUID().toString(),
            taskName = taskName,
            associatedUserId = availableUsers[userIndex].userId,
            localFolderPath = localFolder,
            remoteFolderPath = remoteFolder,
            syncDirection = SyncDirection.values()[binding.spinnerDirection.selectedItemPosition],
            conflictStrategy = ConflictStrategy.values()[binding.spinnerConflictStrategy.selectedItemPosition],
            deleteSyncEnabled = binding.switchDeleteSync.isChecked,
            incrementalSyncEnabled = binding.switchIncrementalSync.isChecked,
            triggerMode = TriggerMode.values()[binding.spinnerTriggerMode.selectedItemPosition],
            isEnabled = editingTask?.isEnabled ?: true,
            createTime = editingTask?.createTime ?: System.currentTimeMillis(),
            updateTime = System.currentTimeMillis()
        )
        
        viewModel.saveTask(task)
        dismiss()
    }
    
    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
