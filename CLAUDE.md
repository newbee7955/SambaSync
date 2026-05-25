# SambaSyncTool - 项目初始化文档

## 项目概述

**SambaSyncTool** 是一款对标 FolderSync 专业版的 Android 应用，提供 Samba/SMB 服务器的双向自动/手动文件同步能力。

### 核心功能
- 同步任务管理（方向、冲突策略、定时调度）
- Samba 用户配置（AES256 加密、连接测试、JSON 导出）
- Samba 文件浏览（断点续传、批量操作）
- 同步监控（实时进度、历史记录）
- 设置与日志（通知、日志导出/清理）

---

## 技术栈

| 类别 | 技术/库 | 版本 |
|------|---------|------|
| 语言 | Kotlin | 2.0.21 |
| UI | Material Design 3 | 1.11.0 |
| 依赖注入 | Hilt | 2.50 |
| 数据库 | Room | 2.6.1 |
| 异步 | Coroutines + Flow | 1.7.3 |
| 后台任务 | WorkManager | 2.9.0 |
| Samba 协议 | JCIFS-NG | 2.1.9 |
| 加密 | Jetpack Security | 1.1.0-alpha06 |
| 图片加载 | Glide | 4.16.0 |
| 媒体播放 | ExoPlayer | 1.2.0 |
| 文档预览 | Apache POI | 5.2.5 |

---

## 项目架构

### 架构模式
**MVVM + Repository Pattern + Clean Architecture**

```
app/src/main/java/com/sambasync/tool/
├── core/                    # 核心功能模块
│   ├── logging/            # 日志系统
│   ├── notification/       # 通知管理
│   ├── permission/         # 权限处理
│   ├── samba/             # Samba 连接管理
│   ├── security/          # 加密/安全
│   └── sync/              # 同步引擎
├── data/                   # 数据层
│   ├── local/             # 本地数据库 (Room)
│   ├── model/             # 数据模型 (Entity)
│   └── repository/        # 仓库层
├── di/                     # 依赖注入 (Hilt)
├── service/                # 后台服务
├── ui/                     # UI 层 (MVVM)
│   ├── common/            # 通用组件
│   ├── files/             # 文件浏览
│   ├── monitor/           # 同步监控
│   ├── settings/          # 设置
│   ├── tasks/             # 任务管理
│   └── users/             # 用户管理
├── worker/                 # WorkManager 任务
└── SambaSyncApplication.kt # 应用入口
```

---

## 核心数据模型

### 1. SyncTask (同步任务)
```kotlin
@Entity(tableName = "sync_tasks")
data class SyncTask(
    val taskId: String,           // 任务唯一ID
    val taskName: String,         // 任务名称
    val associatedUserId: String, // 关联Samba用户ID
    val localFolderPath: String,  // 本地文件夹路径
    val remoteFolderPath: String, // 远程文件夹路径
    val syncDirection: SyncDirection,      // 同步方向
    val conflictStrategy: ConflictStrategy,// 冲突策略
    val triggerMode: TriggerMode,          // 触发模式
    val scheduleConfig: String?,  // 定时配置(JSON)
    val isEnabled: Boolean        // 是否启用
)
```

**同步方向 (SyncDirection)**:
- `LOCAL_TO_REMOTE` - 本地→远程
- `REMOTE_TO_LOCAL` - 远程→本地
- `BIDIRECTIONAL` - 双向同步

**冲突策略 (ConflictStrategy)**:
- `PREFER_LOCAL` - 以本地为准
- `PREFER_REMOTE` - 以远端为准
- `KEEP_BOTH` - 保留两者
- `PREFER_NEWER` - 保留较新

### 2. SambaUser (Samba用户配置)
```kotlin
@Entity(tableName = "samba_users")
data class SambaUser(
    val userId: String,           // 用户唯一ID
    val userAlias: String,        // 用户别名
    val serverAddress: String,    // 服务器地址
    val serverPort: Int,          // 端口(默认445)
    val loginAccount: String?,    // 登录账号
    val passwordKey: String?,     // 加密密码key
    val isAnonymous: Boolean,     // 是否匿名
    val defaultSharePath: String? // 默认共享路径
)
```

**密码安全**: 使用 Jetpack Security 的 EncryptedSharedPreferences 进行 AES256 加密存储

### 3. 数据库表结构
- `samba_users` - Samba 用户配置
- `sync_tasks` - 同步任务配置
- `file_snapshots` - 文件快照（用于增量同步）
- `sync_logs` - 同步日志
- `file_operation_logs` - 文件操作日志
- `sync_file_details` - 同步文件明细

