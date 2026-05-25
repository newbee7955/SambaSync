# 后台任务优化方案

## 一、现状分析

### 1.1 项目概况
- **项目名称**: SambaSyncTool
- **主要功能**: Samba/SMB 文件同步工具
- **技术栈**: Kotlin, WorkManager, Hilt, Room, Coroutines

### 1.2 现有问题

#### 问题1: SyncWorker 未使用前台服务 ❌
**文件**: `app/src/main/java/com/sambasync/tool/worker/SyncWorker.kt`

**现象**:
```kotlin
// 第252-259行：有创建前台通知的方法，但从未调用
private fun createForegroundInfo(...): ForegroundInfo {
    val notification = notificationHelper.createSyncProgressNotification(...)
    return ForegroundInfo(NotificationHelper.NOTIFICATION_ID_SYNC, notification)
}

// doWork() 方法中没有调用 setForeground()
```

**影响**:
- 退出应用后，同步任务可能被系统杀死
- 在后台运行时不稳定，特别是在国产ROM上
- 用户无法看到同步进度

#### 问题2: 缺少前台服务权限 ❌
**文件**: `app/src/main/AndroidManifest.xml`

**缺失权限**:
```xml
<!-- 缺少以下权限 -->
<uses-permission android:name="android.permission.FOREGROUND_SERVICE" />
<uses-permission android:name="android.permission.FOREGROUND_SERVICE_DATA_SYNC" />
```

**影响**:
- Android 9+ 运行前台服务会崩溃
- Android 14+ 必须声明前台服务类型

#### 问题3: 文件上传没有独立的后台机制 ❌
**现状**:
- 文件上传是同步任务的一部分
- 通过 `FileTransferService.uploadFile()` 实现
- 没有独立的上传Worker
- 没有上传队列管理
- 没有上传任务的数据库持久化

**影响**:
- 用户无法单独上传某个文件
- 退出应用后上传中断，无法恢复
- 无法查看上传历史和状态

#### 问题4: 断点续传状态未持久化 ⚠️
**现状**:
- `FileTransferService` 支持断点续传（通过 `resumeFromByte` 参数）
- 但续传位置没有保存到数据库
- 任务失败后无法自动恢复

**影响**:
- 大文件上传失败后需要从头开始
- 浪费流量和时间

---

## 二、优化方案

### 2.1 优化目标

✅ **目标1**: 同步任务支持后台运行，退出应用不中断
✅ **目标2**: 文件上传支持后台运行，退出应用不中断
✅ **目标3**: 支持断点续传，失败后可恢复
✅ **目标4**: 提供任务管理和监控界面

### 2.2 技术方案

#### 方案A: 修复 SyncWorker 的前台服务支持

**修改文件**: `SyncWorker.kt`

**实现步骤**:
1. 在 `doWork()` 开始时调用 `setForeground()`
2. 在进度更新时更新前台通知
3. 添加异常处理，确保前台服务正确启动

**代码示例**:
```kotlin
override suspend fun doWork(): Result {
    val taskId = inputData.getString(KEY_TASK_ID) ?: return Result.failure()
    
    try {
        // 获取任务配置
        val task = syncTaskRepository.getTaskById(taskId) ?: return Result.failure()
        
        // ✅ 设置为前台服务
        setForeground(createForegroundInfo(task.taskName, 0, "准备同步..."))
        
        // 执行同步...
        syncEngine.executeSync(task)
            .collect { progress ->
                // ✅ 更新前台通知
                if (progress.progress % 5 == 0) {
                    setForeground(createForegroundInfo(
                        task.taskName, 
                        progress.progress, 
                        progress.message
                    ))
                }
            }
        
        return Result.success()
    } catch (e: Exception) {
        return Result.failure()
    }
}
```

#### 方案B: 添加前台服务权限

**修改文件**: `AndroidManifest.xml`

**添加权限**:
```xml
<!-- 前台服务权限 -->
<uses-permission android:name="android.permission.FOREGROUND_SERVICE" />

<!-- Android 14+ 前台服务类型权限 -->
<uses-permission android:name="android.permission.FOREGROUND_SERVICE_DATA_SYNC" />

<!-- 可选：特殊应用权限 -->
<uses-permission android:name="android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS" />
```

