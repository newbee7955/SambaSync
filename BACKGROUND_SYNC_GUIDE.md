# 后台定时同步功能说明

## ✅ 功能状态：已完整实现

您的应用**已经完全支持后台自动定时同步**，无需打开应用即可在后台执行同步任务。

## 核心实现

### 1. WorkManager 调度系统 ✅

**实现文件**：`ScheduleManager.kt`

- ✅ 使用 Android WorkManager 实现后台任务调度
- ✅ 支持周期性任务（PeriodicWorkRequest）
- ✅ 支持三种定时频率：
  - 每天（24小时间隔）
  - 每周（7天间隔）
  - 每月（30天间隔）
- ✅ 精确计算下次执行时间（initialDelay）
- ✅ 应用启动时自动加载所有已启用的定时任务

### 2. 系统级约束条件 ✅

**实现文件**：`ScheduleManager.kt` (第93-107行)

```kotlin
val constraints = Constraints.Builder().apply {
    if (scheduleConfig.requireWiFi) {
        setRequiredNetworkType(NetworkType.UNMETERED)  // 仅WiFi
    } else {
        setRequiredNetworkType(NetworkType.CONNECTED)  // 任何网络
    }
    
    if (scheduleConfig.requireCharging) {
        setRequiresCharging(true)  // 仅充电时
    }
    
    if (scheduleConfig.requireIdle) {
        setRequiresDeviceIdle(true)  // 仅设备空闲时
    }
}.build()
```

### 3. 自动初始化 ✅

**实现文件**：`SambaSyncApplication.kt`

应用启动时自动执行：
```kotlin
override fun onCreate() {
    super.onCreate()
    createNotificationChannels()
    scheduleManager.initialize()  // 加载所有定时任务
}
```

### 4. 必要权限配置 ✅

**实现文件**：`AndroidManifest.xml`

已配置以下关键权限：
- ✅ `WAKE_LOCK` - 允许唤醒设备执行任务
- ✅ `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` - 请求电池优化豁免
- ✅ `FOREGROUND_SERVICE_DATA_SYNC` - 数据同步前台服务

### 5. 后台执行Worker ✅

**实现文件**：`SyncWorker.kt`

- ✅ 使用 `@HiltWorker` 实现依赖注入
- ✅ 继承 `CoroutineWorker` 支持协程
- ✅ 自动更新任务状态（运行中/成功/失败）
- ✅ 支持进度上报
- ✅ 完整的错误处理机制

## 🆕 新增功能（本次提交）

### 6. 电池优化管理 ✅

**新增文件**：`BatteryOptimizationManager.kt`

提供以下能力：
- ✅ 检查是否已忽略电池优化
- ✅ 创建跳转到系统设置的Intent
- ✅ 提供用户友好的状态说明
- ✅ 提供针对不同厂商的使用建议

### 7. 设置页面增强 ✅

**修改文件**：
- `fragment_settings.xml` - 添加后台执行配置卡片
- `SettingsFragment.kt` - 集成电池优化管理

新增功能：
- ✅ 实时显示电池优化状态
- ✅ 一键跳转到系统设置关闭电池优化
- ✅ 查看详细的后台运行建议
- ✅ 自动适配不同Android版本

## 使用说明

### 如何设置定时同步？

1. **创建同步任务**
   - 进入"任务管理"Tab
   - 点击右下角"+"按钮创建任务
   - 配置本地目录和Samba目录

2. **配置定时规则**
   - 点击"定时配置"按钮
   - 选择触发方式：定时触发
   - 选择频率：每天/每周/每月
   - 设置执行时间（如：14:30）
   - 配置约束条件：
     - ☑ 仅WiFi网络
     - ☑ 仅充电时
     - ☑ 设备空闲时

3. **保存并启用**
   - 保存任务配置
   - 确保任务状态为"已启用"
   - 应用会自动调度该任务

### 如何确保后台可靠执行？

1. **关闭电池优化（重要！）**
   - 进入"设置"Tab
   - 查看"后台执行配置"卡片
   - 如果显示"电池优化已开启 ⚠"
   - 点击"关闭电池优化"按钮
   - 在系统设置中选择"允许"

2. **不同手机厂商的额外设置**

   **小米/红米**：
   - 设置 → 应用设置 → 应用管理 → Samba同步工具
   - 自启动管理：允许
   - 电量和性能 → 省电模式：无限制

   **华为/荣耀**：
   - 设置 → 应用 → 应用启动管理 → Samba同步工具
   - 设置为"手动管理"
   - 允许：自动启动、后台活动、二次启动

   **OPPO/一加**：
   - 设置 → 电池 → 省电模式 → Samba同步工具
   - 允许后台运行

   **vivo**：
   - 设置 → 电池 → 后台高耗电 → Samba同步工具
   - 允许后台高耗电

3. **避免使用清理软件**
   - 不要使用第三方清理软件强制关闭应用
   - 系统自带的"一键清理"也可能终止后台任务

## 工作原理

### 定时任务执行流程

