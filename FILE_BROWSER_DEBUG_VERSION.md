# 文件浏览问题增强调试版本

## 新增调试功能

### 1. 详细日志输出

在以下位置添加了Log输出：

#### FileBrowserFragment
```kotlin
// 导航到根目录时
Log.d("FileBrowserFragment", "navigateToRoot: user=家里, server=192.168.1.100, sharePath=家庭共享")
Log.d("FileBrowserFragment", "navigateToRoot: 构建的完整URL=smb://192.168.1.100:445/家庭共享/")

// 加载文件时
Log.d("FileBrowserFragment", "loadFiles: userId=xxx, currentPath=smb://192.168.1.100:445/家庭共享/")
```

#### FileBrowserViewModel (已有)
```kotlin
Log.d("FileBrowserViewModel", "开始加载文件: userId=xxx, path=smb://...")
Log.d("FileBrowserViewModel", "成功加载 X 个文件")
Log.e("FileBrowserViewModel", "加载文件失败: 具体错误")
```

#### SambaFileRepository (已有)
```kotlin
Log.d("SambaFileRepository", "列出文件: userId=xxx, remotePath=smb://...")
Log.d("SambaFileRepository", "用户信息: alias=家里, server=192.168.1.100")
```

#### SambaConnectionPool (已有)
```kotlin
Log.d("SambaConnectionPool", "获取连接: userId=xxx, serverAddress=192.168.1.100")
Log.d("SambaConnectionPool", "连接创建成功: userId=xxx")
Log.e("SambaConnectionPool", "连接失败", exception)
```

#### FileTransferService (已有)
```kotlin
Log.d("FileTransferService", "开始列出文件: remotePath=smb://...")
Log.d("FileTransferService", "找到 X 个文件")
Log.w("FileTransferService", "路径不存在: smb://...")
```

### 2. 增强错误提示

#### Toast提示时长延长
- 错误提示从LENGTH_SHORT改为LENGTH_LONG（5秒）
- 让用户有足够时间看清错误信息

#### 空状态显示错误
- 当加载失败时，空状态TextView显示具体错误
- 格式："加载失败: [具体错误信息]"

## 使用方法

### 查看日志

1. 连接手机到电脑
2. 打开PowerShell或CMD
3. 运行命令：

```powershell
# 方法1: 只看关键日志
adb logcat -s FileBrowserFragment:D FileBrowserViewModel:D SambaFileRepository:D SambaConnectionPool:D FileTransferService:D

# 方法2: 看所有日志并过滤
adb logcat | Select-String -Pattern "FileBrowser|SambaFile|SambaConnection|FileTransfer"

# 方法3: 保存到文件
adb logcat -s FileBrowserFragment:D FileBrowserViewModel:D SambaFileRepository:D SambaConnectionPool:D FileTransferService:D > samba_debug.log
```

### 操作步骤

1. **清除之前的日志**
   ```bash
   adb logcat -c
   ```

2. **启动日志监控**
   ```bash
   adb logcat -s FileBrowserFragment:D FileBrowserViewModel:D SambaFileRepository:D SambaConnectionPool:D FileTransferService:D
   ```

3. **在应用中操作**
   - 打开应用
   - 切换到"文件浏览"Tab
   - 选择用户"家里"
   - 观察日志输出

4. **分析日志**
   - 查找ERROR或WARN级别的日志
   - 查找"失败"、"错误"、"不存在"等关键词

## 常见错误及解决方案

### 错误1: 路径不存在

**日志特征**：
```
FileTransferService: 路径不存在: smb://192.168.1.100:445/家庭共享/
```

**原因**：共享名称"家庭共享"可能是中文，但Samba服务器上的实际共享名是英文

**解决方法1：查看可用共享**
1. 在用户配置中，将defaultSharePath改为空或删除
2. 重新进入文件浏览
3. 应该能看到所有可用共享的列表
4. 选择正确的共享名

