---
comet_change: core-flow-refactor
role: technical-design
canonical_spec: openspec
---

# Core Flow Refactor - Technical Design

> Created: 2026-06-13
> Change: core-flow-refactor

## 1. Overview

### 1.1 Problem Statement

当前的同步任务创建流程繁琐，用户需要在一个长表单中填写 15+ 个配置项。监控面板状态呈现不够直观，用户难以快速了解当前同步进度和状态。

### 1.2 Goals

1. 优化同步任务创建流程，采用折叠卡片式布局，降低用户认知负担
2. 提供任务模板功能（内置 + 用户自定义），支持快速创建常用任务
3. 新增全局同步状态监控 BottomSheet，实时显示速率、进度和操作按钮

### 1.3 Non-Goals

- 不增加底层核心新功能（如新的调度规则、冲突解决引擎）
- 不修改同步引擎（SyncEngine、SyncWorker）
- 不引入 Jetpack Compose

---

## 2. Architecture

### 2.1 Component Overview

```
┌─────────────────────────────────────────────────────────────┐
│                      UI Layer                                │
├─────────────────────────────────────────────────────────────┤
│  TaskEditActivity          SyncMonitorBottomSheet           │
│  ├── CollapsibleCard       ├── SyncProgressView             │
│  ├── TemplateSelector      ├── QuickActionsBar              │
│  └── TaskFormFields        └── RecentHistoryList            │
├─────────────────────────────────────────────────────────────┤
│                    ViewModel Layer                           │
├─────────────────────────────────────────────────────────────┤
│  TaskEditViewModel         SyncMonitorViewModel (扩展)       │
│  └── 复用现有                ├── transferRate: Flow<Rate>   │
│                              └── currentFile: Flow<File>    │
├─────────────────────────────────────────────────────────────┤
│                    Data Layer (不变)                          │
├─────────────────────────────────────────────────────────────┤
│  SyncTaskRepository        TaskTemplateRepository (新增)     │
│  SambaUserRepository       └── 内置模板 + 用户模板           │
└─────────────────────────────────────────────────────────────┘
```

### 2.2 Data Flow

```
[User Action] → [Activity/Fragment] → [ViewModel] → [Repository] → [Room DB]
                      ↑                    ↓
                 [LiveData/Flow] ←────── [State]
```

---

## 3. Task Creation Refactor

### 3.1 Collapsible Card Layout

现有 `TaskEditActivity` 改为折叠卡片布局，四个分组：

| 卡片 | 默认状态 | 包含字段 |
|------|----------|----------|
| 基本信息 | 展开 | 任务名称、关联用户、快速模板 |
| 路径配置 | 展开 | 本地文件夹、远程文件夹 |
| 同步选项 | 折叠 | 同步方向、冲突策略、比对策略、删除同步开关、增量同步开关 |
| 触发模式 | 折叠 | 触发模式、定时配置、文件过滤规则 |

### 3.2 CollapsibleCardView Implementation

```kotlin
/**
 * 可折叠卡片控件
 */
class CollapsibleCardView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : MaterialCardView(context, attrs, defStyleAttr) {

    private var isExpanded: Boolean = true
    private val headerView: View
    private val contentView: ViewGroup
    private val expandIcon: ImageView

    fun setTitle(title: String)
    fun setContentView(view: View)
    fun setExpanded(expanded: Boolean, animate: Boolean = true)
    fun toggle()
}
```

### 3.3 Template System

#### 3.3.1 Data Model

```kotlin
@Entity(tableName = "task_templates")
data class TaskTemplate(
    @PrimaryKey val templateId: String,
    val templateName: String,
    val isBuiltIn: Boolean,
    val syncDirection: SyncDirection,
    val conflictStrategy: ConflictStrategy,
    val compareStrategy: FileCompareStrategy,
    val deleteSyncEnabled: Boolean,
    val incrementalSyncEnabled: Boolean,
    val fileFilterRules: String?,  // JSON
    val createdAt: Long
)
```

#### 3.3.2 Built-in Templates

| 模板名 | 同步方向 | 冲突策略 | 其他配置 |
|--------|----------|----------|----------|
| 照片备份 | REMOTE_TO_LOCAL | PREFER_NEWER | 包含 .jpg/.png/.heic |
| 文档同步 | BIDIRECTIONAL | PREFER_NEWER | 包含 .doc/.pdf/.txt |
| 全量镜像 | LOCAL_TO_REMOTE | PREFER_LOCAL | 删除同步开启 |

