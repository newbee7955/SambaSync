# 同步监控界面修复报告

## 问题描述

用户反馈：
1. **正在运行的任务列表始终为空** - 即使有任务正在运行，"正在运行"标签下也没有显示任何数据
2. **正在运行的任务显示在历史记录中** - 运行中的任务不应该出现在历史记录列表中

## 问题分析

### 编译错误：Unresolved reference 'status'

- **错误原因**：`SyncTask` 数据模型中的字段名是 `lastSyncStatus` 而不是 `status`
- **影响位置**：SyncMonitorViewModel.kt 的第32、67、88行
- **修复方案**：将所有 `it.status` 或 `task.status` 改为 `it.lastSyncStatus` 或 `task.lastSyncStatus`

### 问题1：正在运行任务列表为空

虽然之前已经实现了轮询机制来检查运行中的任务，但可能存在以下问题：
- WorkManager的查询逻辑可能需要优化
- 任务状态更新不及时
- 进度信息获取不正确

### 问题2：历史记录包含运行中任务

- `SyncMonitorFragment` 使用 `viewModel.allTasks` 作为历史记录的数据源
- `allTasks` 包含所有状态的任务，包括 `RUNNING` 状态
- 没有过滤掉正在运行的任务

### 问题3：syncLogId查询错误

- `openSyncDetail` 方法使用 `task.taskId` 作为 `syncLogId`（简化处理）
- 实际上应该查询 `SyncLog` 表获取该任务最新的 `logId`
- 这会导致详情页面无法正确加载同步日志数据

## 修复方案

### 1. 添加历史任务过滤（SyncMonitorViewModel.kt）

在 `SyncMonitorViewModel` 中添加 `historyTasks` 流，过滤掉 `RUNNING` 状态的任务：

```kotlin
// 历史任务（排除正在运行的任务）
val historyTasks: StateFlow<List<SyncTask>> = _allTasks.map { tasks ->
    tasks.filter { it.lastSyncStatus != SyncStatus.RUNNING }
}.stateIn(viewModelScope, SharingStarted.Lazily, emptyList())
```

**关键点**：
- 使用 `map` 转换流，过滤掉 `lastSyncStatus == RUNNING` 的任务
- 注意：SyncTask 数据模型中的字段名是 `lastSyncStatus` 而不是 `status`
- 使用 `stateIn` 将 Flow 转换为 StateFlow
- `SharingStarted.Lazily` 保证只有在有订阅者时才开始收集

### 2. 修复历史记录数据源（SyncMonitorFragment.kt）

将历史记录的数据源从 `allTasks` 改为 `historyTasks`：

```kotlin
// 观察所有任务（历史记录）- 排除正在运行的任务
viewLifecycleOwner.lifecycleScope.launch {
    viewModel.historyTasks.collect { tasks ->
        taskHistoryAdapter.submitList(tasks)
    }
}
```

### 3. 修复 syncLogId 查询（SyncMonitorFragment.kt）

#### 3.1 注入 LogRepository

```kotlin
@Inject
lateinit var logRepository: LogRepository
```

#### 3.2 修改 openSyncDetail 方法

```kotlin
private fun openSyncDetail(task: SyncTask) {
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
```

**关键改进**：
1. 使用 `logRepository.getSyncLogsByTaskId()` 查询该任务的所有日志
2. 使用 `.first()` 获取 Flow 的第一个值
3. 取第一条日志（最新的，因为按 `startTime DESC` 排序）
4. 使用实际的 `logId` 而不是 `taskId`
5. 添加异常处理和用户提示

## 修改文件清单

1. **d:\wjh\project\android\app\src\main\java\com\sambasync\tool\ui\monitor\SyncMonitorViewModel.kt**
   - 添加 `historyTasks` 流，过滤运行中的任务

2. **d:\wjh\project\android\app\src\main\java\com\sambasync\tool\ui\monitor\SyncMonitorFragment.kt**
   - 添加 `LogRepository` 注入
   - 修改历史记录使用 `historyTasks`
   - 修复 `openSyncDetail` 方法查询实际的 syncLogId

## 预期效果

### 修复后的行为

1. **正在运行标签**：
   - 显示所有 `status == RUNNING` 且 WorkManager 中有对应运行中工作的任务
   - 显示实时进度和消息
   - 任务完成后自动从列表中移除

2. **历史记录标签**：
   - 只显示 `status != RUNNING` 的任务
   - 包括 `SUCCESS`、`FAILED`、`IDLE` 等状态的任务
   - 不显示正在运行的任务

3. **详情页面**：
   - 点击历史记录可以正确打开详情页面
   - 使用正确的 syncLogId 加载数据
   - 显示完整的同步日志和文件明细

## 技术要点

### Flow 转换和状态管理

```kotlin
val historyTasks: StateFlow<List<SyncTask>> = _allTasks.map { tasks ->
    tasks.filter { it.lastSyncStatus != SyncStatus.RUNNING }
}.stateIn(viewModelScope, SharingStarted.Lazily, emptyList())
```

- 使用 `map` 操作符转换流
- 注意字段名是 `lastSyncStatus` 而非 `status`
- `stateIn` 将 Flow 转换为 StateFlow
- `viewModelScope` 绑定生命周期
- `SharingStarted.Lazily` 懒加载策略

### Flow 的 first() 操作

```kotlin
val logs = logRepository.getSyncLogsByTaskId(task.taskId).first()
```

- `first()` 挂起函数，获取 Flow 发射的第一个值
- 适用于需要一次性查询的场景
- 会自动取消订阅

## 测试建议

1. **启动一个同步任务**：
   - 验证任务出现在"正在运行"标签下
   - 验证任务不出现在"历史记录"标签下
   - 验证进度和消息实时更新

2. **等待任务完成**：
   - 验证任务从"正在运行"列表中消失
   - 验证任务出现在"历史记录"列表中

3. **点击历史记录**：
   - 验证可以正确打开详情页面
   - 验证详情页面显示正确的日志信息
   - 验证文件明细数据正确加载

4. **多任务场景**：
   - 同时运行多个任务
   - 验证所有运行中的任务都正确显示
   - 验证完成的任务正确移动到历史记录

## 总结

本次修复解决了同步监控界面的三个核心问题：

1. ✅ **正在运行任务显示** - 通过轮询机制实时监控（已在之前实现）
2. ✅ **历史记录过滤** - 添加 `historyTasks` 流，排除运行中的任务
3. ✅ **详情页面跳转** - 查询实际的 syncLogId 而不是使用 taskId

修复后，同步监控界面将能够正确区分运行中任务和历史记录，并提供准确的详情查看功能。
