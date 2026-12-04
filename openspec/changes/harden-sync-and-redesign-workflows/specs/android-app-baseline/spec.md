# Android 后台运行与版本升级

## MODIFIED Requirements

### Requirement: Android background constraints

Long-running sync or upload work SHALL use WorkManager foreground execution with notifications when required by Android background execution rules. Manual and scheduled triggers SHALL use one execution owner per task and expose persisted, recoverable run state.

#### Scenario: app is backgrounded during transfer

- **WHEN** a sync or queued upload is in progress
- **THEN** the work SHOULD continue through WorkManager and expose progress via persisted state or WorkManager progress data
- **AND** a system interruption SHALL preserve the last verified checkpoint and an actionable state

#### Scenario: 手动和定时同时触发

- **WHEN** 同一任务的手动、定时、重复通知或恢复触发重叠
- **THEN** 至多一个执行者写文件，其他触发定位至已有运行或等待计划

#### Scenario: 系统条件不满足

- **WHEN** Wi-Fi、供电、计划时刻权限或系统执行预算不满足
- **THEN** 显示排队、待授权或延后的原因，保留原日历配置，允许用户调整或恢复调度

## ADDED Requirements

### Requirement: Upgrade preserves user data and grants explicitly

系统 SHALL 在支持的数据库升级路径中保留账号、任务、原有高级规则和历史，并独立校验凭据、目录授权及历史基线是否可信。

#### Scenario: 升级已有 Room 7 数据

- **WHEN** 升级已有运行记录、任务、高级配置和未完成上传的安装
- **THEN** 保存的业务配置和历史仍可读，旧时间和旧队列偏移须经核实方可用于执行

#### Scenario: 缺少已支持版本的迁移路径

- **WHEN** 迁移缺失、空间不足或完整性检查失败
- **THEN** 保留可恢复的原数据库，停止写入并报告可操作的恢复方式

### Requirement: Observable progress is bounded

系统 SHALL 随运行状态变化提供进度和终态，长传输的展示更新和持久化工作量应随时间增长，并及时提供最后一次已核验结果。

#### Scenario: 大文件在后台上传且监控页反复打开

- **WHEN** 用户查看或离开活动页，后台仍在上传
- **THEN** 界面订阅可恢复进度并在离开后释放订阅，文件结束和失败及时反映在活动和通知中

### Requirement: Verify release build inputs

项目 SHALL 在发布构建中校验所用的 Gradle 发行包、Wrapper 及已经确定的第三方依赖，并保留版本变更的审核记录。

#### Scenario: 在新环境构建待发布包

- **WHEN** 发布流程从空缓存获取构建工具和依赖
- **THEN** 实际产物须符合经独立核对的校验清单，校验失败时停止打包并指出对应组件
