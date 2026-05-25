# 远程文件夹浏览连接失败问题修复

## 问题描述

用户反馈："浏览远程文件夹时无法选择目录，提示连接失败"

## 问题根源

### 原因分析

在 `RemoteFolderPickerActivity` 中，初始化路径的逻辑有问题：

**原代码问题**：
```kotlin
// ❌ 只传递了 user_id 和 user_alias
intent.putExtra("user_id", selectedUser.userId)
intent.putExtra("user_alias", selectedUser.userAlias)
intent.putExtra("current_path", binding.etRemoteFolder.text.toString())

// ❌ 接收到的 currentPath 可能是空的或者只是相对路径
currentPath = intent.getStringExtra("current_path") ?: ""

// ❌ 直接加载 "/" 或空路径
if (currentPath.isNotEmpty() && currentPath != "/") {
    loadFiles(currentPath)  // 路径不完整！
} else {
    loadFiles("/")  // 无法连接到服务器！
}
```

**问题本质**：
1. **缺少服务器信息**：没有传递 `serverAddress` 和 `serverPort`
2. **路径不完整**：传递的路径不是完整的 SMB 路径（缺少 `smb://server:port/` 前缀）
3. **无法构建连接**：ViewModel 无法根据不完整的路径建立 SMB 连接

### SMB 路径格式

正确的 SMB 路径格式：
```
smb://server:port/share/folder/subfolder
```

例如：
- `smb://192.168.1.100/share/` - 默认端口 445
- `smb://111.229.236.242:22445/sync/` - 自定义端口
- `smb://server.com/documents/projects/` - 域名

## 解决方案

### 核心思路

1. **传递完整的服务器信息**：从 `TaskEditActivity` 传递 `serverAddress`、`serverPort`、`defaultSharePath`
2. **构建完整的 SMB 路径**：在 `RemoteFolderPickerActivity` 中构建正确的 SMB 路径
3. **智能路径处理**：支持已有路径、默认共享路径、根路径

### 修改内容

#### 1. TaskEditActivity - 传递更多信息

**修改前**：
```kotlin
val intent = Intent(this, RemoteFolderPickerActivity::class.java)
intent.putExtra("user_id", selectedUser.userId)
intent.putExtra("user_alias", selectedUser.userAlias)
intent.putExtra("current_path", binding.etRemoteFolder.text.toString())
```

**修改后**：
```kotlin
val intent = Intent(this, RemoteFolderPickerActivity::class.java)
intent.putExtra("user_id", selectedUser.userId)
intent.putExtra("user_alias", selectedUser.userAlias)
intent.putExtra("server_address", selectedUser.serverAddress)        // ✅ 新增
intent.putExtra("server_port", selectedUser.serverPort)              // ✅ 新增
intent.putExtra("default_share_path", selectedUser.defaultSharePath ?: "")  // ✅ 新增
intent.putExtra("current_path", binding.etRemoteFolder.text.toString())
```

#### 2. RemoteFolderPickerActivity - 接收更多信息

**添加变量**：
```kotlin
private var serverAddress: String = ""
private var serverPort: Int = 445
private var defaultSharePath: String = ""
```

**接收参数**：
```kotlin
userId = intent.getStringExtra("user_id") ?: ""
userAlias = intent.getStringExtra("user_alias") ?: ""
serverAddress = intent.getStringExtra("server_address") ?: ""        // ✅ 新增
serverPort = intent.getIntExtra("server_port", 445)                  // ✅ 新增
defaultSharePath = intent.getStringExtra("default_share_path") ?: "" // ✅ 新增
val inputPath = intent.getStringExtra("current_path") ?: ""

// ✅ 验证服务器地址
if (serverAddress.isEmpty()) {
    Toast.makeText(this, "服务器地址不能为空", Toast.LENGTH_SHORT).show()
    finish()
    return
}
```

#### 3. 实现 buildInitialPath() 方法