#### 3.3.3 TemplateManager

```kotlin
@Singleton
class TaskTemplateManager @Inject constructor(
    private val templateDao: TaskTemplateDao
) {
    fun getBuiltInTemplates(): List<TaskTemplate>
    fun getUserTemplates(): Flow<List<TaskTemplate>>
    fun applyTemplate(template: TaskTemplate, draft: SyncTaskDraft): SyncTaskDraft
    suspend fun saveAsTemplate(task: SyncTask, name: String)
    suspend fun deleteTemplate(templateId: String)
}
```

---

## 4. Global Monitor BottomSheet

### 4.1 UI Structure

```
┌─────────────────────────────────────────────────────┐
│ 🔄 同步监控                              [× 关闭]   │
├─────────────────────────────────────────────────────┤
│  正在同步: 照片备份任务                              │
│  ━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━   │
│  ████████████████████████████░░░░░░░░░░░░░░░░  67%  │
│                                                     │
│  📊 速率: 12.5 MB/s    📦 已传输: 1.2 GB / 1.8 GB   │
│  📄 当前: IMG_2024_0612.jpg                         │
│  📋 队列: 剩余 23 个文件                             │
│                                                     │
├─────────────────────────────────────────────────────┤
│  [⏸ 暂停]  [⏹ 取消]  [➕ 新建任务]  [📋 查看详情]   │
├─────────────────────────────────────────────────────┤
│  最近同步                                           │
│  ├─ 文档同步     ✅ 成功    10:30                   │
│  ├─ 全量镜像     ❌ 失败    昨天                     │
│  └─ 照片备份     ✅ 成功    2天前                    │
└─────────────────────────────────────────────────────┘
```

### 4.2 ViewModel Extension

```kotlin
// SyncMonitorViewModel 扩展
class SyncMonitorViewModel @Inject constructor(
    private val syncTaskRepository: SyncTaskRepository,
    private val workManager: WorkManager,
    private val logRepository: LogRepository
) : ViewModel() {

    // 现有
    val runningTasks: StateFlow<List<TaskProgress>>

    // 新增
    val transferRate: StateFlow<TransferRate>
    val currentTransferringFile: StateFlow<String?>
    val remainingFileCount: StateFlow<Int>
    val recentHistory: StateFlow<List<SyncLog>>

    // 新增：速率计算
    private fun calculateTransferRate(progressUpdates: List<ProgressUpdate>): TransferRate
}

data class TransferRate(
    val bytesPerSecond: Long,
    val totalTransferred: Long,
    val totalSize: Long,
    val formattedRate: String,  // "12.5 MB/s"
    val formattedProgress: String  // "1.2 GB / 1.8 GB"
)
```

### 4.3 Show Mode Configuration

```kotlin
// SharedPreferences 存储
object MonitorPreferences {
    private const val KEY_SHOW_MODE = "monitor_show_mode"

    var showMode: MonitorShowMode
        get() = MonitorShowMode.valueOf(
            prefs.getString(KEY_SHOW_MODE, MonitorShowMode.MANUAL.name)!!
        )
        set(value) = prefs.edit()
            .putString(KEY_SHOW_MODE, value.name)
            .apply()

    enum class MonitorShowMode {
        MANUAL,       // 仅手动触发
        AUTO_ON_SYNC, // 有同步任务时自动弹出
        CONFIGURABLE  // 用户可配置上述行为
    }
}
```

### 4.4 BottomSheet Implementation

```kotlin
class SyncMonitorBottomSheet : BottomSheetDialogFragment() {

    private var _binding: BottomSheetSyncMonitorBinding? = null
    private val binding get() = _binding!!
    private val viewModel: SyncMonitorViewModel by activityViewModels()

    override fun onCreateView(...): View
    override fun onViewCreated(...)

    private fun observeViewModel() {
        // 观察运行任务
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.runningTasks.collect { tasks ->
                updateRunningTasksUI(tasks)
            }
        }

        // 观察传输速率
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.transferRate.collect { rate ->
                binding.tvTransferRate.text = rate.formattedRate
                binding.progressBar.progress = rate.progressPercent
            }
        }

        // 观察最近历史
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.recentHistory.collect { history ->
                historyAdapter.submitList(history.take(3))
            }
        }
    }
}
```

---

## 5. Implementation Tasks

### Phase 1: Collapsible Card Refactor