```
应用启动
    ↓
ScheduleManager.initialize()
    ↓
加载所有已启用的定时任务
    ↓
为每个任务创建 PeriodicWorkRequest
    ↓
设置初始延迟时间和重复间隔
    ↓
注册到 WorkManager
    ↓
[等待执行时间到达]
    ↓
WorkManager 唤醒应用
    ↓
检查约束条件（WiFi/充电/空闲）
    ↓
约束满足？
    ├─ 是 → 执行 SyncWorker.doWork()
    │         ↓
    │     执行同步操作
    │         ↓
    │     更新任务状态
    │         ↓
    │     发送完成通知
    │
    └─ 否 → 等待下次检查（每15分钟）
```

### 系统级保障

1. **WorkManager 持久化**
   - 任务配置存储在系统数据库
   - 应用被杀死后，系统会自动恢复任务
   - 设备重启后，任务自动重新注册

2. **WakeLock 机制**
   - 执行任务时，自动获取WakeLock
   - 防止设备休眠中断同步
   - 任务完成后自动释放

3. **电池优化豁免**
   - 允许应用在Doze模式下运行
   - 确保定时任务准时执行
   - 需要用户手动授权

## 验证方法

### 如何验证定时同步是否生效？

1. **查看任务调度状态**
   ```kotlin
   // 在 Logcat 中搜索 "ScheduleManager"
   // 应该看到类似日志：
   已调度任务: 我的同步任务, 频率: DAILY, 初始延迟: 120分钟, 重复间隔: 24小时
   ```

2. **查看任务历史记录**
   - 进入"同步监控"Tab
   - 查看"历史记录"区域
   - 确认定时任务是否按时执行

3. **测试方法**
   - 设置一个较短的执行时间（如10分钟后）
   - 锁屏或切换到其他应用
   - 10分钟后查看是否收到同步通知
   - 打开应用查看历史记录

## 常见问题

### Q1: 为什么定时任务没有执行？

**可能原因**：
1. 电池优化未关闭 → 进入设置关闭
2. 约束条件未满足 → 检查WiFi/充电/空闲设置
3. 任务未启用 → 检查任务状态开关
4. 厂商后台限制 → 查看厂商特定设置

### Q2: 定时任务可以精确到秒吗？

**答案**：不可以

WorkManager 的最小重复间隔是 **15分钟**，这是Android系统的限制。
时间配置（如14:30）只是计算初始延迟，实际执行时间可能有±15分钟的误差。

这是系统为了节省电量做的优化设计。

### Q3: 应用被强制停止后，定时任务还会执行吗？

**答案**：取决于情况

- ✅ 普通后台清理：WorkManager会自动恢复
- ✅ 系统低内存回收：WorkManager会自动恢复
- ❌ 用户手动"强制停止"：任务会被取消，需要重新打开应用
- ❌ 第三方清理软件：可能导致任务被取消

**建议**：避免手动强制停止应用。

### Q4: 定时同步会消耗很多电量吗？

**答案**：取决于配置

- 设置"仅WiFi"：节省移动数据和电量
- 设置"仅充电时"：几乎不消耗额外电量
- 设置"设备空闲时"：在不影响用户使用时执行

合理配置约束条件可以最小化电量消耗。

### Q5: 可以同时设置多个定时任务吗？

**答案**：可以

- ✅ 每个任务独立调度
- ✅ 可以设置不同的执行时间
- ✅ 可以设置不同的约束条件
- ⚠ 建议不要同时执行过多任务，避免性能问题

## 技术细节

### WorkManager 配置

**配置文件**：`AndroidManifest.xml`

禁用默认初始化，使用 HiltWorkerFactory：
```xml
<meta-data
    android:name="androidx.work.WorkManagerInitializer"
    android:value="androidx.startup"
    tools:node="remove" />
```

**Application类配置**：
```kotlin
override val workManagerConfiguration: Configuration
    get() = Configuration.Builder()
        .setWorkerFactory(workerFactory)  // 使用Hilt提供的Factory
        .setMinimumLoggingLevel(android.util.Log.INFO)
        .build()
```

### 任务唯一性保证

使用 `enqueueUniquePeriodicWork` 确保每个任务只有一个实例：
```kotlin
workManager.enqueueUniquePeriodicWork(
    "scheduled_sync_" + task.taskId,  // 唯一名称
    ExistingPeriodicWorkPolicy.REPLACE,  // 替换策略
    workRequest
)
```

### 时间计算逻辑

**每天**：
- 设置为今天的指定时间
- 如果已过，则设置为明天

**每周**：
- 计算下一个匹配的星期几
- 设置为该天的指定时间

**每月**：
- 设置为指定日期的指定时间
- 如果已过，则设置为下个月

## 总结

✅ **后台定时同步功能已完整实现**

- 应用完全支持在后台自动执行定时同步
- 无需保持应用前台运行
- 系统级保障，应用被杀死后自动恢复
- 支持丰富的约束条件配置
- 提供完善的电池优化管理

**关键要点**：
1. ✅ WorkManager 提供可靠的后台任务调度
2. ✅ 应用启动时自动加载所有定时任务
3. ⚠ 需要用户关闭电池优化以确保可靠执行
4. ⚠ 部分手机厂商需要额外的后台权限设置
5. ℹ 最小执行间隔受限于系统（15分钟）

**建议用户操作**：
1. 关闭电池优化（必须）
2. 根据手机厂商进行额外设置
3. 合理配置约束条件以节省电量
4. 避免使用清理软件强制关闭应用
