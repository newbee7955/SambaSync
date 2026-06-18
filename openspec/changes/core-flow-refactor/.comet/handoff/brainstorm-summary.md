# Brainstorm Summary

- Change: core-flow-refactor
- Date: 2026-06-13

## 确认的技术方案

**方案 A：渐进式重构**

### 任务创建改造
- 将现有 `TaskEditActivity` 改为折叠卡片布局
- 四个分组：基本信息、路径配置、同步选项、触发模式
- 默认展开前两个，后两个折叠
- 新增模板系统（3 个内置模板 + 用户自定义模板）

### 全局监控面板
- 新增 `SyncMonitorBottomSheet` 组件
- 显示内容：速率进度、文件详情、快速操作按钮、最近历史
- 触发方式可配置（手动/自动弹出/用户配置）

## 关键取舍与风险

### 取舍
1. **保留现有 Activity 结构** vs ViewPager2 向导
   - 选择保留，减少改动范围
2. **BottomSheet vs 悬浮窗**
   - 选择 BottomSheet，实现简单，无权限问题
3. **View 系统 vs Compose**
   - 选择 View 系统，避免引入新技术栈

### 风险
1. **折叠卡片状态管理**：需处理配置变更时的状态保存
2. **多任务同时同步**：BottomSheet 需支持列表显示
3. **实时速率计算**：依赖 SyncWorker 的进度更新频率

## 测试策略

### 单元测试
- TaskTemplateManager 模板逻辑
- SyncMonitorViewModel 速率计算

### 集成测试
- 任务创建流程
- 监控面板数据绑定

### UI 测试
- 折叠卡片交互
- BottomSheet 显示/隐藏
- 模板自动填充

### 边界条件
- 无同步任务时的空状态
- 多任务同时运行
- 网络中断处理
- 模板不存在回退

## Spec Patch

无 delta spec 变更。原 OpenSpec proposal/design/tasks 已涵盖所需范围。
