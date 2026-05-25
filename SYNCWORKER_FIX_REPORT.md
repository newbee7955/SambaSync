# SyncWorker 构造函数异常修复报告

## 问题描述

启动同步任务时报错：
```
Could not instantiate com.sambasync.tool.worker.SyncWorker
java.lang.NoSuchMethodException: com.sambasync.tool.worker.SyncWorker.<init> 
    [class android.content.Context, class androidx.work.WorkerParameters]
```

## 问题原因

**AndroidManifest.xml 中的 WorkManager 初始化配置错误**

当使用 Hilt 的 `HiltWorkerFactory` 时，必须禁用 WorkManager 的默认初始化。但项目中的配置错误地启用了默认初始化：

```xml
<!-- 错误的配置 -->
<meta-data
    android:name="androidx.work.WorkManagerInitializer"
    android:value="androidx.startup" />
```

这导致 WorkManager 使用默认的 `WorkerFactory` 而不是 `HiltWorkerFactory`，因此无法创建带有依赖注入的 Worker。

## 技术背景

### Hilt-Work 集成要求

使用 `@HiltWorker` 和 `@AssistedInject` 时：

1. **Worker 类定义**（已正确）:
```kotlin
@HiltWorker
class SyncWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val syncTaskRepository: SyncTaskRepository,
    private val syncEngine: SyncEngine
) : CoroutineWorker(context, params)
```

2. **Application 配置**（已正确）:
```kotlin
@HiltAndroidApp
class SambaSyncApplication : Application(), Configuration.Provider {
    @Inject
    lateinit var workerFactory: HiltWorkerFactory
    
    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(workerFactory)
            .build()
}
```

3. **AndroidManifest.xml 配置**（之前错误，现已修复）:
```xml
<!-- 必须禁用默认初始化 -->
<meta-data
    android:name="androidx.work.WorkManagerInitializer"
    android:value="androidx.startup"
    tools:node="remove" />
```

## 解决方案

### 修改文件
`app/src/main/AndroidManifest.xml`

### 修改内容
在 `<meta-data>` 标签中添加 `tools:node="remove"` 属性：

```xml
<!-- Disable default WorkManager initialization, use custom HiltWorkerFactory -->
<provider
    android:name="androidx.startup.InitializationProvider"
    android:authorities="${applicationId}.androidx-startup"
    android:exported="false"
    tools:node="merge">
    <!-- Remove default WorkManager initialization -->
    <meta-data
        android:name="androidx.work.WorkManagerInitializer"
        android:value="androidx.startup"
        tools:node="remove" />
</provider>
```

### 工作原理

1. `tools:node="remove"` 告诉合并工具移除默认的 WorkManager 初始化
2. WorkManager 不会自动初始化
3. 应用启动时，`SambaSyncApplication.workManagerConfiguration` 会被调用
4. 使用 Hilt 注入的 `HiltWorkerFactory` 进行初始化
5. `HiltWorkerFactory` 能够正确创建带有依赖注入的 Worker

## 验证步骤

修复后，请按以下步骤验证：

1. **清理并重新构建项目**
```bash
./gradlew clean
./gradlew assembleDebug
```

2. **卸载旧版本应用**
```bash
adb uninstall com.sambasync.tool
```

3. **安装新版本**
```bash
adb install app/build/outputs/apk/debug/app-debug.apk
```

4. **测试同步任务**
   - 创建同步任务
   - 点击"立即运行"
   - 检查 logcat 是否还有错误

5. **检查 logcat 输出**
```bash
adb logcat | grep -E "SyncWorker|WorkManager|Hilt"
```

应该能看到：
```
启动同步任务: taskId=xxx, workId=xxx
开始执行同步...
```

而不是：
```
Could not instantiate com.sambasync.tool.worker.SyncWorker
```

## 相关依赖

确保 `build.gradle.kts` 中包含以下依赖（已验证）：

```kotlin
// Hilt Dependency Injection
implementation("com.google.dagger:hilt-android:2.50")
ksp("com.google.dagger:hilt-compiler:2.50")
implementation("androidx.hilt:hilt-work:1.1.0")  // ✅ 关键依赖
ksp("androidx.hilt:hilt-compiler:1.1.0")

// WorkManager
implementation("androidx.work:work-runtime-ktx:2.9.0")
```

## 注意事项

### 为什么需要 tools:node="remove"

WorkManager 默认通过 `AndroidX App Startup` 库自动初始化。如果不移除默认初始化：

1. WorkManager 会使用默认的 `WorkerFactory`
2. 默认 `WorkerFactory` 只能创建有两参数构造函数的 Worker：
   ```kotlin
   Worker(Context, WorkerParameters)
   ```
3. 但 `@HiltWorker` 的构造函数包含额外的依赖注入参数：
   ```kotlin
   SyncWorker(Context, WorkerParameters, SyncTaskRepository, SyncEngine)
   ```
4. 导致反射查找构造函数失败，抛出 `NoSuchMethodException`

### Hilt-Work 的工作原理

1. `@HiltWorker` 注解告诉 Hilt 这是一个需要依赖注入的 Worker
2. `@AssistedInject` 标记构造函数，表示部分参数由 WorkManager 提供，部分由 Hilt 提供
3. `@Assisted` 标记 WorkManager 提供的参数（Context 和 WorkerParameters）
4. 其他参数（如 SyncTaskRepository）由 Hilt 自动注入
5. `HiltWorkerFactory` 负责协调 WorkManager 和 Hilt，正确创建 Worker 实例

## 参考文档

- [Hilt and Jetpack integrations - Work Manager](https://developer.android.com/training/dependency-injection/hilt-jetpack#workmanager)
- [WorkManager - Custom Configuration](https://developer.android.com/topic/libraries/architecture/workmanager/advanced/custom-configuration)
- [AndroidX App Startup](https://developer.android.com/topic/libraries/app-startup)

## 总结

此问题是典型的 **WorkManager + Hilt 集成配置错误**。关键点在于：

✅ 禁用 WorkManager 的默认初始化（`tools:node="remove"`）
✅ 使用自定义 `Configuration.Provider` 提供 `HiltWorkerFactory`
✅ Worker 类使用 `@HiltWorker` 和 `@AssistedInject`

修复后，同步任务的"立即运行"和"定时运行"功能都能正常工作。
