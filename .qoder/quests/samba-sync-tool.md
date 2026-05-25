# Samba同步工具 - 技术设计文档

## 一、项目概述

### 1.1 项目定位
开发一款面向安卓8.0及以上系统的Samba文件同步工具，提供企业级双向同步能力，强调精细化规则控制、实时监控可视化、数据安全性，对标FolderSync专业版功能体验。

### 1.2 核心价值主张
- **独立账号管理体系**：Samba用户配置与同步任务解耦，支持账号复用与批量管理
- **精细化同步规则**：双向冲突处理、删除策略分离、增量同步、多维度过滤
- **实时监控可视化**：独立监控Tab展示扫描/同步进度、速率、预估时长、冲突状态
- **安全优先设计**：默认保守删除策略、密码加密存储、敏感信息脱敏
- **稳定性保障**：断点续传、错误重试、后台任务持久化、边缘场景防护

### 1.3 目标用户场景
- 企业员工：跨设备同步工作文档至公司服务器
- 家庭用户：备份手机照片/视频至NAS设备
- 技术人员：管理多个Samba服务器的文件资源

## 二、系统架构设计

### 2.1 整体架构图

```mermaid
graph TB
    subgraph UI层
        A1[Tab1: 同步任务管理]
        A2[Tab2: Samba用户配置]
        A3[Tab3: Samba文件浏览]
        A4[Tab4: 同步监控]
        A5[Tab5: 设置与日志]
    end
    
    subgraph ViewModel层
        B1[TaskViewModel]
        B2[UserConfigViewModel]
        B3[FileBrowserViewModel]
        B4[SyncMonitorViewModel]
        B5[SettingsViewModel]
    end
    
    subgraph Repository层
        C1[SyncTaskRepository]
        C2[SambaUserRepository]
        C3[SambaFileRepository]
        C4[SyncProgressRepository]
        C5[LogRepository]
    end
    
    subgraph 核心业务层
        D1[SyncEngine 同步引擎]
        D2[ConflictResolver 冲突解决器]
        D3[FileComparator 文件对比器]
        D4[ProgressTracker 进度跟踪器]
    end
    
    subgraph 基础服务层
        E1[SambaConnectionPool 连接池]
        E2[FileTransferService 传输服务]
        E3[EncryptionService 加密服务]
        E4[WorkManager 后台任务]
    end
    
    subgraph 数据持久层
        F1[(Room数据库)]
        F2[(SharedPreferences)]
        F3[(本地日志文件)]
    end
    
    A1 --> B1
    A2 --> B2
    A3 --> B3
    A4 --> B4
    A5 --> B5
    
    B1 --> C1
    B2 --> C2
    B3 --> C3
    B4 --> C4
    B5 --> C5
    
    C1 --> D1
    C1 --> D2
    C3 --> D3
    C4 --> D4
    
    D1 --> E1
    D1 --> E2
    D2 --> E3
    D1 --> E4
    
    E1 --> F1
    C2 --> F2
    C5 --> F3
```

### 2.2 模块职责划分

| 模块层级 | 模块名称 | 核心职责 |
|---------|---------|---------|
| UI层 | 5个Tab页面 | 用户交互、事件触发、状态展示 |
| ViewModel层 | 对应5个ViewModel | 处理UI逻辑、持有LiveData/Flow、生命周期感知 |
| Repository层 | 5个Repository | 数据源聚合、业务逻辑封装、状态管理 |
| 核心业务层 | 同步引擎、冲突解决器等 | 实现核心算法、规则执行、进度计算 |
| 基础服务层 | 连接池、传输服务等 | 提供底层能力、协议封装、资源管理 |
| 数据持久层 | Room、SharedPreferences、文件 | 数据持久化、配置存储、日志记录 |

### 2.3 技术栈选型

| 技术领域 | 选型方案 | 选型理由 |
|---------|---------|---------|
| 开发语言 | Kotlin | 简洁语法、协程支持、空安全、安卓官方推荐 |
| 架构模式 | MVVM + Repository | 职责分离、易测试、生命周期感知 |
| 异步处理 | Kotlin Coroutine + Flow | 轻量级协程、响应式数据流、结构化并发 |
| 数据库 | Room | ORM能力、编译时检查、Flow支持 |
| 依赖注入 | Hilt | 官方推荐、减少样板代码、编译时验证 |
| UI框架 | Material Design 3 | 现代设计语言、组件丰富、适配深色模式 |
| Samba协议 | JCIFS-NG | 支持SMB2/SMB3、维护活跃、适配安卓高版本 |
| 安全加密 | Jetpack Security | AES256加密、密钥管理安全、官方方案 |
| 后台任务 | WorkManager | 系统级保障、电量优化、约束条件支持 |
| 图片加载 | Glide | 内存优化、缓存管理、生命周期感知 |

## 三、核心功能模块设计

### 3.1 Samba用户配置模块

#### 3.1.1 数据模型设计

| 字段名称 | 数据类型 | 必填 | 说明 |
|---------|---------|------|------|
| userId | String (UUID) | 是 | 用户配置唯一标识 |
| userAlias | String | 是 | 用户自定义别名，如"公司服务器-技术部" |
| serverAddress | String | 是 | 服务器IP或域名 |
| serverPort | Int | 是 | 端口号，默认445 |
| loginAccount | String | 否 | 登录账号，匿名访问时为空 |
| encryptedPassword | String | 否 | 加密后的密码密文 |
| isAnonymous | Boolean | 是 | 是否匿名访问 |
| defaultSharePath | String | 否 | 默认共享目录路径，如"/share/docs" |
| isEnabled | Boolean | 是 | 是否启用该配置 |
| lastTestTime | Long | 否 | 最近一次连接测试时间戳 |
| lastTestResult | String | 否 | 测试结果：成功/失败原因 |
| createTime | Long | 是 | 创建时间戳 |
| updateTime | Long | 是 | 更新时间戳 |

#### 3.1.2 核心功能流程

**连接测试流程**
```mermaid
sequenceDiagram
    participant User as 用户
    participant UI as 配置界面
    participant VM as UserConfigViewModel
    participant Repo as SambaUserRepository
    participant Pool as SambaConnectionPool
    participant Server as Samba服务器

    User->>UI: 点击"测试连接"
    UI->>VM: triggerConnectionTest(userId)
    VM->>Repo: testConnection(userConfig)
    Repo->>Pool: getConnection(config)
    Pool->>Server: 建立SMB连接
    
    alt 连接成功
        Server-->>Pool: 返回连接实例
        Pool->>Server: 验证账号权限
        Server-->>Pool: 返回权限信息
        Pool->>Server: 检查默认目录访问权限
        Server-->>Pool: 返回目录可访问性
        Pool-->>Repo: 返回测试成功结果
        Repo-->>VM: 更新测试状态
        VM-->>UI: 展示"连接成功，目录可访问"
    else 连接失败
        Server-->>Pool: 返回错误信息
        Pool-->>Repo: 返回失败原因
        Repo-->>VM: 更新测试状态
        VM-->>UI: 展示具体错误提示
    end
```

