# 后台上传功能使用指南

## 🎯 快速开始

### 1. 基本使用

#### 添加单个上传任务
```kotlin
// 在Activity或Fragment中
@Inject
lateinit var uploadQueueManager: UploadQueueManager

// 添加上传任务
lifecycleScope.launch {
    try {
        val taskId = uploadQueueManager.addToQueue(
            localFilePath = "/storage/emulated/0/DCIM/photo.jpg",
            remoteFilePath = "smb://192.168.1.100/share/photos/photo.jpg",
            userId = currentUser.userId
        )
        Toast.makeText(context, "已添加到上传队列", Toast.LENGTH_SHORT).show()
    } catch (e: Exception) {
        Toast.makeText(context, "添加失败: ${e.message}", Toast.LENGTH_SHORT).show()
    }
}
```

#### 批量上传文件
```kotlin
lifecycleScope.launch {
    val filesToUpload = listOf(
        "/storage/emulated/0/DCIM/photo1.jpg" to "smb://server/share/photo1.jpg",
        "/storage/emulated/0/DCIM/photo2.jpg" to "smb://server/share/photo2.jpg",
        "/storage/emulated/0/DCIM/photo3.jpg" to "smb://server/share/photo3.jpg"
    )
    
    val taskIds = uploadQueueManager.addMultipleToQueue(
        filePaths = filesToUpload,
        userId = currentUser.userId
    )
    
    Toast.makeText(context, "已添加 ${taskIds.size} 个上传任务", Toast.LENGTH_SHORT).show()
}
```

---

### 2. 任务管理

#### 暂停上传
```kotlin
lifecycleScope.launch {
    uploadQueueManager.pauseUpload(taskId)
    Toast.makeText(context, "上传已暂停", Toast.LENGTH_SHORT).show()
}
```

#### 恢复上传（断点续传）
```kotlin
lifecycleScope.launch {
    uploadQueueManager.resumeUpload(taskId)
    Toast.makeText(context, "正在恢复上传...", Toast.LENGTH_SHORT).show()
}
```

#### 取消上传
```kotlin
lifecycleScope.launch {
    uploadQueueManager.cancelUpload(taskId)
    Toast.makeText(context, "上传已取消", Toast.LENGTH_SHORT).show()
}
```

#### 重试失败的上传
```kotlin
lifecycleScope.launch {
    uploadQueueManager.retryUpload(taskId)
    Toast.makeText(context, "正在重试上传...", Toast.LENGTH_SHORT).show()
}
```

---

### 3. 查询上传状态

#### 获取所有上传任务
```kotlin
uploadQueueManager.getAllUploadTasks()
    .flowWithLifecycle(lifecycle, Lifecycle.State.STARTED)
    .collect { tasks ->
        // tasks 是所有上传任务的列表
        adapter.submitList(tasks)
    }
```

#### 获取指定状态的任务
```kotlin
// 获取正在上传的任务
uploadQueueManager.getUploadTasksByStatus(UploadStatus.UPLOADING)
    .collect { uploadingTasks ->
        // 更新UI
    }

// 获取失败的任务
uploadQueueManager.getUploadTasksByStatus(UploadStatus.FAILED)
    .collect { failedTasks ->
        // 显示失败列表
    }
```

#### 获取任务统计
```kotlin
uploadQueueManager.getTaskStatistics()
    .collect { statistics ->
        // statistics.pendingCount - 等待中
        // statistics.uploadingCount - 上传中
        // statistics.successCount - 成功
        // statistics.failedCount - 失败
        
        updateStatisticsUI(statistics)
    }
```

---

### 4. 监听上传进度

#### 单个任务进度
```kotlin
uploadQueueManager.getUploadTask(taskId)?.let { task ->
    val progress = (task.transferredBytes * 100 / task.fileSize).toInt()
    val speedText = "${task.uploadSpeed?.let { it / 1024 }} KB/s"
    
    progressBar.progress = progress
    textViewProgress.text = "$progress%"
    textViewSpeed.text = speedText
}
```

#### 在RecyclerView中显示
```kotlin
class UploadTaskAdapter : ListAdapter<UploadTask, UploadTaskViewHolder>(DiffCallback) {
    
    override fun onBindViewHolder(holder: UploadTaskViewHolder, position: Int) {
        val task = getItem(position)
        
        holder.bind(task)
    }
    
    inner class UploadTaskViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        fun bind(task: UploadTask) {
            itemView.textViewFileName.text = task.fileName
            itemView.textViewStatus.text = getStatusText(task.status)
            
            val progress = if (task.fileSize > 0) {
                (task.transferredBytes * 100 / task.fileSize).toInt()
            } else {
                0
            }
            
            itemView.progressBar.progress = progress
            itemView.textViewProgress.text = "$progress%"
            
            // 文件大小
            itemView.textViewSize.text = formatFileSize(task.fileSize)
            
            // 按钮
            itemView.buttonPause.setOnClickListener {
                onTaskPause(task.taskId)
            }
            
            itemView.buttonCancel.setOnClickListener {
                onTaskCancel(task.taskId)
            }
        }
    }
}
```