#### 方案C: 创建独立的文件上传Worker

**新建文件**: `UploadWorker.kt`

**功能特性**:
- 独立的后台上传任务
- 支持前台服务（显示通知）
- 支持断点续传
- 任务持久化到数据库
- 上传队列管理

**数据模型**: 新建 `UploadTask` 表

```kotlin
@Entity(tableName = "upload_tasks")
data class UploadTask(
    @PrimaryKey val taskId: String,
    val localFilePath: String,
    val remotePath: String,
    val userId: String,
    val fileName: String,
    val fileSize: Long,
    val transferredBytes: Long = 0,
    val status: UploadStatus,
    val createTime: Long,
    val startTime: Long? = null,
    val endTime: Long? = null,
    val errorMessage: String? = null
)

enum class UploadStatus {
    PENDING,      // 等待中
    UPLOADING,    // 上传中
    PAUSED,       // 已暂停
    SUCCESS,      // 成功
    FAILED,       // 失败
    CANCELLED     // 已取消
}
```

**Worker 实现**:
```kotlin
@HiltWorker
class UploadWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val fileTransferService: FileTransferService,
    private val uploadTaskRepository: UploadTaskRepository,
    private val sambaConnectionPool: SambaConnectionPool,
    private val notificationHelper: NotificationHelper
) : CoroutineWorker(context, params) {
    
    override suspend fun doWork(): Result {
        val taskId = inputData.getString(KEY_TASK_ID) ?: return Result.failure()
        
        // 获取上传任务
        val uploadTask = uploadTaskRepository.getTaskById(taskId) 
            ?: return Result.failure()
        
        // 设置前台服务
        setForeground(createForegroundInfo(uploadTask.fileName, 0))
        
        // 获取Samba连接
        val user = sambaUserRepository.getUserById(uploadTask.userId)
        val context = sambaConnectionPool.getConnection(user)
        
        try {
            // 更新任务状态
            uploadTaskRepository.updateStatus(taskId, UploadStatus.UPLOADING)
            
            // 执行上传（支持断点续传）
            val localFile = File(uploadTask.localFilePath)
            fileTransferService.uploadFile(
                context = context,
                localFile = localFile,
                remotePath = uploadTask.remotePath,
                resumeFromByte = uploadTask.transferredBytes
            ).collect { transferredBytes ->
                // 更新进度
                uploadTaskRepository.updateProgress(taskId, transferredBytes)
                
                // 更新前台通知
                val progress = (transferredBytes * 100 / uploadTask.fileSize).toInt()
                setForeground(createForegroundInfo(uploadTask.fileName, progress))
            }
            
            // 上传成功
            uploadTaskRepository.updateStatus(taskId, UploadStatus.SUCCESS)
            return Result.success()
            
        } catch (e: Exception) {
            uploadTaskRepository.updateStatus(taskId, UploadStatus.FAILED, e.message)
            return Result.failure()
        }
    }
}
```

#### 方案D: 创建上传队列管理器

**新建文件**: `UploadQueueManager.kt`

**功能**:
- 管理上传任务队列
- 支持添加、暂停、恢复、取消上传
- 支持并发上传控制
- 支持失败重试