#### 3.1.3 安全机制设计

**密码加密存储机制**
- 采用Jetpack Security的EncryptedSharedPreferences
- 加密算法：AES256-GCM
- 密钥存储：Android Keystore System（硬件级保护）
- 密钥生成策略：每个应用实例独立生成MasterKey
- 密文格式：Base64编码后的密文字符串
- 读取限制：密码仅在需要建立Samba连接时解密，UI界面永不明文展示

**数据导出导入安全策略**
- 导出JSON格式时，密码字段替换为占位符"[ENCRYPTED]"
- 导入时检测密码占位符，提示用户重新输入真实密码
- 导出文件建议存储至加密存储区域，防止明文泄露

#### 3.1.4 批量管理能力

**配置导出格式示例**
导出的JSON文件结构：
- 字段userAlias：用户别名
- 字段serverAddress：服务器地址
- 字段serverPort：端口号
- 字段loginAccount：登录账号
- 字段password：占位符，固定值"[ENCRYPTED]"
- 字段isAnonymous：是否匿名
- 字段defaultSharePath：默认共享路径
- 字段isEnabled：启用状态

**导入流程规则**
1. 解析JSON文件，校验必填字段完整性
2. 检测userId冲突，若已存在同ID配置则提示覆盖或跳过
3. 若userAlias重复，自动追加序号后缀
4. 对于密码占位符，弹窗要求用户输入真实密码
5. 批量导入后，自动触发连接测试验证配置有效性

### 3.2 Samba文件浏览模块

#### 3.2.1 文件列表数据模型

| 字段名称 | 数据类型 | 说明 |
|---------|---------|------|
| fileName | String | 文件名（含扩展名）|
| filePath | String | 完整路径 |
| fileSize | Long | 文件大小（字节）|
| lastModified | Long | 最后修改时间戳 |
| isDirectory | Boolean | 是否为目录 |
| md5Checksum | String | 文件MD5值（按需计算）|
| mimeType | String | 文件MIME类型 |
| thumbnailPath | String | 缩略图本地缓存路径 |

#### 3.2.2 核心交互流程

**文件上传断点续传流程**
```mermaid
stateDiagram-v2
    [*] --> 检查本地文件
    检查本地文件 --> 查询远端文件: 文件存在
    检查本地文件 --> 失败终止: 文件不存在
    
    查询远端文件 --> 分块上传: 远端文件不存在
    查询远端文件 --> 计算断点位置: 远端文件已存在
    
    计算断点位置 --> 分块上传: 从断点位置开始
    
    分块上传 --> 上传单个分块: 准备下一块
    上传单个分块 --> 网络传输: 发送数据
    网络传输 --> 更新进度: 传输成功
    网络传输 --> 暂停等待: 网络中断
    
    暂停等待 --> 计算断点位置: 恢复连接
    
    更新进度 --> 分块上传: 未完成
    更新进度 --> 校验完整性: 全部完成
    
    校验完整性 --> 上传成功: MD5一致
    校验完整性 --> 重新上传: MD5不一致
    
    重新上传 --> 分块上传
    上传成功 --> [*]
    失败终止 --> [*]
```

#### 3.2.3 分块传输策略

**分块规则**
- 小文件（<10MB）：不分块，单次传输
- 中等文件（10MB-100MB）：每块2MB
- 大文件（>100MB）：每块5MB

**断点记录机制**
- 在Room数据库中创建TransferTask表
- 记录字段：taskId、localPath、remotePath、totalSize、uploadedSize、blockSize、lastBlockIndex、taskStatus
- 每上传完一个分块，更新uploadedSize和lastBlockIndex
- 网络中断时，保留任务状态为"暂停中"
- 恢复时，从lastBlockIndex+1位置继续读取本地文件并上传

**并发控制**
- 同时最多3个文件并发上传/下载
- 单个文件内部串行上传分块，避免服务器端写入顺序混乱
- 使用Semaphore控制并发数量

#### 3.2.4 本地文件对比功能

**对比维度**
| 对比项 | 判断依据 | 标注结果 |
|-------|---------|---------|
| 新增文件 | 本地存在但Samba不存在 | 标记为"本地新增" |
| 删除文件 | Samba存在但本地不存在 | 标记为"本地已删除" |
| 修改文件 | 文件名相同，但MD5或修改时间不同 | 标记为"已修改" |
| 相同文件 | 文件名、MD5、大小完全一致 | 标记为"一致" |

**对比结果操作**
- 支持批量选择对比结果中的文件，一键同步至Samba或本地
- 提供"加入同步任务"按钮，快速创建或关联已有同步任务
- 导出对比报告为CSV文件，包含文件路径、状态、大小、修改时间

### 3.3 同步任务管理模块

#### 3.3.1 任务配置数据模型

| 字段名称 | 数据类型 | 说明 |
|---------|---------|------|
| taskId | String (UUID) | 任务唯一标识 |
| taskName | String | 任务名称 |
| associatedUserId | String | 关联的Samba用户ID |
| localFolderPath | String | 本地文件夹路径 |
| remoteFolderPath | String | Samba服务器目录路径 |
| syncDirection | Enum | 同步方向：LOCAL_TO_REMOTE、REMOTE_TO_LOCAL、BIDIRECTIONAL |
| conflictStrategy | Enum | 冲突处理策略：PREFER_LOCAL、PREFER_REMOTE、KEEP_BOTH、MANUAL_CHOOSE |
| deleteSyncEnabled | Boolean | 是否同步删除操作 |
| incrementalSyncEnabled | Boolean | 是否启用增量同步 |
| fileFilterRules | JSON String | 文件过滤规则（序列化后的JSON）|
| retryConfig | JSON String | 重试配置（次数、间隔）|
| triggerMode | Enum | 触发模式：MANUAL、SCHEDULED |
| scheduleConfig | JSON String | 定时配置（时间、频率、约束条件）|
| lastSyncTime | Long | 最后同步时间戳 |
| lastSyncStatus | Enum | 最后同步状态：SUCCESS、FAILED、PARTIAL_SUCCESS |
| createTime | Long | 创建时间戳 |
| updateTime | Long | 更新时间戳 |

#### 3.3.2 同步规则详细设计

**冲突处理策略矩阵**