---

### 5. 完整示例

#### 在ViewModel中使用
```kotlin
@HiltViewModel
class UploadViewModel @Inject constructor(
    private val uploadQueueManager: UploadQueueManager
) : ViewModel() {
    
    // 所有上传任务
    val uploadTasks = uploadQueueManager.getAllUploadTasks()
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())
    
    // 任务统计
    val taskStatistics = uploadQueueManager.getTaskStatistics()
        .stateIn(viewModelScope, SharingStarted.Lazily, null)
    
    // 添加上传任务
    fun addUploadTask(localPath: String, remotePath: String, userId: String) {
        viewModelScope.launch {
            try {
                val taskId = uploadQueueManager.addToQueue(localPath, remotePath, userId)
                _message.value = "已添加到上传队列"
            } catch (e: Exception) {
                _error.value = "添加失败: ${e.message}"
            }
        }
    }
    
    // 暂停上传
    fun pauseUpload(taskId: String) {
        viewModelScope.launch {
            uploadQueueManager.pauseUpload(taskId)
        }
    }
    
    // 恢复上传
    fun resumeUpload(taskId: String) {
        viewModelScope.launch {
            uploadQueueManager.resumeUpload(taskId)
        }
    }
    
    // 取消上传
    fun cancelUpload(taskId: String) {
        viewModelScope.launch {
            uploadQueueManager.cancelUpload(taskId)
        }
    }
}
```

---

## 🔍 功能特性

### ✅ 已实现功能

1. **后台上传**
   - 退出应用后继续上传
   - 前台服务确保不被杀死
   - 实时进度通知

2. **断点续传**
   - 自动记录传输位置
   - 失败后可恢复
   - 节省时间和流量

3. **任务管理**
   - 暂停/恢复上传
   - 取消上传
   - 自动重试（最多3次）

4. **批量上传**
   - 支持多文件上传
   - 队列管理

5. **进度监控**
   - 实时进度更新
   - 上传速度显示
   - 任务状态管理

---

## ⚠️ 注意事项

### 1. 权限
确保应用有以下权限：
- `INTERNET` - 网络访问
- `ACCESS_NETWORK_STATE` - 网络状态
- `FOREGROUND_SERVICE` - 前台服务
- `FOREGROUND_SERVICE_DATA_SYNC` - 数据同步前台服务
- `POST_NOTIFICATIONS` - 显示通知（Android 13+）

### 2. 文件路径
- 本地路径：使用绝对路径，如 `/storage/emulated/0/DCIM/photo.jpg`
- 远程路径：使用SMB路径，如 `smb://server/share/photo.jpg`

### 3. 网络状态
- 建议在WiFi环境下上传大文件
- 移动网络上传可能产生流量费用

### 4. 错误处理
```kotlin
lifecycleScope.launch {
    try {
        uploadQueueManager.addToQueue(...)
    } catch (e: IllegalArgumentException) {
        // 文件不存在或无法读取
        showError("文件错误: ${e.message}")
    } catch (e: Exception) {
        // 其他错误
        showError("上传失败: ${e.message}")
    }
}
```

---

## 📊 性能建议

### 1. 并发控制
WorkManager会自动控制并发数量，无需手动管理。

### 2. 大文件上传
- 文件大小无限制
- 自动支持断点续传
- 建议在充电时上传超大文件

### 3. 电量优化
- 系统会自动优化后台任务
- 可在设置中配置上传条件（如仅在充电时）

---

## 🐛 故障排查

### 问题1: 上传任务一直显示"等待中"
**原因**: 可能网络条件不满足
**解决**: 检查网络连接，确保设备联网

### 问题2: 上传失败后无法恢复
**原因**: 任务状态可能被意外修改
**解决**: 
```kotlin
// 手动重试
uploadQueueManager.retryUpload(taskId)
```

### 问题3: 退出应用后上传中断
**原因**: 前台服务未正确启动
**解决**: 确保应用有 `FOREGROUND_SERVICE` 和 `FOREGROUND_SERVICE_DATA_SYNC` 权限

---

## 📖 相关文档

- [后台任务优化方案](./BACKGROUND_OPTIMIZATION_PLAN.md)
- [后台任务实施报告](./BACKGROUND_OPTIMIZATION_IMPLEMENTATION_REPORT.md)

---

**版本**: v1.0  
**更新时间**: 2026-03-13
