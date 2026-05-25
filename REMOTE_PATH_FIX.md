# 远程目录路径丢失问题修复

## 问题描述

用户反馈：**创建的同步任务，修改远程目录时有问题，会导致共享目录sync丢失**

## 问题原因分析

### 路径存储和显示流程

1. **创建任务时**：
   - 用户通过 `RemoteFolderPickerActivity` 选择远程文件夹
   - 选择器返回完整 SMB 路径格式：`smb://192.168.1.1/sync/test`
   - 该路径直接保存到 `SyncTask.remoteFolderPath` 字段

2. **编辑任务时**：
   - `TaskEditActivity` 从数据库加载任务
   - 显示 `task.remoteFolderPath` 的值（完整 SMB 路径）
   - 用户点击"选择远程文件夹"重新选择

3. **问题发生**：
   - `RemoteFolderPickerActivity` 返回的仍是完整 SMB 路径
   - 但在某些情况下，路径格式不一致导致共享路径前缀丢失

### 根本原因

`RemoteFolderPickerActivity` 的 `selectCurrentFolder()` 方法在第178行直接返回 `currentPath`（完整 SMB 路径），而不是相对路径。这导致：

- **不一致性**：有时保存的是完整路径，有时是相对路径
- **共享路径丢失**：如果路径处理不当，`sync` 等共享路径前缀会丢失

## 修复方案

### 修改 RemoteFolderPickerActivity.kt

在 `selectCurrentFolder()` 方法中添加路径转换逻辑，将完整 SMB 路径转换为相对路径后再返回。

#### 修改前（第171-181行）
```kotlin
private fun selectCurrentFolder() {
    if (currentPath.isEmpty()) {
        Toast.makeText(this, "请选择一个文件夹", Toast.LENGTH_SHORT).show()
        return
    }
    
    val resultIntent = Intent()
    resultIntent.putExtra("selected_path", currentPath)  // ❌ 直接返回完整路径
    setResult(Activity.RESULT_OK, resultIntent)
    finish()
}
```

#### 修改后
```kotlin
private fun selectCurrentFolder() {
    if (currentPath.isEmpty()) {
        Toast.makeText(this, "请选择一个文件夹", Toast.LENGTH_SHORT).show()
        return
    }
    
    // ✅ 转换为相对路径（移除 smb://server:port/ 部分）
    val relativePath = convertToRelativePath(currentPath)
    
    val resultIntent = Intent()
    resultIntent.putExtra("selected_path", relativePath)  // ✅ 返回相对路径
    setResult(Activity.RESULT_OK, resultIntent)
    finish()
}

/**
 * 将完整 SMB 路径转换为相对路径
 * 例如: smb://192.168.1.1/sync/test -> /sync/test
 */
private fun convertToRelativePath(smbPath: String): String {
    if (!smbPath.startsWith("smb://")) {
        return smbPath
    }
    
    try {
        // 移除 smb:// 前缀
        val withoutProtocol = smbPath.substringAfter("smb://")
        // 移除服务器地址和端口
        val pathPart = withoutProtocol.substringAfter('/', "")
        // 确保以 / 开头
        return if (pathPart.startsWith("/")) pathPart else "/$pathPart"
    } catch (e: Exception) {
        android.util.Log.e("RemoteFolderPicker", "Failed to convert path: $smbPath", e)
        return smbPath
    }
}
```

### 转换逻辑说明

| 输入（完整 SMB 路径） | 转换步骤 | 输出（相对路径） |
|---------------------|---------|-----------------|
| `smb://192.168.1.1/sync/test` | 1. 移除 `smb://` → `192.168.1.1/sync/test`<br>2. 移除服务器部分 → `sync/test`<br>3. 添加前导 `/` → `/sync/test` | `/sync/test` |
| `smb://192.168.1.1:445/sync` | 1. 移除 `smb://` → `192.168.1.1:445/sync`<br>2. 移除服务器部分 → `sync`<br>3. 添加前导 `/` → `/sync` | `/sync` |
| `/sync/test` | 已是相对路径，直接返回 | `/sync/test` |

## 路径处理完整流程

### 1. 创建任务流程