| 策略选项 | 本地→Samba冲突 | Samba→本地冲突 | 双向同步冲突 |
|---------|---------------|---------------|-------------|
| 以本地为准 | 直接覆盖远端 | 跳过下载 | 上传本地覆盖远端 |
| 以远端为准 | 跳过上传 | 直接覆盖本地 | 下载远端覆盖本地 |
| 保留两者 | 远端文件重命名为"文件名_remote_时间戳.扩展名" | 本地文件重命名为"文件名_local_时间戳.扩展名" | 双方均保留，分别重命名 |
| 手动选择 | 弹窗展示两个文件详情，用户选择保留哪个 | 同左 | 同左 |

**冲突判断算法**
```mermaid
flowchart TD
    A[检测到同名文件] --> B{文件大小是否相同}
    B -->|不同| C[判定为冲突]
    B -->|相同| D{最后修改时间是否相同}
    D -->|不同| E{时间差是否>2秒}
    E -->|是| C
    E -->|否| F{是否启用MD5校验}
    F -->|是| G[计算双方MD5]
    F -->|否| H[判定为相同文件]
    G --> I{MD5是否一致}
    I -->|一致| H
    I -->|不一致| C
    D -->|相同| H
    
    C --> J[执行冲突策略]
    H --> K[跳过同步]
```

**删除同步策略配置**

| 同步方向 | 配置项名称 | 默认值 | 行为说明 |
|---------|-----------|-------|---------|
| 本地→Samba | syncLocalDeletion | false | true时：本地删除文件后，同步删除远端对应文件；false时：仅同步新增和修改 |
| Samba→本地 | syncRemoteDeletion | false | true时：远端删除文件后，同步删除本地对应文件；false时：仅同步新增和修改 |
| 双向同步 | 两者独立配置 | false | 可分别控制本地删除和远端删除的同步行为 |

**删除检测机制**
- 在Room数据库中创建FileSnapshot表，记录每次同步后的文件快照（路径、MD5、大小、时间戳）
- 下次同步时，对比当前文件列表与快照列表，检测出已删除文件
- 若deleteSyncEnabled=true，则在对端执行删除操作
- 若deleteSyncEnabled=false，则忽略删除变更，仅同步新增和修改

**文件过滤规则配置**

| 过滤类型 | 配置参数 | 示例值 |
|---------|---------|-------|
| 扩展名白名单 | includeExtensions | ["jpg", "png", "pdf"] |
| 扩展名黑名单 | excludeExtensions | ["tmp", "log", "bak"] |
| 最小文件大小 | minFileSize | 1024（1KB）|
| 最大文件大小 | maxFileSize | 104857600（100MB）|
| 修改时间范围 | modifiedAfter | 1672531200000（2023-01-01时间戳）|
| 路径匹配模式 | excludePathPatterns | [".*/\\.git/.*", ".*/node_modules/.*"] |

**增量同步实现逻辑**
1. 首次同步时，扫描双方所有文件，建立完整快照
2. 后续同步时，仅扫描最后同步时间之后修改的文件（基于文件系统的lastModified时间）
3. 对比当前文件列表与快照，识别出新增、修改、删除的文件
4. 仅对变更文件执行同步操作，跳过未变更文件
5. 同步完成后，更新快照记录

#### 3.3.3 定时同步调度设计

**调度配置参数**

| 参数名称 | 数据类型 | 可选值 | 说明 |
|---------|---------|-------|------|
| scheduleFrequency | Enum | DAILY、WEEKLY、MONTHLY | 执行频率 |
| scheduleTime | String | "14:30" | 具体执行时间（24小时制）|
| weekDays | List<Int> | [1,2,3,4,5] | 每周执行日期（1=周一）|
| monthDay | Int | 15 | 每月执行日期 |
| requireWiFi | Boolean | true/false | 是否仅在WiFi网络下执行 |
| requireCharging | Boolean | true/false | 是否仅在充电时执行 |
| requireIdle | Boolean | true/false | 是否仅在设备空闲时执行 |

**WorkManager任务调度策略**
- 每个同步任务对应一个唯一的WorkRequest
- 使用PeriodicWorkRequest实现周期性调度
- 通过Constraints设置网络、电量、空闲状态约束
- 任务标签设置为taskId，便于取消或查询
- 任务失败时，根据retryConfig自动重试
- 重试策略：采用指数退避算法，间隔时间逐渐增加

### 3.4 同步监控模块

#### 3.4.1 进度数据模型

| 字段名称 | 数据类型 | 说明 |
|---------|---------|------|
| taskId | String | 关联的任务ID |
| taskName | String | 任务名称 |
| associatedUserAlias | String | 关联用户别名 |
| syncDirection | String | 同步方向描述 |
| currentPhase | Enum | 当前阶段：SCANNING、COMPARING、SYNCING、COMPLETED、FAILED |
| scanProgress | ScanProgress | 扫描进度对象 |
| syncProgress | SyncProgress | 同步进度对象 |
| currentSpeed | Long | 当前传输速率（字节/秒）|
| estimatedRemainTime | Long | 预估剩余时间（秒）|
| startTime | Long | 开始时间戳 |
| currentStatus | String | 状态描述文本 |
| errorMessage | String | 错误信息 |

**ScanProgress子对象**
| 字段 | 类型 | 说明 |
|-----|-----|------|
| scannedFileCount | Int | 已扫描文件数 |
| totalFileCount | Int | 总文件数（预估）|
| scannedFolderCount | Int | 已扫描文件夹数 |

**SyncProgress子对象**
| 字段 | 类型 | 说明 |
|-----|-----|------|
| syncedFileCount | Int | 已同步文件数 |
| totalFileCount | Int | 总待同步文件数 |
| syncedBytes | Long | 已同步字节数 |
| totalBytes | Long | 总字节数 |
| successCount | Int | 成功文件数 |
| failedCount | Int | 失败文件数 |
| conflictCount | Int | 冲突文件数 |

#### 3.4.2 实时进度推送机制

**数据流设计**
```mermaid
graph LR
    A[SyncEngine 同步引擎] --> B[ProgressTracker 进度跟踪器]
    B --> C[StateFlow<ProgressData>]
    C --> D[SyncProgressRepository]
    D --> E[SyncMonitorViewModel]
    E --> F[MonitorFragment UI]
    
    B --> G[防抖处理器]
    G --> C
```

**防抖刷新策略**
- 同步引擎内部每传输一个文件分块后，立即发送进度更新事件
- ProgressTracker内部使用Flow的debounce操作符，设置防抖时间为500ms
- UI层每500ms最多接收一次进度更新，避免频繁刷新导致界面卡顿
- 对于关键状态变更（如阶段切换、任务完成、发生错误），立即推送，不经过防抖