**解决方法2：使用正确的共享名**
1. 在Windows电脑上运行：`net view \\192.168.1.100`
2. 查看共享名称（通常是英文）
3. 在用户配置中修改defaultSharePath为正确的共享名

### 错误2: SMB错误 - 权限不足

**日志特征**：
```
SambaConnectionPool: SMB错误: Access denied
```

**原因**：账号权限不足或密码错误

**解决方法**：
1. 重新测试连接（点击用户配置中的"测试连接"按钮）
2. 如果测试失败，重新输入正确的账号密码
3. 检查Samba服务器上该账号的权限配置

### 错误3: 连接超时

**日志特征**：
```
SambaConnectionPool: 连接超时
```

**原因**：网络问题或服务器未响应

**解决方法**：
1. 检查手机和服务器是否在同一局域网
2. ping服务器IP确认网络连通
3. 检查防火墙是否阻止了445端口

### 错误4: 目录为空

**日志特征**：
```
FileTransferService: 找到 0 个文件
FileBrowserViewModel: 成功加载 0 个文件
FileBrowserViewModel: 目录为空或无读取权限
```

**这不一定是错误**：
- 如果目录本身就是空的，这是正常的
- 在电脑上访问相同路径，确认是否有文件

## 示例日志分析

### 成功案例

```
FileBrowserFragment: navigateToRoot: user=家里, server=192.168.1.100, sharePath=
FileBrowserFragment: navigateToRoot: 构建的完整URL=smb://192.168.1.100:445/
FileBrowserFragment: loadFiles: userId=abc123, currentPath=smb://192.168.1.100:445/
FileBrowserViewModel: 开始加载文件: userId=abc123, path=smb://192.168.1.100:445/
SambaFileRepository: 列出文件: userId=abc123, remotePath=smb://192.168.1.100:445/
SambaFileRepository: 用户信息: alias=家里, server=192.168.1.100, isAnonymous=false
SambaConnectionPool: 获取连接: userId=abc123, serverAddress=192.168.1.100, isAnonymous=false
SambaConnectionPool: 创建新连接: userId=abc123
SambaConnectionPool: 连接创建成功: userId=abc123
FileTransferService: 开始列出文件: remotePath=smb://192.168.1.100:445/
FileTransferService: 找到 3 个文件
FileTransferService: 文件列表返回成功
FileBrowserViewModel: 成功加载 3 个文件
```
这表示成功列出了根目录的3个共享文件夹。

### 失败案例

```
FileBrowserFragment: navigateToRoot: user=家里, server=192.168.1.100, sharePath=家庭共享
FileBrowserFragment: navigateToRoot: 构建的完整URL=smb://192.168.1.100:445/家庭共享/
FileBrowserFragment: loadFiles: userId=abc123, currentPath=smb://192.168.1.100:445/家庭共享/
FileBrowserViewModel: 开始加载文件: userId=abc123, path=smb://192.168.1.100:445/家庭共享/
SambaFileRepository: 列出文件: userId=abc123, remotePath=smb://192.168.1.100:445/家庭共享/
SambaFileRepository: 用户信息: alias=家里, server=192.168.1.100, isAnonymous=false
SambaConnectionPool: 获取连接: userId=abc123, serverAddress=192.168.1.100, isAnonymous=false
SambaConnectionPool: 使用缓存连接: userId=abc123
FileTransferService: 开始列出文件: remotePath=smb://192.168.1.100:445/家庭共享/
FileTransferService: 路径不存在: smb://192.168.1.100:445/家庭共享/
FileBrowserViewModel: 成功加载 0 个文件
FileBrowserViewModel: 目录为空或无读取权限
```
这表示共享名"家庭共享"不存在，需要使用正确的英文共享名。

## 下一步操作

1. **安装新版本APK**
2. **打开adb logcat监控**
3. **操作应用并观察日志**
4. **将完整日志发给我分析**

如果能提供完整的日志输出，我可以准确定位问题所在！

---
**更新日期**: 2026-01-13
**版本**: v1.1 - 增强调试版
