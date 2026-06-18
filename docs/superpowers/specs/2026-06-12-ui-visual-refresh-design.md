---
comet_change: ui-visual-refresh
role: technical-design
canonical_spec: openspec
---

# Design for UI Visual Refresh

## 架构决策 (Architecture Decisions)
- **动态主题集成**: 引入 Material You 动态取色。通过 `DynamicColors.applyToActivitiesIfAvailable`，让应用主题颜色完全交由系统接管，实现与 Android 12+ 设备的深度融合。
- **资源规范化**: 抛弃传统直接定义 HEX 颜色的方式。所有的背景和交互反馈将依赖于 Material 3 提供的主题属性（如 `?attr/colorSurface`, `?attr/colorPrimaryContainer`）。

## 方案选型 (Technical Approach)
1. **全局主题适配**
   - 在 `SambaSyncApplication.kt` 层面初始化 `DynamicColors`。
   - 优化 `themes.xml` 与 `colors.xml`，清理已不再使用的老旧静态品牌色值。
   - 调整语义颜色（如成功状态、警告状态）在动态取色下的表现，优先复用 Material 3 的 `Custom Colors` 方案（如映射至 `Tertiary` 等不易与主色冲突的辅助色）。

2. **视图规范化**
   - 改写现有的 `bg_status_*.xml` 样式表，不再使用 `android:color="#HEX"`，而是绑定对应的动态颜色 `?attr/colorErrorContainer`。
   - 将现有零散的圆角尺寸（在 `dimens.xml` 中）替换成 Material Design 的形状外观机制 `ShapeAppearanceOverlay`。确保所有卡片 (`MaterialCardView`)、对话框 (`MaterialAlertDialog`) 以及按钮 (`MaterialButton`) 有着统一且平滑的圆角视觉。

3. **微交互动效**
   - ** AnimatedVectorDrawable **: 手写一组基于 `VectorDrawable` 的原生矢量动画（例如 `ic_sync_animated.xml`），提供在任务执行时的平滑旋转与呼吸动画。
   - **水波纹反馈**: 检查并全局应用 `?attr/selectableItemBackground` 以保证可点击元素的触摸反馈不丢失。

## 数据流 (Data Flow)
UI 交互逻辑完全不改动原有数据流，仅仅是视图对状态变更的回调中附加播放动画的动作。例如：`ViewModel` 推送状态 `Syncing` 时，View 触发 `((Animatable) drawable).start()`。

## 关键风险与取舍
- 使用 `DynamicColors` 后，深浅模式的适配测试变得更加重要，必须确保在多种极端系统色彩下对比度符合标准。
- 为了保持极小包体积，放弃引入 Lottie，转而使用 `AnimatedVectorDrawable`，这在开发动效时更繁琐且上限较低，但对于我们的场景（进度环、简单的成功勾选图标）完全足够。

## 测试策略
- **多壁纸/多模式验证**: 在 Android 模拟器上更换不同的系统壁纸，验证应用内按钮、卡片、背景是否出现可读性灾难。
- **状态切换连贯性**: 模拟执行一次完整的文件同步，观察各种状态标签、图标的动画是否连贯流畅，不会产生突兀的跳帧或 UI 闪烁。