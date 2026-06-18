# Design for Core Flow Refactor

## 架构决策 (Architecture Decisions)
- 依然保持现有的同步引擎（SambaSync 等）。
- 视图层将更解耦地与业务层结合，比如将一个复杂的长表单拆分为分步向导架构。

## 方案选型 (Technical Approach)
- **任务创建**：使用 ViewPager2 配合 Fragment，或者基于 RecyclerView 的表单结构，来实现向导式 (Wizard) 配置界面。
- **状态面板**：使用 BottomSheetDialogFragment 或在主 Activity 注入悬浮组件来提供全局同步速率和进度指示。

## 数据流 (Data Flow)
任务配置表单需要在向导多步之间共享一个草稿 ViewModel；全局状态面板需挂载到 Application scope 或 MainActivity scope 的 ViewModel 来持续订阅同步进度流。