---

## 同步引擎 (SyncEngine)

### 核心流程
1. **扫描阶段** - 扫描本地和远程文件，生成文件列表
2. **比对阶段** - 根据比对策略（快速/标准/严格）确定需要同步的文件
3. **传输阶段** - 执行上传/下载操作
4. **完成阶段** - 更新快照和日志

### 比对策略
- `FAST` - 仅比较文件大小和修改时间
- `STANDARD` - 大小+时间，小文件(<10MB)额外MD5校验
- `STRICT` - 所有文件都进行MD5校验

---

## 后台同步机制

### WorkManager 集成
- `SyncWorker` - 执行同步任务的后台 Worker
- 支持定时调度（每天/每周/每月）
- 支持约束条件（WiFi/充电/空闲）
- 前台服务通知显示同步进度

### 调度配置
```kotlin
data class ScheduleConfig(
    val frequency: ScheduleFrequency,  // DAILY/WEEKLY/MONTHLY
    val scheduleTime: String,          // "14:30"
    val weekDays: List<Int>?,          // 每周执行日期 [1-7]
    val monthDay: Int?,                // 每月执行日期
    val requireWiFi: Boolean,          // 是否仅WiFi
    val requireCharging: Boolean,      // 是否仅充电
    val requireIdle: Boolean           // 是否仅空闲
)
```

---

## 关键代码文件

### 应用入口
- `SambaSyncApplication.kt` - 应用类，初始化 Hilt、WorkManager、通知渠道

### 依赖注入
- `di/AppModule.kt` - 提供数据库、DAO、WorkManager、Gson 等依赖

### 同步核心
- `core/sync/SyncEngine.kt` - 同步引擎核心逻辑
- `worker/SyncWorker.kt` - 后台同步 Worker

### 数据访问
- `data/local/AppDatabase.kt` - Room 数据库定义
- `data/local/dao/*Dao.kt` - 各表的数据访问对象
- `data/repository/*Repository.kt` - 仓库层实现

---

## 构建配置

### Gradle 版本
- Gradle: 8.13
- Android Gradle Plugin: 8.13.2
- Kotlin: 2.0.21

### SDK 版本
- compileSdk: 34
- minSdk: 26 (Android 8.0)
- targetSdk: 34

### 构建命令
```bash
# 构建 Debug APK
./gradlew assembleDebug

# 构建 Release APK
./gradlew assembleRelease

# 清理项目
./gradlew clean

# 安装到设备
./gradlew installDebug
```

---

## 开发环境要求

- **Android Studio**: Hedgehog (2023.1.1+) 或更新版本
- **JDK**: 17
- **Android SDK**: 34

---

## 常见问题与注意事项

### 1. 路径处理
- Samba 路径格式: `smb://server/share/path`
- 本地路径使用绝对路径存储
- 共享路径配置时注意保留原始值

### 2. 网络操作
- 所有 Samba 操作必须在后台线程执行
- 使用 Coroutines 进行异步处理
- 避免在主线程进行网络IO

### 3. 密码安全
- 密码使用 EncryptedSharedPreferences 存储
- 导出配置时密码显示为 `[ENCRYPTED]` 占位符
- 导入配置后需要重新输入密码

### 4. 后台同步限制
- Android 12+ 对后台启动前台服务有限制
- 使用 WorkManager 的 setExpedited 处理紧急任务
- 通知渠道需要正确配置

---

## 扩展开发指南

### 添加新的同步方向
1. 在 `SyncDirection` 枚举中添加新值
2. 在 `SyncEngine` 中实现对应逻辑
3. 更新 UI 中的选项展示

### 添加新的冲突策略
1. 在 `ConflictStrategy` 枚举中添加新值
2. 在文件比对逻辑中实现策略判断
3. 更新任务配置界面

### 添加新的文件预览类型
1. 在 `FileBrowserViewModel` 中添加预览处理逻辑
2. 实现对应的预览 Activity/Fragment
3. 注册 MIME 类型映射

---

## 相关文档

项目根目录下包含多份开发文档：
- `README.md` - 项目说明
- `BACKGROUND_SYNC_GUIDE.md` - 后台同步实现指南
- `FILE_BROWSER_IMPLEMENTATION.md` - 文件浏览器实现
- `SYNC_FILE_DETAIL_IMPLEMENTATION.md` - 同步明细实现
- `TODO_AND_SCHEDULE_IMPLEMENTATION_REPORT.md` - 定时任务实现
- ... (其他技术文档)
