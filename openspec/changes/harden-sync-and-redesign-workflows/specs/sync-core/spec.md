# 同步执行与文件一致性

## MODIFIED Requirements

### Requirement: sync task lifecycle states

The system SHALL persist a sync task lifecycle that distinguishes pending, running, success, partial success, failed, cancelled, and waiting-for-conflict-resolution states. Each run SHALL expose one authoritative outcome and verified counts to the task, activity log and notification.

#### Scenario: task starts

- **WHEN** a manual or scheduled sync work item starts
- **THEN** the task status SHALL become `RUNNING`
- **AND** a sync log SHALL be created with status `RUNNING`

#### Scenario: task completes successfully

- **WHEN** all selected file operations finish without failures or unresolved conflicts
- **THEN** the task status SHALL become `SUCCESS`
- **AND** the sync log SHALL be completed with verified file and byte counts, including a genuine zero-change run

#### Scenario: task needs manual conflict resolution

- **WHEN** a conflict strategy requires user choice
- **THEN** the task SHALL NOT be marked `SUCCESS`
- **AND** the waiting state and the specific decision items SHALL be persisted and recoverable after restart

#### Scenario: 失败事件或部分写入成功

- **WHEN** 引擎报告扫描失败、校验失败或部分条目失败
- **THEN** 整体失败或部分成功须如实入库，完成通知和历史使用同一明细统计
- **AND** 后续进度、取消回调及重复触发不能覆盖已经确认的终态

### Requirement: incremental and delete sync decisions

The system SHALL compare current evidence from both endpoints with persisted, verified state to distinguish additions, edits, conflicts and deletions. Attempts, wall-clock time and incomplete listings SHALL NOT alone advance the synchronized baseline.

#### Scenario: local file is newly created

- **GIVEN** a file exists locally and no verified baseline records it on both sides
- **WHEN** sync compares local and remote trees
- **THEN** the file SHALL be treated as a candidate upload when the direction permits

#### Scenario: remote file was deleted after previous sync

- **GIVEN** a previous verified baseline recorded the file on both sides, the local copy still matches it, and a complete scan confirms absence remotely
- **WHEN** the task direction and deletion policy permit propagation
- **THEN** the local file MAY be proposed for deletion and SHALL require confirmation tied to that plan
- **AND** the surviving file SHALL match a trusted content digest or reliable version identifier recorded at that baseline

#### Scenario: 首次、失败和范围变化

- **WHEN** 首次执行、旧任务重建基线、授权范围变化或任一必需目录枚举不完整
- **THEN** 历史尝试时间或未出现的路径均不能触发删除
- **AND** 扫描不完整时停止执行，保留上次可信基线并报告不可读范围

#### Scenario: 一端删除另一端已编辑

- **WHEN** 一端确认缺失，幸存副本自上次同步后已改变
- **THEN** 进入冲突决定，保留幸存版本直至用户处理

## ADDED Requirements

### Requirement: Verified destination replacement

系统 SHALL 在提交前验证文件，覆盖和续传须保护已存在的目标版本。

#### Scenario: 从长文件覆盖为短文件或空文件

- **WHEN** 用户批准覆盖且目标提供可靠的替换能力
- **THEN** 成功后目标长度及选定校验结果与源一致，旧尾部消失

#### Scenario: 中断或提供方能力不足

- **WHEN** 传输断开、校验失败或目标缺少所需的安全替换能力
- **THEN** 已存在的目标保持完整，记录失败、待处理或经用户选择的另存动作
- **AND** 中断后须验证源版本、暂存文件及可用偏移才能续传

### Requirement: Retry and preview share an immutable operation list

系统 SHALL 让执行和恢复使用带版本的操作清单，从预览到提交均校验任务配置及两端文件的前置条件。

#### Scenario: 预览后文件或规则改变

- **WHEN** 任务范围、账号身份、过滤规则、来源或目的文件版本已改变
- **THEN** 旧批准失效，展示需重算的差异，过期动作不得写入目标

#### Scenario: 崩溃发生在文件提交与记录之间

- **WHEN** 应用恢复发现上次写入结果不确定
- **THEN** 先复核最终目标和操作记录，证据匹配时补记，存疑时保留文件等待确认
- **AND** 已提交的复制、保留两份及删除动作不会盲目重做

### Requirement: Verification levels have truthful semantics

系统 SHALL 说明快速、标准及严格比对的证据，并在严格模式下依据双方实际内容判定。

#### Scenario: 同尺寸同时间但内容不同

- **WHEN** 严格比对处理尺寸和时间均相同的不同文件
- **THEN** 通过双方摘要识别差异，任一端无法取得可靠摘要时报告未核验
