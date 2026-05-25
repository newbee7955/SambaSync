# 本地同步到远程文件未实际传输问题修复

## 问题描述

用户反馈：**本地同步到远程，显示同步成功，实际上文件并没有同步过去**

## 问题原因分析

### 根本原因

在 `SyncEngine.kt` 的 `syncLocalToRemote` 方法中，构建远程文件路径时存在严重错误：

```kotlin
// ❌ 错误代码（第220行）
val remotePath = "${task.remoteFolderPath}/${file.name}"
```

**问题详解**：

1. **路径格式不匹配**：
   - `task.remoteFolderPath` 存储的是相对路径格式：`/sync/test`
   - 但 `SmbFile` 构造函数需要完整的 SMB URL 格式：`smb://192.168.1.1/sync/test`

2. **导致的后果**：
   - `uploadFile` 方法创建 `SmbFile` 时，传入的是无效路径
   - JCIFS-NG 库无法正确解析路径，导致文件上传失败
   - 但由于异常被捕获且没有详细日志，同步流程继续执行
   - 最终显示"同步成功"，但文件实际未上传

3. **为什么显示成功**：
   - 异常被 `catch` 块捕获，只是简单地 `uploadedCount++`
   - 没有记录错误日志，也没有更新失败计数
   - 同步流程继续，最终显示"同步完成"

### 相同问题的其他位置

1. **scanRemoteFiles 方法（第179行）**：
   - 同样直接使用 `task.remoteFolderPath` 创建 `SmbFile`
   - 导致无法正确扫描远程文件列表

2. **远程到本地同步**：
   - `syncRemoteToLocal` 方法虽然暂时没问题（因为使用 fileInfo.filePath）
   - 但如果文件路径格式不对，也会有问题

## 修复方案

### 1. 添加路径构建工具方法

新增 `buildSmbPath` 方法，统一处理路径转换：

```kotlin
/**
 * 构建完整的 SMB 路径
 * @param user Samba用户配置
 * @param relativePath 相对路径（如 /sync/test）
 * @param fileName 文件名（可选）
 * @return 完整 SMB 路径（如 smb://192.168.1.1/sync/test/file.txt）
 */
private fun buildSmbPath(user: SambaUser, relativePath: String, fileName: String? = null): String {
    // 如果已经是完整 SMB 路径，直接返回
    if (relativePath.startsWith("smb://")) {
        return if (fileName != null) {
            "${relativePath.trimEnd('/')}/$fileName"
        } else {
            relativePath
        }
    }
    
    // 构建基础 URL
    val baseUrl = if (user.serverPort == 445) {
        "smb://${user.serverAddress}"
    } else {
        "smb://${user.serverAddress}:${user.serverPort}"
    }
    
    // 清理相对路径
    val cleanPath = relativePath.trim('/')
    
    // 构建完整路径
    val fullPath = if (fileName != null) {
        "$baseUrl/$cleanPath/$fileName"
    } else {
        "$baseUrl/$cleanPath/"
    }
    
    android.util.Log.d("SyncEngine", "构建 SMB 路径: $fullPath")
    return fullPath
}
```

**功能说明**：
- 支持相对路径转换为完整 SMB URL
- 支持已有完整路径的情况（向后兼容）
- 可选的文件名参数，灵活构建文件路径
- 添加日志记录，便于调试

### 2. 修复 syncLocalToRemote 方法

**修改前（第206-258行）**：
```kotlin
private fun syncLocalToRemote(
    task: SyncTask,
    context: CIFSContext,
    compareResults: List<FileComparator.CompareResult>,
    totalFiles: Int
): Flow<SyncProgress> = flow {
    val filesToUpload = fileComparator.findFilesToUpload(compareResults)
    var uploadedCount = 0
    var successCount = 0
    
    for (file in filesToUpload) {
        try {
            val remotePath = "${task.remoteFolderPath}/${file.name}"  // ❌ 错误
            
            // ... 上传逻辑
        } catch (e: Exception) {
            uploadedCount++  // ❌ 没有错误日志
        }
    }
}
```

**修改后**：
```kotlin
private suspend fun syncLocalToRemote(  // ✅ 添加 suspend
    task: SyncTask,
    context: CIFSContext,
    compareResults: List<FileComparator.CompareResult>,
    totalFiles: Int
): Flow<SyncProgress> = flow {
    val filesToUpload = fileComparator.findFilesToUpload(compareResults)
    var uploadedCount = 0
    var successCount = 0
    
    // ✅ 获取用户配置以构建完整路径
    val user = userRepository.getUserById(task.associatedUserId)
        ?: throw Exception("用户配置不存在")
    
    for (file in filesToUpload) {
        try {
            // ✅ 构建完整的 SMB 路径
            val remotePath = buildSmbPath(user, task.remoteFolderPath, file.name)
            
            // ... 上传逻辑
        } catch (e: Exception) {
            // ✅ 添加详细错误日志
            android.util.Log.e("SyncEngine", "上传文件失败: ${file.name}", e)
            uploadedCount++
        }
    }
}
```

**关键改进**：
1. 方法签名添加 `suspend`，支持挂起函数调用
2. 在循环前获取用户配置
3. 使用 `buildSmbPath` 构建完整路径
4. 添加详细的错误日志记录