**实现**:
```kotlin
@Singleton
class UploadQueueManager @Inject constructor(
    private val workManager: WorkManager,
    private val uploadTaskRepository: UploadTaskRepository
) {
    // 最大并发上传数
    private val maxConcurrentUploads = 3
    
    /**
     * 添加上传任务到队列
     */
    suspend fun addToQueue(
        localFilePath: String,
        remotePath: String,
        userId: String
    ): String {
        // 创建上传任务记录
        val taskId = UUID.randomUUID().toString()
        val uploadTask = UploadTask(
            taskId = taskId,
            localFilePath = localFilePath,
            remotePath = remotePath,
            userId = userId,
            fileName = File(localFilePath).name,
            fileSize = File(localFilePath).length(),
            status = UploadStatus.PENDING,
            createTime = System.currentTimeMillis()
        )
        
        uploadTaskRepository.insert(uploadTask)
        
        // 创建WorkManager任务
        val workRequest = OneTimeWorkRequestBuilder<UploadWorker>()
            .setInputData(workDataOf(UploadWorker.KEY_TASK_ID to taskId))
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            )
            .addTag("upload_$taskId")
            .build()
        
        workManager.enqueue(workRequest)
        
        return taskId
    }
    
    /**
     * 暂停上传
     */
    suspend fun pauseUpload(taskId: String) {
        workManager.cancelUniqueWork("upload_$taskId")
        uploadTaskRepository.updateStatus(taskId, UploadStatus.PAUSED)
    }
    
    /**
     * 恢复上传（断点续传）
     */
    suspend fun resumeUpload(taskId: String) {
        val task = uploadTaskRepository.getTaskById(taskId) ?: return
        
        if (task.status != UploadStatus.PAUSED && task.status != UploadStatus.FAILED) {
            return
        }
        
        uploadTaskRepository.updateStatus(taskId, UploadStatus.PENDING)
        
        // 重新创建WorkManager任务
        val workRequest = OneTimeWorkRequestBuilder<UploadWorker>()
            .setInputData(workDataOf(UploadWorker.KEY_TASK_ID to taskId))
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            )
            .addTag("upload_$taskId")
            .build()
        
        workManager.enqueue(workRequest)
    }
    
    /**
     * 取消上传
     */
    suspend fun cancelUpload(taskId: String) {
        workManager.cancelUniqueWork("upload_$taskId")
        uploadTaskRepository.updateStatus(taskId, UploadStatus.CANCELLED)
    }
}
```

#### 方案E: 完善数据库结构

**修改文件**: `AppDatabase.kt`

**新增表**:
```kotlin
// 上传任务表
@Entity(tableName = "upload_tasks")
data class UploadTask(...)

// 上传任务DAO
@Dao
interface UploadTaskDao {
    @Insert
    suspend fun insert(task: UploadTask)
    
    @Update
    suspend fun update(task: UploadTask)
    
    @Query("SELECT * FROM upload_tasks WHERE taskId = :taskId")
    suspend fun getById(taskId: String): UploadTask?
    
    @Query("SELECT * FROM upload_tasks WHERE status = :status ORDER BY createTime DESC")
    fun getByStatus(status: UploadStatus): Flow<List<UploadTask>>
    
    @Query("SELECT * FROM upload_tasks ORDER BY createTime DESC")
    fun getAll(): Flow<List<UploadTask>>
    
    @Query("UPDATE upload_tasks SET transferredBytes = :bytes WHERE taskId = :taskId")
    suspend fun updateProgress(taskId: String, bytes: Long)
    
    @Query("UPDATE upload_tasks SET status = :status, errorMessage = :error WHERE taskId = :taskId")
    suspend fun updateStatus(taskId: String, status: UploadStatus, error: String? = null)
}
```

---

## 三、实施步骤

### 阶段一：修复现有问题（高优先级）

#### 步骤1: 添加前台服务权限
- [ ] 修改 `AndroidManifest.xml`
- [ ] 添加必要的权限声明

#### 步骤2: 修复 SyncWorker
- [ ] 在 `doWork()` 开始时调用 `setForeground()`
- [ ] 在进度更新时更新前台通知
- [ ] 测试同步任务的后台运行

### 阶段二：实现独立的上传功能（中优先级）

#### 步骤3: 创建数据模型和DAO
- [ ] 创建 `UploadTask` 数据模型
- [ ] 创建 `UploadTaskDao`
- [ ] 更新 `AppDatabase`

#### 步骤4: 创建 UploadWorker
- [ ] 实现 `UploadWorker.kt`
- [ ] 添加前台服务支持
- [ ] 实现断点续传

#### 步骤5: 创建上传管理器
- [ ] 实现 `UploadQueueManager`
- [ ] 实现上传队列管理
- [ ] 实现暂停、恢复、取消功能

#### 步骤6: 创建Repository
- [ ] 实现 `UploadTaskRepository`
- [ ] 封装数据库操作

### 阶段三：UI支持（低优先级）

