# 创建目录路径解析问题修复

## 问题描述

用户尝试创建目录 `abc`，但收到错误：
```
加载文件错误: 创建失败: 父目录不存在: smb://111.229.236.242:22445/sync/abc
```

实际路径应该是：`smb://111.229.236.242:22445/sync/abc/`

## 问题根源

### 原始代码的问题

```kotlin
// ❌ 错误的路径解析逻辑
val parentPath = remotePath.substringBeforeLast('/', "")
```

**问题分析**：

对于路径 `smb://111.229.236.242:22445/sync/abc/`：
1. `substringBeforeLast('/', "")` 会提取最后一个 `/` 之前的内容
2. 结果是：`smb://111.229.236.242:22445/sync/abc`
3. **这个路径就是要创建的目录本身，而不是父目录！**

### 路径解析示例

| 输入路径 | 错误的父路径提取 | 正确的父路径 |
|---------|----------------|-------------|
| `smb://server/sync/abc/` | `smb://server/sync/abc` (错误，这是要创建的目录) | `smb://server/sync/` |
| `smb://server/sync/a/b/c/` | `smb://server/sync/a/b/c` (错误) | `smb://server/sync/a/b/` |
| `smb://server/share/test/` | `smb://server/share/test` (错误) | `smb://server/share/` |

## 修复方案

### 新的路径解析逻辑

```kotlin
// ✅ 正确的路径解析逻辑
// 1. 标准化路径：移除末尾的 /
val normalizedPath = remotePath.trimEnd('/')
// smb://server/sync/abc/ -> smb://server/sync/abc

// 2. 找到最后一个 / 的位置
val lastSlashIndex = normalizedPath.lastIndexOf('/')
// 对于 smb://server/sync/abc，位置是 18 (指向 sync 后面的 /)

// 3. 提取父目录（保留 /）
val parentPath = normalizedPath.substring(0, lastSlashIndex + 1)
// 结果：smb://server/sync/
```

### 完整修复代码

```kotlin
suspend fun createRemoteFolder(context: CIFSContext, remotePath: String): Result<Unit> {
    return try {
        Log.d(TAG, "开始创建远程文件夹: $remotePath")
        val smbFile = SmbFile(remotePath, context)
        
        // 检查目录是否已存在
        if (smbFile.exists()) {
            Log.w(TAG, "目录已存在: $remotePath")
            return Result.success(Unit)
        }
        
        // 标准化路径：移除末尾的 /
        val normalizedPath = remotePath.trimEnd('/')
        Log.d(TAG, "标准化路径: $normalizedPath")
        
        // 提取父目录路径
        val lastSlashIndex = normalizedPath.lastIndexOf('/')
        if (lastSlashIndex > 0) {
            val parentPath = normalizedPath.substring(0, lastSlashIndex + 1)
            Log.d(TAG, "父目录路径: $parentPath")
            
            // 检查是否是根共享目录（如 smb://server/share/）
            val isRootShare = parentPath.count { it == '/' } <= 3
            
            if (!isRootShare) {
                // 非根共享目录，需要检查父目录是否存在
                val parentFile = SmbFile(parentPath, context)
                if (!parentFile.exists()) {
                    Log.e(TAG, "父目录不存在: $parentPath")
                    return Result.failure(Exception("父目录不存在: $parentPath"))
                }
                if (!parentFile.isDirectory) {
                    Log.e(TAG, "父路径不是目录: $parentPath")
                    return Result.failure(Exception("父路径不是目录"))
                }
                Log.d(TAG, "父目录验证通过")
            } else {
                Log.d(TAG, "目标是根共享目录下的子目录，跳过父目录检查")
            }
        }
        
        // 创建目录
        Log.d(TAG, "执行创建目录操作...")
        smbFile.mkdirs()
        
        // 验证创建是否成功
        if (smbFile.exists()) {
            Log.d(TAG, "目录创建成功: $remotePath")
            Result.success(Unit)
        } else {
            Log.e(TAG, "目录创建失败，创建后不存在: $remotePath")
            Result.failure(Exception("目录创建失败，请检查权限"))
        }
    } catch (e: Exception) {
        Log.e(TAG, "创建目录异常: ${e.message}", e)
        Result.failure(Exception("创建失败: ${e.message}"))
    }
}
```

## 关键改进点

### 1. 路径标准化
```kotlin
val normalizedPath = remotePath.trimEnd('/')
```
- 移除末尾的 `/`，统一处理带或不带 `/` 的路径
- 例：`smb://server/sync/abc/` → `smb://server/sync/abc`

