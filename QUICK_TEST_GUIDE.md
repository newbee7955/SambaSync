# 快速测试指南

## 修复内容
已修复 `SyncWorker` 构造函数异常，在 `AndroidManifest.xml` 中添加了 `tools:node="remove"` 以禁用 WorkManager 的默认初始化。

## 测试步骤

### 1. 重新编译安装（PowerShell）

```powershell
# 清理项目
.\gradlew clean

# 编译 Debug 版本
.\gradlew assembleDebug

# 卸载旧版本
adb uninstall com.sambasync.tool

# 安装新版本
adb install app\build\outputs\apk\debug\app-debug.apk
```

### 2. 测试手动同步

1. 打开应用
2. 切换到"任务管理"Tab
3. 点击已创建的同步任务右侧菜单
4. 选择"立即运行"
5. 观察是否有错误提示

**预期结果**: 
- 显示"已启动同步任务: xxx"
- 切换到"同步监控"Tab 能看到运行中的任务
- 不再出现 `Could not instantiate` 错误

### 3. 查看日志

```powershell
# 实时查看相关日志
adb logcat -c  # 清空日志
adb logcat | Select-String "SyncWorker|WorkManager|Hilt|TaskManagement"
```

**正确的日志输出示例**:
```
TaskManagement: 启动同步任务: taskId=xxx, workId=xxx
SyncWorker: 开始执行同步...
SyncEngine: 扫描本地文件...
```

**错误的日志（修复前）**:
```
WM-WorkerWrapper: Could not instantiate com.sambasync.tool.worker.SyncWorker
WM-WorkerWrapper: java.lang.NoSuchMethodException: ...
```

### 4. 测试定时同步（可选）

1. 创建新的同步任务
2. 选择触发模式为"定时触发"
3. 点击"配置定时计划"
4. 设置为"每天"，时间设置为当前时间后2分钟
5. 勾选约束条件（可选）
6. 保存任务
7. 等待2分钟，观察任务是否自动执行

**预期结果**:
- 任务按时自动触发
- 在"同步监控"中能看到执行记录

### 5. 验证 WorkManager 状态

```powershell
# 查看 WorkManager 任务状态
adb shell dumpsys jobscheduler | Select-String "sambasync"
```

应该能看到已调度的任务信息。

## 常见问题

### Q1: 仍然报 NoSuchMethodException
**A**: 确保已卸载旧版本应用，重新安装新版本。有时仅覆盖安装无法更新配置。

### Q2: 找不到 app-debug.apk
**A**: 检查路径是否正确，应该在 `app/build/outputs/apk/debug/` 目录下。

### Q3: 定时任务没有执行
**A**: 检查：
- 任务是否已启用
- 约束条件是否满足（如设置了仅WiFi，但当前使用移动网络）
- 设备是否开启了电池优化（建议关闭应用的电池优化）

### Q4: 同步监控中看不到进度
**A**: 这是正常的，当前版本 `SyncEngine.executeSync()` 可能还未完全实现进度推送逻辑。但任务应该能够执行，检查历史记录中的同步结果。

## 成功标志

✅ 点击"立即运行"后，显示"已启动同步任务"
✅ logcat 不再出现 `NoSuchMethodException`
✅ "同步监控"Tab 的历史记录中有执行记录
✅ 定时任务能够按计划自动执行

## 下一步

如果测试通过，可以继续完善：
1. 实现 `SyncEngine.executeSync()` 的完整逻辑
2. 添加进度推送到"同步监控"Tab
3. 实现文件冲突处理逻辑
4. 完善错误处理和重试机制
