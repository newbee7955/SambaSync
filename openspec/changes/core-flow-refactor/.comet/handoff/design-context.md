# Design Context for core-flow-refactor

> Generated: 2026-06-12
> Mode: default (context_compression: off)

## Source: proposal.md

### 问题背景 (Problem Context)
当前的同步任务创建流程繁琐，监控面板状态呈现不够直观。用户往往需要更高的操作效率和清晰的状态感知。此为整个 UI/UX 优化的第二步。

### 目标 (Goals)
- 优化同步任务创建流程（例如向导式配置或预设模板）。
- 提供更直观的全局同步状态监控 UI（例如悬浮进度条/速率面板）。

### 范围 (Scope)
- `dialog_task_edit` 或相关创建任务界面的重构。
- `sync_monitor` 相关的 Fragment 或 Activity 界面的重构。
- UI 交互与现存 ViewModel/业务接口的重新绑定。

### 非目标 (Non-Goals)
- 不增加底层的核心新功能（如新的调度规则，冲突解决引擎）。

### 关键未知项 (Key Unknowns)
- 现有任务配置数据结构的复杂度。
- 全局悬浮窗/悬浮进度条在 Android 各版本上的权限兼容性。

### 验收场景 (Acceptance Scenarios)
1. 用户可以更快速地根据预设或向导创建一个同步任务。
2. 正在进行中的同步进度可以在专门的面板上直观展示（包含速率、文件进度）。

---

## Source: design.md

### 架构决策 (Architecture Decisions)
- 依然保持现有的同步引擎（SambaSync 等）。
- 视图层将更解耦地与业务层结合，比如将一个复杂的长表单拆分为分步向导架构。

### 方案选型 (Technical Approach)
- **任务创建**：使用 ViewPager2 配合 Fragment，或者基于 RecyclerView 的表单结构，来实现向导式 (Wizard) 配置界面。
- **状态面板**：使用 BottomSheetDialogFragment 或在主 Activity 注入悬浮组件来提供全局同步速率和进度指示。

### 数据流 (Data Flow)
任务配置表单需要在向导多步之间共享一个草稿 ViewModel；全局状态面板需挂载到 Application scope 或 MainActivity scope 的 ViewModel 来持续订阅同步进度流。

---

## Source: tasks.md

- [ ] 任务 1: 分析并重构现有的任务配置弹窗或页面，设计向导式流程。
- [ ] 任务 2: 实现共享的配置 Draft ViewModel，支持多步验证与提交。
- [ ] 任务 3: 设计并实现全局同步状态监控面板（如 BottomSheet 样式）。
- [ ] 任务 4: 将同步内核的进度/速率状态流对接到全局监控面板。
- [ ] 任务 5: 全局测试配置和状态显示流程。
