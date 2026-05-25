# 创建目录失败问题修复 - NetworkOnMainThreadException

## 问题描述

用户在使用创建文件夹功能时遇到错误：

```
android.os.NetworkOnMainThreadException
at com.sambasync.tool.core.samba.FileTransferService.createRemoteFolder
at com.sambasync.tool.data.repository.SambaFileRepository.createFolder
```

## 问题根源

**NetworkOnMainThreadException** 是 Android 的严格模式（StrictMode）检测到在主线程执行网络操作而抛出的异常。

### 错误原因分析

虽然代码中使用了 `suspend` 函数，但有以下问题：

1. **Repository 层没有切换线程**
   - `SambaFileRepository` 的所有方法虽然是 `suspend` 函数
   - 但方法内部没有使用 `withContext(Dispatchers.IO)` 切换到后台线程
   - 导致实际的网络操作仍在调用者的线程（主线程）执行

2. **JCIFS-NG 的阻塞式 IO 操作**
   - `SmbFile.exists()` 是阻塞式网络调用
   - `SmbFile.mkdirs()` 也是阻塞式网络调用
   - 这些操作必须在后台线程执行

## 修复方案

### 修改的文件

**`SambaFileRepository.kt`**

### 具体修改

1. **添加必要的导入**
```kotlin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
```

2. **为所有方法添加 `withContext(Dispatchers.IO)`**

修改前：
```kotlin
suspend fun createFolder(userId: String, remotePath: String): Result<Unit> {
    return try {
        val user = userDao.getUserById(userId) ?: throw Exception("用户不存在")
        val password = user.passwordKey?.let { encryptionService.decryptPassword(it) }
        val context = connectionPool.getConnection(user, password)
        
        fileTransferService.createRemoteFolder(context, remotePath)
    } catch (e: Exception) {
        Result.failure(e)
    }
}
```

修改后：
```kotlin
suspend fun createFolder(userId: String, remotePath: String): Result<Unit> = withContext(Dispatchers.IO) {
    try {
        val user = userDao.getUserById(userId) ?: throw Exception("用户不存在")
        val password = user.passwordKey?.let { encryptionService.decryptPassword(it) }
        val context = connectionPool.getConnection(user, password)
        
        fileTransferService.createRemoteFolder(context, remotePath)
    } catch (e: Exception) {
        Result.failure(e)
    }
}
```

### 完整修改的方法列表

以下所有方法都添加了 `withContext(Dispatchers.IO)`：

1. ✅ `listRemoteFiles()` - 列出远程文件
2. ✅ `listFiles()` - 列出文件（别名方法）
3. ✅ `uploadFile()` - 上传文件
4. ✅ `downloadFile()` - 下载文件
5. ✅ `deleteFile()` - 删除文件
6. ✅ `createFolder()` - 创建文件夹（本次问题的核心）

## 技术说明

### withContext(Dispatchers.IO) 的作用

```kotlin
withContext(Dispatchers.IO) {
    // 这里的代码会在 IO 线程池中执行
    // 适合执行网络操作、文件 IO 等阻塞操作
}
```

- **Dispatchers.IO**：专门为 IO 操作优化的线程池
- **线程切换**：自动将代码执行切换到后台线程
- **返回主线程**：执行完毕后自动切换回调用者线程
- **协程支持**：与 `suspend` 函数配合使用，不会阻塞调用者

### 为什么之前的代码有问题

```kotlin
// ❌ 错误写法
suspend fun createFolder(...): Result<Unit> {
    // 虽然是 suspend 函数，但没有切换线程
    // 在主线程调用时，会在主线程执行网络操作
    fileTransferService.createRemoteFolder(...)
}

// ✅ 正确写法
suspend fun createFolder(...): Result<Unit> = withContext(Dispatchers.IO) {
    // 强制在 IO 线程执行
    // 无论调用者在哪个线程，都会切换到后台
    fileTransferService.createRemoteFolder(...)
}
```

## 测试验证

### 修复后的预期行为

1. **创建文件夹功能正常**
   - 不再抛出 `NetworkOnMainThreadException`
   - 可以成功创建远程文件夹
   - UI 不会卡顿

2. **其他功能也得到优化**
   - 所有文件操作都在后台线程执行
   - 主线程不会被阻塞
   - 用户体验更流畅

### 测试步骤

1. 重新编译安装应用
2. 进入文件浏览页面
3. 点击"创建文件夹"按钮
4. 输入文件夹名称
5. 确认创建
6. 验证：
   - 不会崩溃
   - 显示创建成功提示
   - 列表中出现新文件夹

### 查看日志

```bash
adb logcat | grep -E "FileTransferService|SambaFileRepository"
```

预期日志：
```
D/SambaFileRepository: 开始创建文件夹: xxx
D/FileTransferService: 开始创建远程文件夹: xxx
D/FileTransferService: 目录创建成功: xxx
```

## 相关知识点

### Android 的主线程规则

Android 对主线程有严格的限制：

1. **不允许网络操作**
   - 所有网络请求必须在后台线程
   - 违反会抛出 `NetworkOnMainThreadException`

2. **不允许长时间运行的任务**
   - 主线程阻塞超过 5 秒会触发 ANR（应用无响应）
   - 文件 IO、数据库操作等都应在后台执行

3. **UI 操作必须在主线程**
   - 更新 UI 必须在主线程
   - 后台线程更新 UI 会抛出异常

### Kotlin 协程的线程调度

```kotlin
// Dispatchers.Main - 主线程，用于 UI 操作
viewModelScope.launch(Dispatchers.Main) {
    // 更新 UI
}

// Dispatchers.IO - IO 线程池，用于网络、文件操作
withContext(Dispatchers.IO) {
    // 网络请求、文件读写
}

// Dispatchers.Default - CPU 密集型任务
withContext(Dispatchers.Default) {
    // 大量计算、数据处理
}
```

## 总结

### 问题根源
- Repository 层缺少线程切换
- 网络操作在主线程执行

### 解决方案
- 为所有网络/IO 相关方法添加 `withContext(Dispatchers.IO)`
- 确保阻塞操作在后台线程执行

### 影响范围
- 修复了创建文件夹功能
- 优化了所有文件操作的线程安全性
- 提升了应用整体稳定性和流畅度

### 后续建议
- 所有涉及网络、数据库、文件操作的 Repository 方法都应使用 `withContext(Dispatchers.IO)`
- ViewModel 层使用 `viewModelScope.launch` 调用即可，无需额外处理线程
- UI 更新操作使用 `withContext(Dispatchers.Main)` 确保在主线程执行

---

**修复时间**：2026-01-14
**修复状态**：✅ 已完成
**测试状态**：⏳ 待用户验证