#### 步骤7: 创建上传管理界面
- [ ] 创建上传列表界面
- [ ] 显示上传进度
- [ ] 支持暂停、恢复、取消操作

#### 步骤8: 集成到主界面
- [ ] 在文件浏览器中添加上传按钮
- [ ] 支持多文件上传
- [ ] 显示上传状态

---

## 四、注意事项

### 4.1 Android版本兼容性

| Android版本 | 要求 |
|------------|------|
| Android 9+ | 需要声明 FOREGROUND_SERVICE 权限 |
| Android 10+ | 需要声明前台服务类型 |
| Android 11+ | 需要申请后台位置权限（如果需要） |
| Android 12+ | 需要声明前台服务类型 |
| Android 13+ | 需要申请 POST_NOTIFICATIONS 权限 |
| Android 14+ | 需要声明 FOREGROUND_SERVICE_DATA_SYNC 权限 |

### 4.2 厂商ROM适配

**小米MIUI**:
- 需要申请自启动权限
- 需要在电池优化中添加白名单

**华为EMUI**:
- 需要申请后台运行权限
- 需要在受保护应用中添加

**OPPO/VIVO**:
- 需要申请后台高耗电提示忽略权限

### 4.3 性能优化

**并发控制**:
- 限制同时上传的任务数量（建议3个）
- 使用 WorkManager 的约束条件控制并发

**内存优化**:
- 使用流式传输，避免一次性加载大文件到内存
- 及时释放资源

**电量优化**:
- 在充电时优先执行大文件同步
- 提供电量优化选项

### 4.4 用户体验

**通知设计**:
- 显示当前上传/同步的文件名
- 显示进度百分比
- 显示传输速度
- 提供暂停/取消按钮

**错误处理**:
- 网络错误自动重试（最多3次）
- 显示详细的错误信息
- 提供重试按钮

---

## 五、测试计划

### 5.1 功能测试

- [ ] 同步任务在前台可以正常运行
- [ ] 同步任务在后台可以正常运行
- [ ] 切换应用后同步任务继续执行
- [ ] 退出应用后同步任务继续执行
- [ ] 上传任务可以添加到队列
- [ ] 上传任务可以暂停和恢复
- [ ] 上传任务可以取消
- [ ] 断点续传功能正常
- [ ] 前台通知显示正常
- [ ] 进度更新正常

### 5.2 兼容性测试

- [ ] Android 8.0 测试
- [ ] Android 10 测试
- [ ] Android 12 测试
- [ ] Android 14 测试
- [ ] 小米手机测试
- [ ] 华为手机测试
- [ ] OPPO/VIVO测试

### 5.3 压力测试

- [ ] 上传大文件（>1GB）
- [ ] 同时上传多个文件
- [ ] 网络断开重连测试
- [ ] 低电量测试

---

## 六、预期效果

### 6.1 同步任务优化效果

✅ 退出应用后同步任务继续执行，不会中断
✅ 前台通知显示同步进度
✅ 提高同步任务的可靠性

### 6.2 上传功能优化效果

✅ 支持独立的后台上传
✅ 退出应用后上传继续执行
✅ 支持断点续传
✅ 支持暂停、恢复、取消
✅ 提供上传队列管理
✅ 提供上传历史查询

### 6.3 用户体验提升

✅ 用户可以放心切换应用或退出
✅ 大文件上传失败后可以恢复
✅ 实时查看上传进度
✅ 更好的错误提示和恢复机制

---

## 七、参考资源

### 7.1 Android官方文档

- [WorkManager指南](https://developer.android.com/topic/libraries/architecture/workmanager)
- [前台服务](https://developer.android.com/guide/components/foreground-services)
- [Android 14行为变更](https://developer.android.com/about/versions/14/behavior-changes-14)

### 7.2 相关文件

- `app/src/main/java/com/sambasync/tool/worker/SyncWorker.kt`
- `app/src/main/java/com/sambasync/tool/core/sync/SyncEngine.kt`
- `app/src/main/java/com/sambasync/tool/core/samba/FileTransferService.kt`
- `app/src/main/AndroidManifest.xml`

---

**文档版本**: v1.0  
**创建日期**: 2026-03-13  
**作者**: AI Assistant