```
用户选择远程文件夹
    ↓
RemoteFolderPickerActivity.selectCurrentFolder()
    ↓
convertToRelativePath(currentPath)
    将 "smb://192.168.1.1/sync/test" 转换为 "/sync/test"
    ↓
返回相对路径 "/sync/test"
    ↓
TaskEditActivity.onActivityResult()
    接收 "/sync/test"
    ↓
保存到 SyncTask.remoteFolderPath = "/sync/test"
```

### 2. 编辑任务流程

```
加载任务数据
    task.remoteFolderPath = "/sync/test"
    ↓
显示在编辑界面
    etRemoteFolder.setText("/sync/test")
    ↓
用户重新选择文件夹
    ↓
RemoteFolderPickerActivity.buildInitialPath("/sync/test")
    将相对路径转换为完整 SMB 路径
    "smb://192.168.1.1/sync/test"
    ↓
用户选择新文件夹（如 /sync/documents）
    ↓
selectCurrentFolder()
    convertToRelativePath("smb://192.168.1.1/sync/documents")
    → "/sync/documents"
    ↓
更新 task.remoteFolderPath = "/sync/documents"
```

### 3. 同步执行流程

```
SyncEngine 执行同步
    ↓
读取 task.remoteFolderPath = "/sync/test"
    ↓
结合 SambaUser.defaultSharePath 和服务器信息
    构建完整 SMB 路径
    ↓
连接到 "smb://192.168.1.1/sync/test"
    ↓
执行文件同步
```

## 优势与影响

### 优势

1. **路径格式统一**：所有保存的远程路径都使用相对路径格式（`/sync/test`）
2. **共享路径保留**：`sync` 等共享路径前缀不会丢失
3. **可读性提升**：界面显示的路径更简洁，用户更易理解
4. **兼容性好**：支持已有的完整路径格式，向后兼容

### 影响范围

- ✅ **不影响已有任务**：`buildInitialPath` 方法已支持相对路径输入
- ✅ **不影响同步逻辑**：`SyncEngine` 会根据相对路径构建完整连接
- ✅ **提升用户体验**：避免了路径编辑时的困惑

## 测试建议

### 测试场景1：创建新任务
1. 创建新同步任务
2. 选择远程文件夹：`smb://server/sync/test`
3. 保存任务
4. 验证数据库中 `remoteFolderPath = "/sync/test"`

### 测试场景2：编辑现有任务（相对路径）
1. 加载已有任务（`remoteFolderPath = "/sync/test"`）
2. 编辑任务，重新选择远程文件夹
3. 选择新路径：`smb://server/sync/documents`
4. 保存任务
5. 验证 `remoteFolderPath = "/sync/documents"`

### 测试场景3：编辑现有任务（完整路径 - 向后兼容）
1. 手动修改任务的 `remoteFolderPath = "smb://server/sync/old"`
2. 编辑任务
3. 验证路径选择器能正确解析并显示
4. 重新选择后保存
5. 验证新路径格式为相对路径

### 测试场景4：同步执行
1. 创建任务，远程路径 `/sync/test`
2. 执行同步
3. 验证能正确连接到 Samba 服务器
4. 验证文件同步成功

## 相关代码文件

- **d:\wjh\project\android\app\src\main\java\com\sambasync\tool\ui\tasks\RemoteFolderPickerActivity.kt**
  - `selectCurrentFolder()` - 修改：添加路径转换
  - `convertToRelativePath()` - 新增：路径转换工具方法
  - `buildInitialPath()` - 已有：支持相对路径输入

- **d:\wjh\project\android\app\src\main\java\com\sambasync\tool\ui\tasks\TaskEditActivity.kt**
  - `fillTaskData()` - 显示任务数据
  - `saveTask()` - 保存任务数据
  - `selectRemoteFolder()` - 启动远程文件夹选择器
  - `onActivityResult()` - 接收选择结果

- **d:\wjh\project\android\app\src\main\java\com\sambasync\tool\data\model\SyncTask.kt**
  - `remoteFolderPath: String` - 存储远程文件夹路径

## 总结

通过在 `RemoteFolderPickerActivity` 中添加路径转换逻辑，确保返回的远程路径始终为相对路径格式（如 `/sync/test`），从而避免共享路径前缀丢失的问题。该修复具有良好的向后兼容性，不影响已有功能，同时提升了用户体验。