**速率计算算法**
- 维护一个大小为10的滑动窗口，记录最近10次进度更新的时间戳和已传输字节数
- 计算公式：当前速率 = (最新已传输字节数 - 最早已传输字节数) / (最新时间戳 - 最早时间戳)
- 剩余时间估算：剩余时间 = (总字节数 - 已传输字节数) / 当前速率

#### 3.4.3 历史记录查询设计

**记录存储表结构**

| 字段名称 | 数据类型 | 索引 | 说明 |
|---------|---------|------|------|
| recordId | String | 主键 | 记录唯一标识 |
| taskId | String | 索引 | 关联任务ID |
| taskName | String | - | 任务名称快照 |
| associatedUserAlias | String | 索引 | 用户别名快照 |
| syncDirection | String | - | 同步方向 |
| startTime | Long | 索引 | 开始时间戳 |
| endTime | Long | - | 结束时间戳 |
| totalDuration | Long | - | 总耗时（毫秒）|
| totalFileCount | Int | - | 总文件数 |
| successCount | Int | - | 成功数 |
| failedCount | Int | - | 失败数 |
| conflictCount | Int | - | 冲突数 |
| totalBytes | Long | - | 总传输字节数 |
| finalStatus | String | - | 最终状态 |
| conflictDetails | JSON String | - | 冲突处理详情 |

**查询功能**
- 按用户别名筛选历史记录
- 按时间范围筛选（今天、最近7天、最近30天、自定义范围）
- 按最终状态筛选（全部、成功、失败、部分成功）
- 支持分页加载，每页20条记录
- 点击单条记录，展开详情弹窗，显示冲突处理明细、失败文件列表

### 3.5 设置与日志模块

#### 3.5.1 全局设置配置项

| 设置分类 | 配置项名称 | 数据类型 | 默认值 | 说明 |
|---------|-----------|---------|-------|------|
| 同步规则默认值 | defaultConflictStrategy | Enum | PREFER_LOCAL | 新建任务默认冲突策略 |
| | defaultDeleteSyncEnabled | Boolean | false | 新建任务默认是否同步删除 |
| | defaultIncrementalSync | Boolean | true | 新建任务默认是否增量同步 |
| 网络配置 | onlyWiFiSync | Boolean | true | 全局是否仅WiFi同步 |
| | mobileNetworkWarning | Boolean | true | 移动网络同步时是否弹窗提醒 |
| | connectionTimeout | Int | 30 | 连接超时时间（秒）|
| 通知配置 | notifyOnSyncStart | Boolean | true | 同步开始时是否通知 |
| | notifyOnSyncComplete | Boolean | true | 同步完成时是否通知 |
| | notifyOnSyncFailed | Boolean | true | 同步失败时是否通知 |
| | notifyOnConflict | Boolean | true | 发生冲突时是否通知 |
| 存储配置 | logRetentionDays | Int | 30 | 日志保留天数 |
| | autoCleanCache | Boolean | true | 是否自动清理缓存 |
| | cacheMaxSize | Long | 524288000 | 缓存最大值（500MB）|

#### 3.5.2 日志管理设计

**日志分类表结构**

| 日志类型 | 表名 | 关键字段 | 保存位置 |
|---------|------|---------|---------|
| 同步日志 | SyncLog | taskId、userId、startTime、endTime、status、message | Room数据库 |
| 文件操作日志 | FileOperationLog | operationType、filePath、userId、timestamp、result | Room数据库 |
| 错误日志 | ErrorLog | errorType、errorMessage、stackTrace、timestamp | 本地文件 |

**同步日志详细字段**
| 字段名称 | 数据类型 | 说明 |
|---------|---------|------|
| logId | String | 日志唯一标识 |
| taskId | String | 关联任务ID |
| taskName | String | 任务名称 |
| userId | String | 关联用户ID |
| userAlias | String | 用户别名 |
| syncDirection | String | 同步方向 |
| startTime | Long | 开始时间戳 |
| endTime | Long | 结束时间戳 |
| status | String | 状态：成功/失败/部分成功 |
| totalFiles | Int | 总文件数 |
| successFiles | Int | 成功文件数 |
| failedFiles | Int | 失败文件数 |
| detailMessage | String | 详细消息 |
| errorMessage | String | 错误信息 |

**文件操作日志详细字段**
| 字段名称 | 数据类型 | 说明 |
|---------|---------|------|
| logId | String | 日志唯一标识 |
| operationType | String | 操作类型：上传/下载/删除/重命名 |
| filePath | String | 文件路径 |
| fileSize | Long | 文件大小 |
| userId | String | 关联用户ID |
| timestamp | Long | 操作时间戳 |
| result | String | 结果：成功/失败 |
| errorMessage | String | 失败原因 |

**日志导出功能**
- 支持按日志类型、时间范围、用户筛选后导出
- 导出格式为TXT文本文件，内容按时间倒序排列
- 文件命名规则：日志类型_起始日期_结束日期.txt
- 敏感信息脱敏：密码字段显示为星号，IP地址部分隐藏
- 导出文件默认保存至应用外部存储的Documents目录

**自动清理机制**
- 每次应用启动时，检查日志保留天数配置
- 删除超过保留期限的数据库日志记录
- 删除超过保留期限的错误日志文件
- 清理临时缓存文件（断点续传临时文件、缩略图缓存）
- 提供手动清理按钮，立即执行清理操作并展示释放空间大小

## 四、核心技术实现方案

### 4.1 JCIFS-NG集成方案

#### 4.1.1 依赖配置
在项目build.gradle中添加依赖：
- JCIFS-NG核心库
- SLF4J日志适配库（JCIFS-NG依赖）
- Logback Android日志实现库

#### 4.1.2 连接池设计

**连接池职责**
- 管理所有Samba连接的生命周期
- 复用已建立的连接，避免重复握手开销
- 检测连接有效性，自动移除失效连接
- 限制最大连接数，防止资源耗尽

**连接池参数**
| 参数名称 | 推荐值 | 说明 |
|---------|-------|------|
| maxPoolSize | 10 | 最大连接数 |
| connectionTimeout | 30秒 | 连接超时时间 |
| idleTimeout | 5分钟 | 空闲连接超时时间 |
| validationInterval | 60秒 | 连接有效性检查间隔 |

**连接获取流程**
```mermaid
flowchart TD
    A[请求连接] --> B{缓存池中是否存在该用户连接}
    B -->|存在| C{连接是否有效}
    C -->|有效| D[返回连接]
    C -->|无效| E[移除失效连接]
    E --> F[创建新连接]
    B -->|不存在| G{连接池是否已满}
    G -->|未满| F
    G -->|已满| H[移除最久未使用连接]
    H --> F
    F --> I{连接是否成功}
    I -->|成功| J[加入缓存池]
    I -->|失败| K[抛出异常]
    J --> D
```

