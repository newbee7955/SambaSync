# 文件浏览调试指南

## 问题现状
用户反馈文件浏览页面看不到文件，即使用户已添加且测试连接成功。

## 调试步骤

### 1️⃣ 查看详细日志

使用adb logcat查看应用运行日志，找出具体错误原因：

```bash
# Windows PowerShell命令
adb logcat -s FileBrowserViewModel:D SambaFileRepository:D SambaConnectionPool:D FileTransferService:D

# 或者查看所有日志
adb logcat | Select-String -Pattern "FileBrowser|SambaFile|SambaConnection|FileTransfer"
```

### 2️⃣ 关键日志标记点

按顺序查找以下日志：

#### ✅ Step 1: ViewModel层
```
FileBrowserViewModel: 开始加载文件: userId=xxx, path=smb://...
```
- **如果没有这条日志**：说明没有调用loadFiles方法，检查用户选择逻辑
- **如果有这条日志**：记录path的具体内容

#### ✅ Step 2: Repository层
```
SambaFileRepository: 列出文件: userId=xxx, remotePath=smb://...
SambaFileRepository: 用户信息: alias=家里, server=192.168.1.100, isAnonymous=false
```
- **如果没有这些日志**：说明Repository没被调用
- **如果有这些日志**：确认server地址和用户信息是否正确

#### ✅ Step 3: 连接池层
```
SambaConnectionPool: 获取连接: userId=xxx, serverAddress=192.168.1.100
SambaConnectionPool: 使用缓存连接: userId=xxx
或
SambaConnectionPool: 创建新连接: userId=xxx
SambaConnectionPool: 连接创建成功: userId=xxx
```
- **如果失败**：会有错误日志，记录具体错误信息

#### ✅ Step 4: 文件传输层
```
FileTransferService: 开始列出文件: remotePath=smb://...
FileTransferService: 找到 X 个文件
FileTransferService: 文件列表返回成功
```
- **如果显示"路径不存在"**：SMB URL格式错误
- **如果显示"路径不是目录"**：路径指向文件而非目录
- **如果显示"无法列出目录内容"**：权限不足或服务器问题
- **如果显示"找到 0 个文件"**：目录为空（这是正常的）

#### ✅ Step 5: 返回ViewModel
```
FileBrowserViewModel: 成功加载 X 个文件
或
FileBrowserViewModel: 加载文件失败: 具体错误信息
```

### 3️⃣ 常见问题诊断

#### 问题A: SMB URL格式错误

**日志特征**：
```
FileTransferService: 路径不存在: smb://192.168.1.100:445/家庭共享/
```

**原因**：defaultSharePath的值可能不是有效的共享名称

**解决方法**：
1. 检查用户配置中的defaultSharePath字段内容
2. 确认Samba服务器上的共享名称（可能需要英文名称）
3. 尝试修改为正确的共享名，例如：
   - `家庭共享` → `share` 或 `home`
   - 或者留空，先访问根目录

**测试URL**：
```kotlin
// 正确的Samba URL格式示例
smb://192.168.1.100:445/          // 列出所有共享
smb://192.168.1.100:445/share/    // 访问share共享
smb://192.168.1.100/share/        // 默认445端口可省略
```

#### 问题B: 权限不足

**日志特征**：
```
SambaConnectionPool: SMB错误: Access denied
或
FileTransferService: 无法列出目录内容
```

**原因**：
- 匿名访问被禁用，需要账号密码
- 账号权限不足
- 目录权限设置问题

**解决方法**：
1. 确认用户配置中isAnonymous设置正确
2. 确认账号密码正确（测试连接应该已验证）
3. 检查Samba服务器目录权限配置

#### 问题C: 网络连接问题

**日志特征**：
```
SambaConnectionPool: 连接超时
或
SambaConnectionPool: 无法解析服务器地址
```

**原因**：
- 服务器IP地址错误
- 服务器未启动或防火墙阻止
- 手机和服务器不在同一网络

**解决方法**：
1. ping服务器IP地址验证网络连通性
2. 检查服务器Samba服务是否运行
3. 检查防火墙设置（端口445/139）