1. **Create CollapsibleCardView**
   - 自定义控件，支持展开/折叠动画
   - 处理配置变更时的状态保存

2. **Refactor TaskEditActivity Layout**
   - 将现有表单拆分为四个折叠卡片
   - 保持现有 ViewModel 和数据绑定

3. **Add Template Selector**
   - 在「基本信息」卡片添加模板下拉
   - 实现模板应用逻辑

### Phase 2: Template System

4. **Create TaskTemplate Entity and DAO**
   - 新建 Room 表 `task_templates`
   - 实现 CRUD 操作

5. **Implement TaskTemplateManager**
   - 内置模板初始化
   - 模板应用/保存/删除逻辑

6. **Add "Save as Template" Feature**
   - 在任务保存成功后弹出选项
   - 输入模板名称并保存

### Phase 3: Monitor BottomSheet

7. **Create SyncMonitorBottomSheet**
   - 实现 BottomSheet 布局
   - 数据绑定与 ViewModel 观察

8. **Extend SyncMonitorViewModel**
   - 添加速率计算逻辑
   - 添加当前文件和剩余文件数

9. **Add Quick Actions**
   - 暂停/取消/新建任务/查看详情按钮
   - 与现有逻辑集成

10. **Implement Show Mode Configuration**
    - 设置页面添加监控面板触发方式选项
    - SharedPreferences 存储

---

## 6. Testing Strategy

### 6.1 Unit Tests

| 组件 | 测试内容 |
|------|----------|
| TaskTemplateManager | 模板加载、应用、保存、删除 |
| SyncMonitorViewModel | 速率计算、状态转换 |
| CollapsibleCardView | 展开/折叠状态管理 |

### 6.2 Integration Tests

| 场景 | 测试内容 |
|------|----------|
| 任务创建流程 | 填写 → 验证 → 保存 → 模板应用 |
| 监控面板绑定 | WorkManager → ViewModel → UI |

### 6.3 UI Tests (Espresso)

| 场景 | 测试内容 |
|------|----------|
| 折叠卡片交互 | 点击标题展开/折叠 |
| BottomSheet 显示 | 手动触发、自动触发 |
| 模板自动填充 | 选择模板后字段自动填充 |

### 6.4 Edge Cases

- 无同步任务时 BottomSheet 显示空状态
- 多个同步任务同时运行时显示列表
- 网络中断时速率显示为 0
- 模板不存在时回退到默认值
- 配置变更时折叠状态保持

---

## 7. Risk Assessment

| 风险 | 影响 | 缓解措施 |
|------|------|----------|
| 折叠卡片状态丢失 | 中 | 在 onSaveInstanceState 中保存状态 |
| 多任务同时同步 | 中 | BottomSheet 支持任务列表，可切换查看 |
| 速率计算不准确 | 低 | 使用时间窗口平滑算法 |
| BottomSheet 与键盘冲突 | 低 | 设置 adjustResize 模式 |

---

## 8. File Changes Summary

### New Files

```
app/src/main/java/com/sambasync/tool/
├── ui/
│   ├── common/
│   │   └── CollapsibleCardView.kt          # 可折叠卡片控件
│   └── monitor/
│       └── SyncMonitorBottomSheet.kt       # 监控面板 BottomSheet
├── data/
│   ├── local/
│   │   └── dao/
│   │       └── TaskTemplateDao.kt          # 模板 DAO
│   └── model/
│       └── TaskTemplate.kt                  # 模板实体
├── core/
│   └── template/
│       └── TaskTemplateManager.kt          # 模板管理器
└── ui/tasks/
    └── TaskTemplateSelectorView.kt         # 模板选择器
```

### Modified Files

```
app/src/main/java/com/sambasync/tool/
├── ui/tasks/
│   ├── TaskEditActivity.kt                 # 重构为折叠卡片
│   └── TaskEditViewModel.kt                # 新增模板支持
├── ui/monitor/
│   └── SyncMonitorViewModel.kt             # 扩展速率/历史
├── data/local/
│   └── AppDatabase.kt                      # 新增 task_templates 表
└── ui/settings/
    └── SettingsFragment.kt                 # 新增监控触发方式设置
```

---

## 9. Dependencies

无需新增第三方依赖。使用现有：
- Material Design 3 (MaterialCardView, BottomSheetDialogFragment)
- Room (新增表)
- Hilt (依赖注入)
- Coroutines + Flow (响应式数据)