#### 4.1.3 SMB协议操作封装

**文件列表获取**
- 方法：遍历SmbFile的listFiles方法
- 优化：异步分批获取，每批100个文件，避免大目录卡顿
- 过滤：跳过隐藏文件和系统文件

**文件上传**
- 方法：使用SmbFile的openOutputStream方法获取输出流
- 分块写入：通过BufferedOutputStream包装，设置缓冲区8KB
- 进度回调：每写入一个缓冲区，回调进度监听器

**文件下载**
- 方法：使用SmbFile的openInputStream方法获取输入流
- 分块读取：通过BufferedInputStream包装，设置缓冲区8KB
- 断点续传：使用RandomAccessFile定位到断点位置，SmbFile通过SmbRandomAccessFile支持随机访问

**文件MD5计算**
- 本地文件：使用Java MessageDigest计算
- 远端文件：下载文件流的同时计算MD5，避免二次读取
- 优化：对于大文件（>100MB），仅比较文件大小和修改时间，跳过MD5计算

**修改时间获取**
- 使用SmbFile的lastModified方法获取时间戳
- 注意：部分Samba服务器返回的时间戳精度为秒级，需容忍2秒内的时间差异

### 4.2 后台同步实现方案

#### 4.2.1 WorkManager任务设计

**Worker类职责**
- SyncWorker：执行单个同步任务的Worker
- 接收输入参数：taskId
- 执行流程：加载任务配置 → 初始化连接 → 扫描文件 → 对比差异 → 执行同步 → 更新记录
- 进度上报：通过setProgress发送进度数据
- 结果返回：通过Result.success/failure返回执行结果

**约束条件设置**
- 网络约束：根据任务配置的requireWiFi参数，设置CONNECTED或UNMETERED
- 电量约束：根据requireCharging参数，设置BATTERY_NOT_LOW或CHARGING
- 存储约束：设置STORAGE_NOT_LOW，避免空间不足

**任务唤醒策略**
- 使用PeriodicWorkRequest实现周期性调度
- 最小调度间隔：15分钟（WorkManager限制）
- 精确时间执行：结合AlarmManager在特定时间唤醒应用，触发WorkManager立即执行
- 系统重启后，WorkManager自动恢复已调度任务

#### 4.2.2 前台服务保障

**使用场景**
- 用户手动触发同步时，启动前台服务
- 展示持久化通知，显示同步进度
- 避免系统回收应用进程，保证任务完成

**通知设计**
- 通知标题：正在同步 - 任务名称
- 通知内容：已同步文件数/总文件数、传输速率、剩余时间
- 通知进度条：展示百分比进度
- 通知按钮：暂停、取消
- 通知点击：跳转至同步监控Tab

**生命周期管理**
- 同步开始时，调用startForeground启动前台服务
- 同步完成或取消时，调用stopForeground停止前台服务
- 服务onDestroy时，确保清理所有资源和连接

### 4.3 数据持久化方案

#### 4.3.1 Room数据库表设计

**核心表清单**
| 表名 | 用途 | 关键索引 |
|------|------|---------|
| SambaUser | 存储Samba用户配置 | userId(主键) |
| SyncTask | 存储同步任务配置 | taskId(主键)、associatedUserId(外键) |
| FileSnapshot | 存储文件快照 | taskId+filePath(联合主键) |
| TransferTask | 存储断点续传任务 | taskId(主键) |
| SyncHistory | 存储同步历史记录 | recordId(主键)、taskId(索引)、startTime(索引) |
| SyncLog | 存储同步日志 | logId(主键)、taskId(索引)、timestamp(索引) |
| FileOperationLog | 存储文件操作日志 | logId(主键)、userId(索引)、timestamp(索引) |

**外键关系**
- SyncTask.associatedUserId 外键关联 SambaUser.userId，级联删除
- FileSnapshot.taskId 外键关联 SyncTask.taskId，级联删除
- SyncHistory.taskId 外键关联 SyncTask.taskId，级联更新

#### 4.3.2 EncryptedSharedPreferences使用

**存储内容**
- Samba用户密码密文
- 全局设置配置项
- 应用启动次数、首次安装时间等元数据

**MasterKey配置**
- 密钥别名：samba_sync_master_key
- 密钥规格：AES256_GCM
- 用户认证要求：无（避免生物识别依赖）
- 密钥有效期：无限期

**读写操作**
- 写入：使用edit方法，调用putString存储密文，commit提交
- 读取：使用getString方法，传入key和默认值
- 删除：使用edit方法，调用remove删除key，commit提交

### 4.4 权限适配方案

#### 4.4.1 存储权限适配

**安卓10及以下**
- 申请READ_EXTERNAL_STORAGE和WRITE_EXTERNAL_STORAGE权限
- 运行时动态申请，使用ActivityResultContracts.RequestMultiplePermissions

**安卓11及以上（分区存储）**
- 默认使用应用私有目录（无需权限）
- 若需访问共享存储，使用MediaStore API
- 若需访问任意目录，申请MANAGE_EXTERNAL_STORAGE权限（需引导用户至设置页面手动授权）

#### 4.4.2 网络权限
- 在AndroidManifest.xml中声明INTERNET权限
- 声明ACCESS_NETWORK_STATE权限，用于检测网络类型
- 声明ACCESS_WIFI_STATE权限，用于判断WiFi连接状态

#### 4.4.3 后台运行权限
- 声明FOREGROUND_SERVICE权限
- 安卓12及以上，声明FOREGROUND_SERVICE_DATA_SYNC前台服务类型
- 引导用户关闭电池优化，防止应用被系统限制后台活动

#### 4.4.4 通知权限
- 安卓13及以上，运行时申请POST_NOTIFICATIONS权限
- 创建通知渠道（NotificationChannel），设置重要性级别为HIGH，确保通知可见

## 五、边缘场景处理策略

### 5.1 网络异常处理

| 异常场景 | 检测方式 | 处理策略 |
|---------|---------|---------|
| 网络连接中断 | 捕获IOException | 暂停同步任务，保存当前进度，展示"网络中断"状态，等待网络恢复后自动重试 |
| 网络切换（WiFi→移动） | 监听ConnectivityManager回调 | 若配置仅WiFi同步，暂停任务并提示用户；若允许移动网络，弹窗确认后继续 |
| 连接超时 | 设置Socket超时参数 | 重试3次，间隔30秒，仍失败则标记任务失败，记录错误日志 |
| DNS解析失败 | 捕获UnknownHostException | 提示用户检查服务器地址，提供重新配置入口 |

### 5.2 存储空间处理

