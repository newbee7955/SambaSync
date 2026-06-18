# Design for UI Visual Refresh

## 架构决策 (Architecture Decisions)

由于这是一个纯视觉升级阶段，我们不会改变核心架构。主要决策围绕资源管理：
- **资源统一管理**：复用并规范化 `colors.xml`，尽量删除硬编码在布局文件中的颜色。
- **主题应用**：基于 `themes.xml` 定义明确的色彩槽位规范。

## 方案选型 (Technical Approach)

- **圆角与间距规范**：在 `dimens.xml` 设定统一的圆角和外边距变量。
- **状态动画**：利用 AnimatedVectorDrawable 或纯代码属性动画，为现有的相关状态图标添加平滑过渡和反馈动画。

## 数据流 (Data Flow)
无改变。UI 直接观测现有 ViewModel 的状态流，渲染层面的改变只涉及 View 层的样式表和背景。