```kotlin
/**
 * 构建初始 SMB 路径
 */
private fun buildInitialPath(inputPath: String): String {
    // 如果输入路径已经是完整的 SMB 路径，直接使用
    if (inputPath.startsWith("smb://")) {
        return inputPath
    }
    
    // 构建基础 SMB 路径: smb://server:port/
    val basePath = if (serverPort == 445) {
        "smb://$serverAddress/"
    } else {
        "smb://$serverAddress:$serverPort/"
    }
    
    // 如果有输入路径且不为空
    if (inputPath.isNotEmpty() && inputPath != "/") {
        // 移除前导 /
        val cleanPath = inputPath.trimStart('/')
        return "$basePath$cleanPath"
    }
    
    // 如果有默认共享路径
    if (defaultSharePath.isNotEmpty()) {
        val cleanPath = defaultSharePath.trimStart('/')
        return "$basePath$cleanPath/"
    }
    
    // 默认返回根路径
    return basePath
}
```

#### 4. 使用新方法初始化路径

**修改前**：
```kotlin
// 加载初始路径
if (currentPath.isNotEmpty() && currentPath != "/") {
    loadFiles(currentPath)
} else {
    currentPath = "/"
    loadFiles("/")
}
```

**修改后**：
```kotlin
// 初始化路径：构建完整的 SMB 路径
currentPath = buildInitialPath(inputPath)
loadFiles(currentPath)
```

## 路径构建逻辑详解

### 场景 1：已有完整路径

**输入**：
- `inputPath` = `"smb://192.168.1.100/share/docs/"`
- `serverAddress` = `"192.168.1.100"`
- `defaultSharePath` = `"/share"`

**输出**：
```kotlin
"smb://192.168.1.100/share/docs/"  // 直接使用输入路径
```

### 场景 2：有相对路径

**输入**：
- `inputPath` = `"/share/documents"`
- `serverAddress` = `"192.168.1.100"`
- `serverPort` = `445`

**输出**：
```kotlin
"smb://192.168.1.100/share/documents"
```

### 场景 3：使用默认共享路径

**输入**：
- `inputPath` = `""`（空）
- `serverAddress` = `"111.229.236.242"`
- `serverPort` = `22445`
- `defaultSharePath` = `"/sync"`

**输出**：
```kotlin
"smb://111.229.236.242:22445/sync/"
```

### 场景 4：访问服务器根目录

**输入**：
- `inputPath` = `""`（空）
- `serverAddress` = `"192.168.1.100"`
- `serverPort` = `445`
- `defaultSharePath` = `""`（空）

**输出**：
```kotlin
"smb://192.168.1.100/"
```

## 技术要点

### 1. SMB 路径规范

| 组件 | 格式 | 示例 |
|------|------|------|
| 协议 | `smb://` | 必需前缀 |
| 服务器地址 | IP 或域名 | `192.168.1.100` 或 `server.com` |
| 端口 | `:port`（非 445 时） | `:22445` |
| 共享路径 | `/share/folder/` | `/sync/documents/` |

**注意**：
- 默认端口 445 可省略
- 目录路径建议以 `/` 结尾
- 路径区分大小写（取决于服务器设置）

### 2. 路径清理

```kotlin
val cleanPath = inputPath.trimStart('/')
```

**目的**：
- 移除前导 `/`，避免双斜杠 `smb://server//share`
- 确保路径拼接正确

### 3. 端口处理

```kotlin
val basePath = if (serverPort == 445) {
    "smb://$serverAddress/"
} else {
    "smb://$serverAddress:$serverPort/"
}
```

**说明**：
- 默认端口 445：省略端口号，简化路径
- 自定义端口：必须包含端口号

### 4. 优先级策略

路径选择优先级：
1. **完整 SMB 路径**（最高）：直接使用
2. **输入路径**：拼接到服务器基础路径
3. **默认共享路径**：使用用户配置的默认路径
4. **服务器根路径**（最低）：列出所有共享

## 测试场景

### 测试用例 1：首次打开选择器

