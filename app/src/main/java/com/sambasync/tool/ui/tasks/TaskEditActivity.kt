package com.sambasync.tool.ui.tasks

import android.app.Activity
import android.app.TimePickerDialog
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.DocumentsContract
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.gson.Gson
import com.sambasync.tool.R
import com.sambasync.tool.data.model.*
import com.sambasync.tool.databinding.ActivityTaskEditBinding
import com.sambasync.tool.databinding.DialogScheduleConfigBinding
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import java.util.*
import javax.inject.Inject

/**
 * 任务创建/编辑页面
 */
@AndroidEntryPoint
class TaskEditActivity : AppCompatActivity() {
    
    private lateinit var binding: ActivityTaskEditBinding
    private val viewModel: TaskEditViewModel by viewModels()
    
    @Inject
    lateinit var gson: Gson
    
    private var editingTask: SyncTask? = null
    private var availableUsers: List<SambaUser> = emptyList()
    private var scheduleConfig: ScheduleConfig? = null
    
    companion object {
        const val EXTRA_TASK_ID = "task_id"
        const val REQUEST_CODE_REMOTE_FOLDER = 1001
    }
    
    // 本地文件夹选择器
    private val localFolderPickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri: Uri? ->
        uri?.let {
            handleLocalFolderSelected(it)
        }
    }
    
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityTaskEditBinding.inflate(layoutInflater)
        setContentView(binding.root)
        
        setupToolbar()
        setupUI()
        observeData()
        
        val taskId = intent.getStringExtra(EXTRA_TASK_ID)
        if (taskId != null) {
            viewModel.loadTask(taskId)
        } else {
            viewModel.loadUsers()
        }
    }
    
    private fun setupToolbar() {
        setSupportActionBar(binding.toolbar)
        supportActionBar?.apply {
            setDisplayHomeAsUpEnabled(true)
            setDisplayShowHomeEnabled(true)
            title = if (intent.hasExtra(EXTRA_TASK_ID)) "编辑任务" else "新建任务"
        }
        
        binding.toolbar.setNavigationOnClickListener {
            finish()
        }
    }
    
    private fun setupUI() {
        // 同步方向选择
        ArrayAdapter.createFromResource(
            this,
            R.array.sync_directions,
            android.R.layout.simple_spinner_item
        ).also { adapter ->
            adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            binding.spinnerDirection.adapter = adapter
        }
        
        // 冲突策略选择
        ArrayAdapter.createFromResource(
            this,
            R.array.conflict_strategies,
            android.R.layout.simple_spinner_item
        ).also { adapter ->
            adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            binding.spinnerConflictStrategy.adapter = adapter
        }
        
        // 文件比对策略选择
        ArrayAdapter.createFromResource(
            this,
            R.array.compare_strategies,
            android.R.layout.simple_spinner_item
        ).also { adapter ->
            adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            binding.spinnerCompareStrategy.adapter = adapter
            // 默认选择"标准比对"
            binding.spinnerCompareStrategy.setSelection(1)
        }
        
        // 触发模式选择
        ArrayAdapter.createFromResource(
            this,
            R.array.trigger_modes,
            android.R.layout.simple_spinner_item
        ).also { adapter ->
            adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            binding.spinnerTriggerMode.adapter = adapter
        }
        
        // 监听触发模式变化
        binding.spinnerTriggerMode.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                // 位置 1 是定时触发
                binding.btnScheduleConfig.visibility = if (position == 1) View.VISIBLE else View.GONE
            }
            
            override fun onNothingSelected(parent: AdapterView<*>?) {
                binding.btnScheduleConfig.visibility = View.GONE
            }
        }
        
        // 保存按钮
        binding.btnSave.setOnClickListener {
            saveTask()
        }
        
        // 选择本地文件夹
        binding.btnSelectLocalFolder.setOnClickListener {
            selectLocalFolder()
        }
        
        // 本地文件夹输入框点击
        binding.etLocalFolder.setOnClickListener {
            selectLocalFolder()
        }
        
        // 选择远程文件夹
        binding.btnSelectRemoteFolder.setOnClickListener {
            selectRemoteFolder()
        }
        
        // 远程文件夹输入框点击
        binding.etRemoteFolder.setOnClickListener {
            selectRemoteFolder()
        }
        
        // 定时配置按钮
        binding.btnScheduleConfig.setOnClickListener {
            showScheduleConfigDialog()
        }
    }
    
    private fun observeData() {
        lifecycleScope.launch {
            viewModel.users.collect { users ->
                availableUsers = users
                updateUserSpinner()
            }
        }
        
        lifecycleScope.launch {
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
            this,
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
        
        // 设置文件比对策略
        binding.spinnerCompareStrategy.setSelection(task.compareStrategy.ordinal)
        
        // 设置开关
        binding.switchDeleteSync.isChecked = task.deleteSyncEnabled
        binding.switchIncrementalSync.isChecked = task.incrementalSyncEnabled
        
        // 设置触发模式
        binding.spinnerTriggerMode.setSelection(task.triggerMode.ordinal)
        
        // 加载定时配置
        task.scheduleConfig?.let { configJson ->
            try {
                scheduleConfig = gson.fromJson(configJson, ScheduleConfig::class.java)
            } catch (e: Exception) {
                android.util.Log.e("TaskEdit", "Failed to parse schedule config", e)
            }
        }
    }
    
    private fun saveTask() {
        val taskName = binding.etTaskName.text.toString().trim()
        if (taskName.isEmpty()) {
            binding.etTaskName.error = "请输入任务名称"
            binding.etTaskName.requestFocus()
            return
        }
        
        val localFolder = binding.etLocalFolder.text.toString().trim()
        if (localFolder.isEmpty()) {
            binding.etLocalFolder.error = "请选择本地文件夹"
            binding.etLocalFolder.requestFocus()
            return
        }
        
        val remoteFolder = binding.etRemoteFolder.text.toString().trim()
        if (remoteFolder.isEmpty()) {
            binding.etRemoteFolder.error = "请选择远程文件夹"
            binding.etRemoteFolder.requestFocus()
            return
        }
        
        val userIndex = binding.spinnerUser.selectedItemPosition
        if (userIndex < 0 || userIndex >= availableUsers.size) {
            Toast.makeText(this, "请选择Samba用户", Toast.LENGTH_SHORT).show()
            return
        }
        
        val triggerMode = TriggerMode.values()[binding.spinnerTriggerMode.selectedItemPosition]
        
        // 如果是定时模式，检查是否配置了调度
        if (triggerMode == TriggerMode.SCHEDULED && scheduleConfig == null) {
            Toast.makeText(this, "请配置定时计划", Toast.LENGTH_SHORT).show()
            return
        }
        
        // 将定时配置转换为JSON
        val scheduleConfigJson = if (triggerMode == TriggerMode.SCHEDULED && scheduleConfig != null) {
            gson.toJson(scheduleConfig)
        } else {
            null
        }
        
        val task = SyncTask(
            taskId = editingTask?.taskId ?: UUID.randomUUID().toString(),
            taskName = taskName,
            associatedUserId = availableUsers[userIndex].userId,
            localFolderPath = localFolder,
            remoteFolderPath = remoteFolder,
            syncDirection = SyncDirection.values()[binding.spinnerDirection.selectedItemPosition],
            conflictStrategy = ConflictStrategy.values()[binding.spinnerConflictStrategy.selectedItemPosition],
            compareStrategy = FileCompareStrategy.values()[binding.spinnerCompareStrategy.selectedItemPosition],
            deleteSyncEnabled = binding.switchDeleteSync.isChecked,
            incrementalSyncEnabled = binding.switchIncrementalSync.isChecked,
            triggerMode = triggerMode,
            scheduleConfig = scheduleConfigJson,
            isEnabled = editingTask?.isEnabled ?: true,
            createTime = editingTask?.createTime ?: System.currentTimeMillis(),
            updateTime = System.currentTimeMillis()
        )
        
        viewModel.saveTask(task)
        Toast.makeText(this, "保存成功", Toast.LENGTH_SHORT).show()
        finish()
    }
    
    /**
     * 选择本地文件夹
     */
    private fun selectLocalFolder() {
        try {
            localFolderPickerLauncher.launch(null)
        } catch (e: Exception) {
            Toast.makeText(this, "打开文件夹选择器失败: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }
    
    /**
     * 处理本地文件夹选择结果
     */
    private fun handleLocalFolderSelected(uri: Uri) {
        try {
            // 授予持久化访问权限
            val takeFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            contentResolver.takePersistableUriPermission(uri, takeFlags)
            
            // 获取路径显示名称
            val path = getPathFromUri(uri)
            binding.etLocalFolder.setText(path)
            
        } catch (e: Exception) {
            Toast.makeText(this, "选择文件夹失败: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }
    
    /**
     * 从Uri获取可读路径
     */
    private fun getPathFromUri(uri: Uri): String {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val docUri = DocumentsContract.buildDocumentUriUsingTree(
                    uri,
                    DocumentsContract.getTreeDocumentId(uri)
                )
                val path = DocumentsContract.getDocumentId(docUri)
                    .split(":").getOrNull(1) ?: uri.toString()
                
                // 转换为绝对路径
                when {
                    path.startsWith("/") -> path
                    path.matches(Regex("^[0-9A-F]{4}-[0-9A-F]{4}$")) -> {
                        // SD卡标识，转换为路径
                        "/storage/$path"
                    }
                    else -> {
                        // 内部存储
                        "${Environment.getExternalStorageDirectory()}/$path"
                    }
                }
            } else {
                uri.path ?: uri.toString()
            }
        } catch (e: Exception) {
            uri.toString()
        }
    }
    
    /**
     * 选择远程文件夹
     */
    private fun selectRemoteFolder() {
        val userIndex = binding.spinnerUser.selectedItemPosition
        if (userIndex < 0 || userIndex >= availableUsers.size) {
            Toast.makeText(this, "请先选择Samba用户", Toast.LENGTH_SHORT).show()
            return
        }
        
        val selectedUser = availableUsers[userIndex]
        
        // 使用Intent打开文件浏览页面选择文件夹
        val intent = Intent(this, RemoteFolderPickerActivity::class.java)
        intent.putExtra("user_id", selectedUser.userId)
        intent.putExtra("user_alias", selectedUser.userAlias)
        intent.putExtra("server_address", selectedUser.serverAddress)
        intent.putExtra("server_port", selectedUser.serverPort)
        intent.putExtra("default_share_path", selectedUser.defaultSharePath ?: "")
        intent.putExtra("current_path", binding.etRemoteFolder.text.toString())
        startActivityForResult(intent, REQUEST_CODE_REMOTE_FOLDER)
    }
    
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_CODE_REMOTE_FOLDER && resultCode == Activity.RESULT_OK) {
            val selectedPath = data?.getStringExtra("selected_path")
            if (!selectedPath.isNullOrEmpty()) {
                binding.etRemoteFolder.setText(selectedPath)
            }
        }
    }
    
    /**
     * 显示定时配置对话框
     */
    private fun showScheduleConfigDialog() {
        val dialogBinding = DialogScheduleConfigBinding.inflate(layoutInflater)
        
        // 设置频率选项
        val frequencies = arrayOf("每天", "每周", "每月")
        val frequencyAdapter = ArrayAdapter(this, android.R.layout.simple_dropdown_item_1line, frequencies)
        dialogBinding.spinnerFrequency.setAdapter(frequencyAdapter)
        
        // 加载现有配置
        scheduleConfig?.let { config ->
            dialogBinding.spinnerFrequency.setText(frequencies[config.frequency.ordinal], false)
            dialogBinding.etScheduleTime.setText(config.scheduleTime)
            
            when (config.frequency) {
                ScheduleFrequency.WEEKLY -> {
                    dialogBinding.layoutWeekDays.visibility = View.VISIBLE
                    config.weekDays?.forEach { day ->
                        when (day) {
                            1 -> dialogBinding.chipMonday.isChecked = true
                            2 -> dialogBinding.chipTuesday.isChecked = true
                            3 -> dialogBinding.chipWednesday.isChecked = true
                            4 -> dialogBinding.chipThursday.isChecked = true
                            5 -> dialogBinding.chipFriday.isChecked = true
                            6 -> dialogBinding.chipSaturday.isChecked = true
                            7 -> dialogBinding.chipSunday.isChecked = true
                        }
                    }
                }
                ScheduleFrequency.MONTHLY -> {
                    dialogBinding.layoutMonthDay.visibility = View.VISIBLE
                    dialogBinding.etMonthDay.setText(config.monthDay?.toString() ?: "1")
                }
                else -> {}
            }
            
            dialogBinding.switchRequireWifi.isChecked = config.requireWiFi
            dialogBinding.switchRequireCharging.isChecked = config.requireCharging
            dialogBinding.switchRequireIdle.isChecked = config.requireIdle
        }
        
        // 监听频率变化
        dialogBinding.spinnerFrequency.setOnItemClickListener { _, _, position, _ ->
            dialogBinding.layoutWeekDays.visibility = if (position == 1) View.VISIBLE else View.GONE
            dialogBinding.layoutMonthDay.visibility = if (position == 2) View.VISIBLE else View.GONE
        }
        
        // 时间选择
        dialogBinding.etScheduleTime.setOnClickListener {
            val calendar = Calendar.getInstance()
            val hour = scheduleConfig?.scheduleTime?.split(":")?.getOrNull(0)?.toIntOrNull() ?: calendar.get(Calendar.HOUR_OF_DAY)
            val minute = scheduleConfig?.scheduleTime?.split(":")?.getOrNull(1)?.toIntOrNull() ?: calendar.get(Calendar.MINUTE)
            
            TimePickerDialog(
                this,
                { _, selectedHour, selectedMinute ->
                    dialogBinding.etScheduleTime.setText(String.format("%02d:%02d", selectedHour, selectedMinute))
                },
                hour,
                minute,
                true
            ).show()
        }
        
        // 显示对话框
        MaterialAlertDialogBuilder(this)
            .setTitle("配置定时计划")
            .setView(dialogBinding.root)
            .setPositiveButton("确定") { _, _ ->
                try {
                    val frequencyText = dialogBinding.spinnerFrequency.text.toString()
                    val frequency = when (frequencyText) {
                        "每天" -> ScheduleFrequency.DAILY
                        "每周" -> ScheduleFrequency.WEEKLY
                        "每月" -> ScheduleFrequency.MONTHLY
                        else -> ScheduleFrequency.DAILY
                    }
                    
                    val scheduleTime = dialogBinding.etScheduleTime.text.toString()
                    if (scheduleTime.isEmpty()) {
                        Toast.makeText(this, "请选择执行时间", Toast.LENGTH_SHORT).show()
                        return@setPositiveButton
                    }
                    
                    // 每周执行日期
                    val weekDays = if (frequency == ScheduleFrequency.WEEKLY) {
                        mutableListOf<Int>().apply {
                            if (dialogBinding.chipMonday.isChecked) add(1)
                            if (dialogBinding.chipTuesday.isChecked) add(2)
                            if (dialogBinding.chipWednesday.isChecked) add(3)
                            if (dialogBinding.chipThursday.isChecked) add(4)
                            if (dialogBinding.chipFriday.isChecked) add(5)
                            if (dialogBinding.chipSaturday.isChecked) add(6)
                            if (dialogBinding.chipSunday.isChecked) add(7)
                        }.takeIf { it.isNotEmpty() }
                    } else null
                    
                    // 每月执行日期
                    val monthDay = if (frequency == ScheduleFrequency.MONTHLY) {
                        dialogBinding.etMonthDay.text.toString().toIntOrNull()?.coerceIn(1, 31)
                    } else null
                    
                    scheduleConfig = ScheduleConfig(
                        frequency = frequency,
                        scheduleTime = scheduleTime,
                        weekDays = weekDays,
                        monthDay = monthDay,
                        requireWiFi = dialogBinding.switchRequireWifi.isChecked,
                        requireCharging = dialogBinding.switchRequireCharging.isChecked,
                        requireIdle = dialogBinding.switchRequireIdle.isChecked
                    )
                    
                    Toast.makeText(this, "定时配置已保存", Toast.LENGTH_SHORT).show()
                } catch (e: Exception) {
                    Toast.makeText(this, "配置失败: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }
}
