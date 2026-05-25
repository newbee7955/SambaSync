# 编译错误修复 - Unresolved reference 'status'

## 错误信息
```
e: file:///D:/wjh/project/android/app/src/main/java/com/sambasync/tool/ui/monitor/SyncMonitorViewModel.kt:32:27 Unresolved reference 'status'.
e: file:///D:/wjh/project/android/app/src/main/java/com/sambasync/tool/ui/monitor/SyncMonitorViewModel.kt:67:38 Unresolved reference 'status'.
e: file:///D:/wjh/project/android/app/src/main/java/com/sambasync/tool/ui/monitor/SyncMonitorViewModel.kt:88:42 Unresolved reference 'status'.
```

## 问题原因

在 `SyncTask` 数据模型中，用于表示任务状态的字段名是 **`lastSyncStatus`** 而不是 `status`。

## 修复内容

修改了 `SyncMonitorViewModel.kt` 中的三处代码：

### 1. 第32行 - historyTasks 过滤条件
```kotlin
// 修改前
tasks.filter { it.status != SyncStatus.RUNNING }

// 修改后
tasks.filter { it.lastSyncStatus != SyncStatus.RUNNING }
```

### 2. 第67行 - 运行中任务过滤条件
```kotlin
// 修改前
.filter { it.status == SyncStatus.RUNNING }

// 修改后
.filter { it.lastSyncStatus == SyncStatus.RUNNING }
```

### 3. 第88行 - 任务状态检查
```kotlin
// 修改前
if (task.status == SyncStatus.RUNNING) {

// 修改后
if (task.lastSyncStatus == SyncStatus.RUNNING) {
```

## SyncTask 数据模型字段说明

查看 `SyncTask.kt` 可以看到：
- ✅ **lastSyncStatus** (SyncStatus?) - 最后同步状态
- ❌ **status** - 此字段不存在

```kotlin
@Entity(tableName = "sync_tasks")
data class SyncTask(
    // ... 其他字段
    
    /** 最后同步状态 */
    val lastSyncStatus: SyncStatus? = null,
    
    // ... 其他字段
)
```

## 修复结果

✅ 编译错误已解决，所有对任务状态的引用现在都使用正确的字段名 `lastSyncStatus`。