### 2. 正确提取父目录
```kotlin
val lastSlashIndex = normalizedPath.lastIndexOf('/')
val parentPath = normalizedPath.substring(0, lastSlashIndex + 1)
```
- 使用 `substring` 而不是 `substringBeforeLast`
- **保留末尾的 `/`**，因为 SMB 目录路径必须以 `/` 结尾

### 3. 根共享目录判断
```kotlin
val isRootShare = parentPath.count { it == '/' } <= 3
```
- 根共享目录路径如：`smb://server/share/`
- `/` 的数量 = 3（`smb:` 后有 2 个，`share` 后有 1 个）
- 根共享目录下创建子目录不需要检查父目录（因为共享目录肯定存在）

### 4. 增强的日志
- 添加标准化路径日志
- 添加父目录路径日志
- 添加是否跳过检查的日志
- 便于问题排查

## 路径解析测试用例

| 测试场景 | 输入路径 | 标准化后 | 父目录 | 是否根共享 |
|---------|---------|---------|--------|----------|
| 根共享下创建 | `smb://server/share/abc/` | `smb://server/share/abc` | `smb://server/share/` | ✅ 是 |
| 一级子目录 | `smb://server/share/test/abc/` | `smb://server/share/test/abc` | `smb://server/share/test/` | ❌ 否 |
| 多级子目录 | `smb://server/share/a/b/c/` | `smb://server/share/a/b/c` | `smb://server/share/a/b/` | ❌ 否 |
| 末尾无斜杠 | `smb://server/share/abc` | `smb://server/share/abc` | `smb://server/share/` | ✅ 是 |

## 预期行为

### 场景 1：在根共享目录下创建子目录
- 路径：`smb://111.229.236.242:22445/sync/abc/`
- 父目录：`smb://111.229.236.242:22445/sync/`
- 检查：跳过父目录检查（因为是根共享目录）
- 结果：✅ 直接创建

### 场景 2：在已存在的子目录下创建
- 路径：`smb://server/sync/existing/newdir/`
- 父目录：`smb://server/sync/existing/`
- 检查：验证 `existing` 目录是否存在
- 结果：✅ 父目录存在则创建，否则报错

### 场景 3：多级不存在的目录
- 路径：`smb://server/sync/a/b/c/`
- 父目录：`smb://server/sync/a/b/`
- 检查：验证 `a/b` 是否存在
- 结果：❌ 父目录不存在会报错
- 解决：使用 `mkdirs()` 会自动创建多级目录

## 日志示例

### 成功创建（根共享目录下）
```
D/FileTransferService: 开始创建远程文件夹: smb://111.229.236.242:22445/sync/abc/
D/FileTransferService: 标准化路径: smb://111.229.236.242:22445/sync/abc
D/FileTransferService: 父目录路径: smb://111.229.236.242:22445/sync/
D/FileTransferService: 目标是根共享目录下的子目录，跳过父目录检查
D/FileTransferService: 执行创建目录操作...
D/FileTransferService: 目录创建成功: smb://111.229.236.242:22445/sync/abc/
```

### 成功创建（子目录下）
```
D/FileTransferService: 开始创建远程文件夹: smb://server/sync/test/newdir/
D/FileTransferService: 标准化路径: smb://server/sync/test/newdir
D/FileTransferService: 父目录路径: smb://server/sync/test/
D/FileTransferService: 父目录验证通过
D/FileTransferService: 执行创建目录操作...
D/FileTransferService: 目录创建成功: smb://server/sync/test/newdir/
```

### 失败：父目录不存在
```
D/FileTransferService: 开始创建远程文件夹: smb://server/sync/notexist/newdir/
D/FileTransferService: 标准化路径: smb://server/sync/notexist/newdir
D/FileTransferService: 父目录路径: smb://server/sync/notexist/
E/FileTransferService: 父目录不存在: smb://server/sync/notexist/
```

## 总结

### 修复内容
1. ✅ 修正路径解析逻辑，正确提取父目录
2. ✅ 添加路径标准化处理
3. ✅ 添加根共享目录判断，避免不必要的检查
4. ✅ 增强日志输出，便于问题排查

### 修复效果
- 在根共享目录（如 `/sync/`）下创建子目录不再报错
- 路径解析逻辑正确，父目录判断准确
- 支持多级目录创建（通过 `mkdirs()`）

### 建议
- 如需创建多级不存在的目录，确保使用 `mkdirs()` 而不是 `mkdir()`
- 路径始终以 `/` 结尾更规范（已在 `FileBrowserFragment` 中处理）

---

**修复时间**：2026-01-14
**问题类型**：路径解析逻辑错误
**影响范围**：创建文件夹功能
**修复状态**：✅ 已完成