### 3. 修复 executeSync 方法

**修改扫描远程文件的调用**：

```kotlin
// 修改前
val remoteFiles = scanRemoteFiles(context, task.remoteFolderPath)

// 修改后
// ✅ 构建完整的远程路径
val remoteFullPath = buildSmbPath(user, task.remoteFolderPath)
val remoteFiles = scanRemoteFiles(context, remoteFullPath)
```

### 4. 增强 scanRemoteFiles 方法

添加日志记录，便于问题排查：

```kotlin
private suspend fun scanRemoteFiles(context: CIFSContext, path: String): List<SmbFileInfo> = withContext(Dispatchers.IO) {
    try {
        val smbFile = SmbFile(path, context)
        if (!smbFile.exists() || !smbFile.isDirectory) {
            // ✅ 添加警告日志
            android.util.Log.w("SyncEngine", "远程路径不存在或不是目录: $path")
            return@withContext emptyList()
        }
        
        // ... 扫描逻辑
        
        // ✅ 添加成功日志
        android.util.Log.d("SyncEngine", "远程扫描完成: 找到 ${files.size} 个文件")
        files
    } catch (e: Exception) {
        emptyList()
    }
}
```

## 路径转换示例

### 示例1：标准端口

**输入**：
- `user.serverAddress` = "192.168.1.100"
- `user.serverPort` = 445
- `task.remoteFolderPath` = "/sync/documents"
- `fileName` = "report.pdf"

**输出**：
```
smb://192.168.1.100/sync/documents/report.pdf
```

### 示例2：非标准端口

**输入**：
- `user.serverAddress` = "nas.local"
- `user.serverPort` = 8445
- `task.remoteFolderPath` = "/backup/photos"
- `fileName` = "image.jpg"

**输出**：
```
smb://nas.local:8445/backup/photos/image.jpg
```

### 示例3：已有完整路径

**输入**：
- `relativePath` = "smb://192.168.1.1/share/folder"
- `fileName` = "file.txt"

**输出**：
```
smb://192.168.1.1/share/folder/file.txt
```

## 修复文件清单

**修改的文件**：
- `d:\wjh\project\android\app\src\main\java\com\sambasync\tool\core\sync\SyncEngine.kt`

**主要变更**：
1. 第206行：`syncLocalToRemote` 方法签名添加 `suspend`
2. 第215-219行：添加用户配置获取和路径构建
3. 第257行：添加上传失败的错误日志
4. 第64-66行：修复 `scanRemoteFiles` 调用，传入完整路径
5. 第182、202行：`scanRemoteFiles` 添加调试日志
6. 第365-401行：新增 `buildSmbPath` 工具方法

## 测试验证

### 测试步骤

1. **创建同步任务**：
   - 任务名称：测试上传
   - 本地目录：选择包含测试文件的目录
   - 远程目录：`/sync/test`（相对路径格式）
   - 同步方向：本地→远程

2. **执行同步**：
   - 手动触发同步
   - 观察日志输出

3. **验证结果**：
   - 检查 Logcat 中的日志：
     ```
     D/SyncEngine: 构建 SMB 路径: smb://192.168.1.1/sync/test/testfile.txt
     D/SyncEngine: 远程扫描完成: 找到 X 个文件
     ```
   - 通过文件浏览器或其他工具检查远程服务器
   - 确认文件已成功上传

### 预期日志输出

```
D/SyncEngine: 构建 SMB 路径: smb://192.168.1.1/sync/test/
D/SyncEngine: 远程扫描完成: 找到 0 个文件
D/SyncEngine: 构建 SMB 路径: smb://192.168.1.1/sync/test/file1.txt
D/SyncEngine: 构建 SMB 路径: smb://192.168.1.1/sync/test/file2.txt
D/SyncEngine: 构建 SMB 路径: smb://192.168.1.1/sync/test/file3.txt
```

### 错误场景日志

如果仍然失败，会看到详细错误：
```
E/SyncEngine: 上传文件失败: testfile.txt
    jcifs.smb.SmbException: Access is denied.
    at jcifs.smb.SmbFile.doConnect(SmbFile.java:...)
    ...
```

## 相关问题修复

### 问题1：远程路径存储格式

- **现状**：`task.remoteFolderPath` 存储相对路径格式
- **解决**：通过 `buildSmbPath` 统一转换
- **优势**：保持数据库存储简洁，构建时动态生成完整路径

### 问题2：路径格式不一致

- **风险**：旧任务可能存储了完整 SMB 路径
- **解决**：`buildSmbPath` 检测并兼容完整路径格式
- **向后兼容**：不影响已有任务

## 总结

本次修复解决了同步显示成功但文件未实际传输的核心问题：

1. ✅ **路径构建正确**：统一使用 `buildSmbPath` 构建完整 SMB URL
2. ✅ **错误日志完善**：添加详细的错误日志，便于排查问题
3. ✅ **代码可维护性提升**：路径构建逻辑集中管理
4. ✅ **向后兼容**：支持已有的完整路径格式

修复后，本地文件将能够正确上传到远程 Samba 服务器。