**前提条件**：
- Samba 用户配置：
  - 服务器：`192.168.1.100`
  - 端口：`445`
  - 默认共享：`/share`
- 任务编辑页面的远程文件夹输入框：空

**预期结果**：
- 构建路径：`smb://192.168.1.100/share/`
- 显示 `/share` 目录下的文件夹列表
- 无连接失败提示

### 测试用例 2：编辑已有任务

**前提条件**：
- Samba 用户配置：
  - 服务器：`111.229.236.242`
  - 端口：`22445`
  - 默认共享：`/sync`
- 任务原有路径：`smb://111.229.236.242:22445/sync/documents/`

**预期结果**：
- 构建路径：`smb://111.229.236.242:22445/sync/documents/`
- 显示 `/sync/documents/` 目录下的文件夹列表
- 可返回上级到 `/sync/`

### 测试用例 3：无默认共享路径

**前提条件**：
- Samba 用户配置：
  - 服务器：`192.168.1.100`
  - 端口：`445`
  - 默认共享：空
- 任务编辑页面的远程文件夹输入框：空

**预期结果**：
- 构建路径：`smb://192.168.1.100/`
- 显示服务器根目录下的所有共享列表
- 点击共享进入子目录

### 测试用例 4：服务器地址为空

**前提条件**：
- Intent 中未传递 `server_address`

**预期结果**：
- 显示 Toast 提示："服务器地址不能为空"
- Activity 立即关闭
- 不会尝试连接

## 错误排查

### 如果仍然连接失败

#### 1. 检查用户配置

```kotlin
// 打开 Samba 用户配置页面
// 点击"测试连接"按钮
// 查看测试结果
```

**可能问题**：
- 服务器地址错误
- 端口号错误
- 账号密码错误
- 网络不通

#### 2. 查看日志

```bash
adb logcat | grep -E "FileBrowserViewModel|RemoteFolderPicker"
```

**关键日志**：
```
D/RemoteFolderPicker: 构建初始路径: smb://192.168.1.100/share/
D/FileBrowserViewModel: 开始加载文件: userId=xxx, path=smb://192.168.1.100/share/
E/FileBrowserViewModel: 加载文件失败: Connection refused
```

#### 3. 验证 SMB 路径

在代码中添加日志：
```kotlin
Log.d("RemoteFolderPicker", "构建初始路径: $currentPath")
Log.d("RemoteFolderPicker", "服务器地址: $serverAddress:$serverPort")
Log.d("RemoteFolderPicker", "默认共享: $defaultSharePath")
```

#### 4. 常见错误及解决

| 错误信息 | 原因 | 解决方案 |
|---------|------|---------|
| Connection refused | 服务器未启动或端口错误 | 检查服务器状态和端口配置 |
| Authentication failed | 账号密码错误 | 重新输入正确的账号密码 |
| Access denied | 无读取权限 | 检查 Samba 共享权限设置 |
| Network unreachable | 网络不通 | 检查设备网络连接 |
| Invalid path | 路径格式错误 | 检查路径是否符合 SMB 规范 |

## 总结

### 修改要点

1. ✅ **传递完整服务器信息**：`serverAddress`、`serverPort`、`defaultSharePath`
2. ✅ **构建完整 SMB 路径**：使用 `buildInitialPath()` 方法
3. ✅ **智能路径选择**：支持多种路径来源
4. ✅ **参数验证**：检查必要参数是否为空
5. ✅ **路径规范化**：处理端口、前导斜杠等细节

### 修改文件

- ✅ `TaskEditActivity.kt`：传递额外的服务器信息
- ✅ `RemoteFolderPickerActivity.kt`：接收信息并构建正确路径

### 预期效果

- ✅ 打开文件夹选择器时能正确连接到 Samba 服务器
- ✅ 显示正确的文件夹列表
- ✅ 支持导航和选择
- ✅ 不再提示"连接失败"

---

**修复时间**：2026-01-14
**修复状态**：✅ 已完成
**测试状态**：⏳ 待用户验证