**本地空间不足**
- 同步前检查：调用StatFs获取可用空间，与待下载文件总大小对比
- 空间不足时：弹窗提示剩余空间和所需空间，终止同步，引导用户清理空间
- 同步中空间不足：捕获IOException，暂停任务，提示用户清理后手动继续

**远端空间不足**
- 上传前检查：通过SmbFile的getDiskFreeSpace方法获取可用空间
- 空间不足时：弹窗提示，终止同步，建议用户清理服务器空间
- 同步中空间不足：捕获SmbException，暂停任务，记录失败文件列表

### 5.3 权限异常处理

| 异常场景 | 检测方式 | 处理策略 |
|---------|---------|---------|
| 本地文件无读取权限 | 捕获AccessDeniedException | 跳过该文件，记录日志，继续同步其他文件 |
| 本地目录无写入权限 | 捕获AccessDeniedException | 终止任务，提示用户检查应用权限配置 |
| Samba账号无读取权限 | 捕获SmbAuthException | 提示用户账号权限不足，引导重新配置用户 |
| Samba账号无写入权限 | 捕获SmbAuthException | 同上 |
| Samba账号密码错误 | 捕获SmbAuthException | 弹窗提示密码错误，提供重新输入入口 |

### 5.4 文件占用处理

**本地文件被占用**
- 场景：其他应用正在读写该文件
- 检测：捕获FileSystemException或IOException
- 处理：跳过该文件，标记为"文件占用"，记录日志，同步完成后展示占用文件列表，提供手动重试按钮

**远端文件被锁定**
- 场景：Samba服务器端文件被其他客户端锁定
- 检测：捕获SmbException（错误码STATUS_SHARING_VIOLATION）
- 处理：同上

### 5.5 数据一致性保障

**上传失败回滚**
- 上传完成后，对比远端文件MD5与本地文件MD5
- 若不一致，删除远端不完整文件，标记上传失败
- 下次同步时重新上传

**下载失败回滚**
- 下载完成后，对比本地文件MD5与远端文件MD5
- 若不一致，删除本地不完整文件，标记下载失败
- 下次同步时重新下载

**原子性操作保障**
- 文件重命名操作：先重命名为临时名称，确认成功后再重命名为目标名称
- 文件删除操作：双向同步时，先记录删除操作至数据库，确认对端删除成功后再提交本地删除

## 六、用户界面设计规范

### 6.1 导航结构

**底部导航栏（BottomNavigationView）**
- Tab1图标：日历图标，标签"任务管理"
- Tab2图标：用户组图标，标签"用户配置"
- Tab3图标：文件夹图标，标签"文件浏览"
- Tab4图标：进度条图标，标签"同步监控"
- Tab5图标：设置齿轮图标，标签"设置"

**页面跳转规则**
- 点击Tab直接切换Fragment，无过场动画
- 新建/编辑配置使用全屏Dialog或新Activity
- 文件详情、日志详情使用BottomSheetDialog

### 6.2 核心页面布局

#### 6.2.1 同步任务管理页面

**顶部操作栏**
- 左侧：页面标题"同步任务"
- 右侧：搜索图标、筛选图标、新建任务按钮（悬浮操作按钮FAB）

**任务列表项布局**
- 第一行：任务名称（粗体）、状态标签（成功/失败/待执行，彩色圆角标签）
- 第二行：关联用户别名、同步方向图标+文字
- 第三行：最近同步时间、同步文件数统计
- 右侧：更多操作按钮（三点菜单）

**空状态**
- 图标：空文件夹图标
- 文字：暂无同步任务，点击右下角新建任务
- 按钮：立即新建

#### 6.2.2 Samba用户配置页面

**列表项布局**
- 第一行：用户别名（粗体）、启用状态开关
- 第二行：服务器地址+端口、登录账号
- 第三行：最近测试时间、测试结果（成功显示绿色勾，失败显示红色叉）
- 右侧：测试连接按钮、更多操作按钮

**编辑表单字段**
- 用户别名：单行文本输入框，必填
- 服务器地址：单行文本输入框，必填，提示"IP或域名"
- 端口：数字输入框，默认445
- 匿名访问：开关控件，开启后隐藏账号密码字段
- 登录账号：单行文本输入框，非匿名时必填
- 密码：密码输入框，显示/隐藏切换按钮
- 默认共享路径：单行文本输入框，可选，占位符"/share/folder"

#### 6.2.3 Samba文件浏览页面

**顶部操作栏**
- 左侧：用户选择下拉框（Spinner）
- 右侧：视图切换按钮（列表/网格）、刷新按钮

**导航栏**
- 面包屑导航：根目录 > 文件夹1 > 文件夹2，点击可跳转
- 返回上一级按钮

**文件列表项**
- 图标：根据文件类型显示不同图标（文件夹/文档/图片/视频/其他）
- 文件名：第一行显示，长文件名省略号截断
- 文件信息：第二行显示大小+修改时间
- 操作按钮：长按或点击更多按钮显示操作菜单（下载/删除/重命名/详情）

**底部操作栏**
- 批量选择时显示：已选择数量、全选按钮、取消按钮、批量下载按钮、批量删除按钮

#### 6.2.4 同步监控页面

**运行中任务区域**
- 区域标题："运行中任务"，右侧显示任务数量
- 卡片式布局，每个任务一张卡片

**任务卡片内容**
- 标题行：任务名称、状态标签（扫描中/同步中/暂停中）
- 信息行：关联用户、同步方向、同步目录
- 扫描进度条：显示已扫描文件数/总文件数
- 同步进度条：显示百分比、已同步字节数/总字节数
- 实时信息：传输速率、剩余时间
- 操作按钮：暂停/继续、取消

**历史记录区域**
- 区域标题："历史记录"，右侧筛选按钮
- 列表项布局：任务名称、完成时间、总文件数、成功/失败统计、耗时
- 点击展开详情：显示冲突处理记录、失败文件列表

**空状态**
- 运行中任务为空：显示"当前无运行中任务"
- 历史记录为空：显示"暂无历史记录"

#### 6.2.5 设置与日志页面

**设置区域（分组卡片）**
- 同步规则默认值分组：冲突处理策略、删除同步开关、增量同步开关
- 网络配置分组：仅WiFi同步开关、移动网络提醒开关、连接超时设置
- 通知配置分组：各类通知开关（同步开始/完成/失败/冲突）
- 存储配置分组：日志保留天数、自动清理缓存开关、手动清理按钮

**日志管理区域**
- 标签切换：同步日志、文件操作日志、错误日志
- 用户筛选下拉框
- 时间范围筛选
- 日志列表：时间戳、日志内容摘要、查看详情按钮
- 底部操作按钮：导出日志、清空日志

### 6.3 Material Design 3适配

