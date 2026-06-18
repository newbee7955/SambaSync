# Brainstorm Summary

- Change: ui-visual-refresh
- Date: 2026-06-12

## 确认的技术方案

- **动态主题集成**: 引入 Material You 动态取色 (`DynamicColors.applyToActivitiesIfAvailable`)，整个应用跟随系统壁纸变色。
- **资源规范化**: 将状态背景 (`bg_status_*.xml`) 和布局文件中的硬编码颜色替换为 Material 3 主题 Token (`?attr/...`)；统一组件圆角，依赖 `ShapeAppearance`。
- **微交互与动画**: 采用原生 `AnimatedVectorDrawable` 和属性动画增加状态反馈（如 `ic_sync_animated` 旋转动画），完善列表项点击的水波纹和阴影过渡。

## 关键取舍与风险

- 放弃 Lottie 从而换取无外部依赖和极致的包体积（约节省 1-2MB），但只能实现基础的旋转和形变反馈。
- 部分语义色（成功/警告等）在使用动态取色时需谨慎映射到系统容器色，以保证在各种壁纸下对比度依然达标。

## 测试策略

- **多模式冒烟测试**: 在深色/浅色模式、以及切换不同壁纸后的动态色彩下检查 UI 对比度是否合格。
- **动画验证**: 触发同步任务时观测列表和监控面板的动画流畅度，确保无掉帧。

## Spec Patch

无