#### 问题D: 目录为空

**日志特征**：
```
FileTransferService: 找到 0 个文件
FileBrowserViewModel: 成功加载 0 个文件
FileBrowserViewModel: 目录为空或无读取权限
```

**原因**：
- 目录确实为空（正常情况）
- 或者没有读取权限

**验证方法**：
在电脑上访问相同路径，确认是否有文件

### 4️⃣ 快速测试方案

#### 方案1: 先访问根目录

修改用户配置，将defaultSharePath设置为空或"/"：

```sql
-- 通过数据库工具或应用内修改
UPDATE samba_users 
SET defaultSharePath = NULL 
WHERE userAlias = '家里';
```

然后重新进入文件浏览，应该能看到所有可用的共享列表。

#### 方案2: 使用正确的共享名

在Windows/Linux电脑上查看Samba共享名称：

**Windows**:
```cmd
net view \\192.168.1.100
```

**Linux/Mac**:
```bash
smbclient -L 192.168.1.100 -U username
```

记录共享名称（通常是英文），然后更新用户配置。

### 5️⃣ 临时测试代码

如果需要快速测试，可以在FileBrowserFragment的navigateToRoot方法中硬编码测试路径：

```kotlin
private fun navigateToRoot() {
    val user = currentUser ?: return
    
    // 临时测试：先访问根目录
    currentPath = "smb://${user.serverAddress}:${user.serverPort}/"
    binding.tvCurrentPath.text = "/"
    
    // 在logcat中查看构建的URL
    android.util.Log.d("FileBrowser", "访问路径: $currentPath")
    
    loadFiles()
}
```

### 6️⃣ 收集诊断信息

请提供以下信息以进一步诊断：

1. **logcat完整日志**（从打开应用到选择用户的全过程）
2. **用户配置截图或数据**：
   - userAlias（用户别名）
   - serverAddress（服务器地址）
   - serverPort（端口）
   - defaultSharePath（默认共享路径）
   - isAnonymous（是否匿名）
3. **Samba服务器信息**：
   - 服务器类型（Windows共享、NAS、Linux Samba等）
   - 共享名称列表
   - 是否需要登录

## 预期日志示例

### 成功加载文件的日志：
```
FileBrowserViewModel: 开始加载文件: userId=abc123, path=smb://192.168.1.100:445/share/
SambaFileRepository: 列出文件: userId=abc123, remotePath=smb://192.168.1.100:445/share/
SambaFileRepository: 用户信息: alias=家里, server=192.168.1.100, isAnonymous=false
SambaConnectionPool: 获取连接: userId=abc123, serverAddress=192.168.1.100, isAnonymous=false
SambaConnectionPool: 创建新连接: userId=abc123
SambaConnectionPool: 连接创建成功: userId=abc123
FileTransferService: 开始列出文件: remotePath=smb://192.168.1.100:445/share/
FileTransferService: 找到 15 个文件
FileTransferService: 文件列表返回成功
FileBrowserViewModel: 成功加载 15 个文件
```

### 失败的日志示例：
```
FileBrowserViewModel: 开始加载文件: userId=abc123, path=smb://192.168.1.100:445/家庭共享/
SambaFileRepository: 列出文件: userId=abc123, remotePath=smb://192.168.1.100:445/家庭共享/
SambaFileRepository: 用户信息: alias=家里, server=192.168.1.100, isAnonymous=false
SambaConnectionPool: 获取连接: userId=abc123, serverAddress=192.168.1.100, isAnonymous=false
SambaConnectionPool: 创建新连接: userId=abc123
SambaConnectionPool: 连接创建成功: userId=abc123
FileTransferService: 开始列出文件: remotePath=smb://192.168.1.100:445/家庭共享/
FileTransferService: 路径不存在: smb://192.168.1.100:445/家庭共享/
FileBrowserViewModel: 成功加载 0 个文件
FileBrowserViewModel: 目录为空或无读取权限
```

---
**创建日期**: 2026-01-13
**更新记录**: 添加完整调试流程和常见问题诊断