**颜色系统**
- 主色调：采用动态颜色方案，跟随系统壁纸颜色（安卓12+）
- 状态颜色：成功使用绿色、失败使用红色、警告使用橙色、中性使用灰色

**组件使用**
- 按钮：主要操作使用FilledButton、次要操作使用OutlinedButton、文本操作使用TextButton
- 卡片：使用ElevatedCard展示列表项，阴影高度2dp
- 输入框：使用OutlinedTextField，聚焦时边框颜色变化
- 开关：使用Switch组件，显示打开/关闭状态

**深色模式适配**
- 自动跟随系统深色模式设置
- 所有颜色使用主题颜色引用，避免硬编码
- 图标提供深色模式变体

## 七、性能优化策略

### 7.1 文件扫描优化

**分批异步扫描**
- 扫描线程池：使用Dispatchers.IO，限制最大并发数为4
- 目录队列：使用Channel实现生产者-消费者模式，避免递归调用栈溢出
- 扫描策略：优先扫描浅层目录，深层目录延迟扫描
- 进度上报：每扫描100个文件，上报一次进度

**目录结构缓存**
- 缓存策略：将最近访问的目录文件列表缓存至内存（LruCache，最大100个目录）
- 缓存失效：文件操作（上传/下载/删除/重命名）后，清除对应目录缓存
- 缓存命中：再次访问相同目录时，优先从缓存读取，同时后台刷新

### 7.2 文件传输优化

**分块传输**
- 分块大小：根据文件大小动态调整（小文件不分块，大文件5MB每块）
- 并发传输：同时最多3个文件并发传输
- 流式处理：边读取边写入，避免大文件占用大量内存
- 缓冲区设置：使用8KB缓冲区，平衡内存占用和传输效率

**连接复用**
- 连接池管理：复用已建立的Samba连接，避免重复握手
- 心跳保持：定期发送心跳包，保持连接活跃
- 空闲回收：超过5分钟未使用的连接自动关闭

### 7.3 UI渲染优化

**列表性能**
- RecyclerView：所有列表使用RecyclerView，复用ViewHolder
- DiffUtil：列表更新使用DiffUtil计算差异，减少无效刷新
- 分页加载：历史记录、日志列表采用分页加载，每页20条

**防抖处理**
- 进度更新：使用Flow的debounce操作符，500ms防抖
- 搜索输入：使用debounce延迟300ms触发搜索
- 文件列表刷新：限制刷新频率，最快1秒刷新一次

**图片加载**
- 使用Glide加载文件缩略图
- 设置内存缓存和磁盘缓存
- 图片尺寸限制：缩略图最大256x256

### 7.4 内存优化

**大文件处理**
- 避免一次性加载整个文件至内存
- 使用流式读写，边读边写
- 及时关闭流，释放资源

**数据库查询**
- 避免查询大量数据一次性加载至内存
- 使用分页查询（LIMIT + OFFSET）
- 查询结果使用Flow，按需消费

**缓存管理**
- 图片缓存：限制最大缓存大小为100MB
- 目录缓存：限制最大缓存条目为100个
- 定期清理：应用后台时，清理非必要缓存

## 八、测试策略

### 8.1 功能测试用例

| 测试模块 | 测试场景 | 预期结果 |
|---------|---------|---------|
| 用户配置 | 新建用户并测试连接 | 连接成功，显示绿色勾 |
| | 输入错误密码测试 | 提示密码错误 |
| | 导出导入用户配置 | 导入后配置一致，密码需重新输入 |
| 文件浏览 | 切换用户加载文件列表 | 正确显示对应用户目录文件 |
| | 上传100MB大文件 | 显示进度条，支持暂停继续，上传成功 |
| | 断网后恢复上传 | 自动从断点位置继续上传 |
| 同步任务 | 创建双向同步任务 | 保存成功，任务列表显示 |
| | 设置冲突策略为"保留两者" | 冲突文件双方均保留，自动重命名 |
| | 关闭删除同步开关 | 本地删除文件后，远端文件不删除 |
| | 定时同步触发 | 到达设定时间后，自动启动同步 |
| 同步监控 | 手动触发同步任务 | 监控页面实时显示进度 |
| | 同步过程中暂停 | 任务暂停，进度保持，可继续 |
| | 查看历史记录详情 | 显示完整统计信息和冲突记录 |
| 日志管理 | 导出同步日志 | 生成TXT文件，内容完整 |
| | 设置日志保留7天 | 7天前日志自动清理 |

### 8.2 边缘场景测试

| 测试场景 | 模拟方法 | 预期结果 |
|---------|---------|---------|
| 网络中断 | 同步过程中关闭WiFi | 任务暂停，显示"网络中断"，恢复后自动重试 |
| 本地空间不足 | 下载超过剩余空间的文件 | 同步前检测并提示，终止下载 |
| 远端空间不足 | 上传超过服务器剩余空间的文件 | 上传失败，提示空间不足 |
| 账号密码错误 | 同步时修改服务器端密码 | 连接失败，提示重新验证账号 |
| 文件被占用 | 本地文件被其他应用打开 | 跳过该文件，记录日志，继续其他文件 |
| 应用进程被杀 | 后台同步时强制停止应用 | WorkManager重启任务，继续同步 |
| 系统重启 | 定时任务未执行时重启设备 | 系统启动后，WorkManager恢复任务调度 |

### 8.3 兼容性测试

**测试设备覆盖**
- 安卓8.0设备（存储权限旧模型）
- 安卓10设备（分区存储过渡期）
- 安卓11及以上设备（强制分区存储）
- 安卓13及以上设备（通知权限需申请）

**Samba服务器兼容性**
- Windows Server 2016（SMB3.0）
- Windows Server 2019（SMB3.1.1）
- Samba Linux服务器（SMB2/SMB3）
- 群晖NAS（SMB2/SMB3）

### 8.4 性能测试

| 测试指标 | 测试方法 | 目标值 |
|---------|---------|-------|
| 文件扫描速度 | 扫描包含10000个文件的目录 | 完成时间<30秒 |
| 文件传输速度 | 上传下载100MB文件 | 接近网络带宽上限（WiFi 5GHz，期望>50MB/s）|
| 内存占用 | 同步1GB文件时监控内存 | 峰值内存<200MB |
| 应用启动速度 | 冷启动至首屏显示 | <2秒 |
| UI流畅度 | 滑动列表时FPS监控 | 维持60FPS |

## 九、安全与隐私

### 9.1 数据加密

**传输层加密**
- Samba协议本身支持SMB3加密传输
- 优先协商SMB3.1.1版本，启用AES-128-GCM加密
- 若服务器不支持，降级至SMB2，提示用户传输未加密

**存储层加密**
- 密码使用EncryptedSharedPreferences，AES256-GCM加密
- 数据库文件使用SQLCipher加密（可选，需评估性能影响）
- 日志文件不记录密码明文

### 9.2 权限最小化

**申请权限清单**
- 必需权限：网络访问、前台服务、通知
- 可选权限：存储访问（用户主动选择同步目录时申请）
- 不申请：联系人、位置、相机、麦克风等无关权限

**权限申请时机**
- 首次使用相关功能时申请，非启动时全部申请
- 被拒绝后，提供权限说明和引导页面

### 9.3 敏感信息处理

**日志脱敏规则**
- 密码字段：显示为"***"
- IP地址：保留前两段，后两段替换为"*.*"
- 文件路径：仅记录文件名，路径中的用户名替换为"[USER]"

**错误上报**
- 若接入崩溃收集服务（如Bugly），确保不上报密码等敏感信息
- 堆栈信息中的字符串参数需脱敏

## 十、项目交付清单

### 10.1 源码交付物

| 交付物名称 | 说明 |
|-----------|------|
| 完整安卓项目源码 | 包含所有Kotlin代码、资源文件、配置文件 |
| Gradle配置文件 | build.gradle、settings.gradle、依赖版本管理 |
| 第三方依赖库 | JCIFS-NG、Room、Hilt、WorkManager、Glide等 |
| 资源文件 | 图标、字符串、布局文件、主题配置 |

### 10.2 文档交付物

| 文档名称 | 内容 |
|---------|------|
| 核心代码注释 | 加密存储实现、同步引擎逻辑、冲突解决算法、进度计算方法 |
| 测试用例文档 | Samba服务器配置示例、同步规则测试步骤、冲突文件模拟方法 |
| 部署指南 | 开发环境配置、依赖库安装、打包签名流程 |
| 用户手册 | 功能使用说明、常见问题解答 |

### 10.3 测试交付物

| 交付物名称 | 说明 |
|-----------|------|
| APK测试包 | Debug版本和Release版本 |
| 测试报告 | 功能测试结果、边缘场景测试结果、兼容性测试结果、性能测试结果 |
| 已知问题清单 | 当前版本存在的问题、解决方案或规避方法 |

## 十一、任务拆解与优先级

### 11.1 子任务清单

| 任务编号 | 任务名称 | 优先级 | 预估工作量 | 依赖关系 |
|---------|---------|-------|-----------|---------|
| Task-1 | 项目框架搭建 | P0 | 3天 | 无 |
| Task-2 | Samba用户配置模块 | P0 | 5天 | Task-1 |
| Task-3 | Samba文件浏览模块 | P1 | 7天 | Task-2 |
| Task-4 | 同步任务管理模块 | P0 | 8天 | Task-2 |
| Task-5 | 同步引擎核心逻辑 | P0 | 10天 | Task-4 |
| Task-6 | 同步监控模块 | P1 | 5天 | Task-5 |
| Task-7 | 设置与日志模块 | P2 | 4天 | Task-1 |
| Task-8 | 后台任务与通知 | P1 | 4天 | Task-5 |
| Task-9 | 权限适配与优化 | P1 | 3天 | Task-1 |
| Task-10 | 全流程测试与修复 | P0 | 7天 | 所有任务 |

### 11.2 里程碑规划

| 里程碑 | 完成标志 | 预计时间 |
|-------|---------|---------|
| M1: 核心框架完成 | Task-1完成，项目可编译运行 | 第1周 |
| M2: 基础功能完成 | Task-2、Task-4完成，可配置用户和任务 | 第3周 |
| M3: 同步功能完成 | Task-5完成，可执行基础同步 | 第5周 |
| M4: 完整功能交付 | Task-3、Task-6、Task-7、Task-8、Task-9完成 | 第7周 |
| M5: 测试通过发布 | Task-10完成，生成正式APK | 第8周 |

## 十二、技术风险与应对

### 12.1 风险识别

| 风险项 | 风险等级 | 影响 | 应对策略 |
|-------|---------|------|---------|
| JCIFS-NG兼容性问题 | 高 | 部分Samba服务器连接失败 | 提前测试主流Samba版本，准备降级方案 |
| 后台任务被系统杀死 | 中 | 定时同步无法执行 | 引导用户关闭电池优化，使用前台服务 |
| 大文件同步内存溢出 | 中 | 应用崩溃 | 采用流式处理，限制缓冲区大小 |
| 权限申请被拒绝 | 低 | 功能不可用 | 提供权限说明和引导页面 |
| 网络环境复杂导致连接失败 | 中 | 用户体验差 | 提供详细错误提示和排查指引 |

### 12.2 技术难点

**难点1：冲突文件的精确识别**
- 挑战：不同系统文件修改时间精度不同，MD5计算耗时
- 解决方案：容忍2秒时间差，大文件跳过MD5计算，仅对比大小和时间

**难点2：断点续传的可靠性**
- 挑战：网络中断时确保已传输数据不丢失
- 解决方案：每完成一个分块写入后立即刷新缓冲区，数据库记录进度

**难点3：后台同步的持久性**
- 挑战：安卓系统对后台任务限制严格
- 解决方案：使用WorkManager + 前台服务 + 电池优化白名单

**难点4：多任务并发同步的资源管理**
- 挑战：多个任务同时执行可能导致连接池耗尽、内存不足
- 解决方案：限制最大并发任务数为3，连接池统一管理

## 十三、后续迭代方向

### 13.1 版本规划

**V1.0（MVP版本）**
- 核心功能：用户配置、文件浏览、同步任务、同步监控、基础设置

**V1.1（体验优化版本）**
- 新增：文件预览（图片、视频、文档）
- 优化：同步速度提升、UI动画优化

**V1.2（高级功能版本）**
- 新增：多账号同时同步、任务优先级设置、同步速度限制
- 新增：WebDAV协议支持

**V2.0（企业版本）**
- 新增：团队协作功能、权限管理、审计日志
- 新增：云端配置同步、多设备协同

### 13.2 技术演进

**性能优化方向**
- 引入增量差异算法（rsync算法），减少传输数据量
- 使用多线程并发上传分块，提升大文件传输速度
- 引入本地文件索引数据库，加速扫描速度

**功能扩展方向**
- 支持FTP/FTPS协议
- 支持云存储服务（阿里云OSS、腾讯云COS等）
- 支持文件版本管理，保留历史版本

**架构优化方向**
- 引入Jetpack Compose重构UI层
- 引入Kotlin Multiplatform，支持iOS平台
- 引入模块化架构，拆分独立功能模块

---

**设计文档版本**：V1.0
**最后更新时间**：2025年
**文档状态**：待评审
