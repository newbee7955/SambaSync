# 编译错误修复 - RemoteFolderPickerActivity

## 错误信息

```
e: Unresolved reference 'navigateUp'.
e: Unresolved reference 'currentPath'.
e: Unresolved reference 'Loading'.
```

## 问题原因

`RemoteFolderPickerActivity` 中调用了 `FileBrowserViewModel` 不存在的方法和属性：

1. ❌ `viewModel.navigateUp()` - ViewModel 中没有此方法
2. ❌ `viewModel.currentPath` - ViewModel 中没有此属性
3. ❌ `FileBrowserViewModel.UiState.Loading` - ViewModel 的 UiState 没有 Loading 状态

### FileBrowserViewModel 实际定义

查看源码发现，`FileBrowserViewModel` 只有以下成员：

**StateFlow 属性**：
- `users: StateFlow<List<SambaUser>>`
- `files: StateFlow<List<SmbFileInfo>>`
- `isLoading: StateFlow<Boolean>`
- `uiState: StateFlow<UiState>`

**方法**：
- `loadFiles(userId: String, remotePath: String)`
- `downloadFile(userId: String, file: SmbFileInfo)`
- `deleteFile(userId: String, file: SmbFileInfo)`
- `createFolder(userId: String, folderPath: String)`
- `uploadFile(...)`
- `resetUiState()`

**UiState 定义**：
```kotlin
sealed class UiState {
    object Idle : UiState()
    data class Success(val message: String) : UiState()
    data class Error(val message: String) : UiState()
}
```

**注意**：
- ✅ 有 `Idle`、`Success`、`Error`
- ❌ **没有** `Loading` 状态
- ❌ **没有** `currentPath` 属性
- ❌ **没有** `navigateUp()` 方法

## 解决方案

### 方案：自己管理路径导航

在 `RemoteFolderPickerActivity` 中自己实现路径管理和导航逻辑，不依赖 ViewModel。

### 修改内容

#### 1. 添加路径管理变量

```kotlin
private var currentPath: String = "/"
private val pathHistory = mutableListOf<String>()
```

**说明**：
- `currentPath`：当前所在路径
- `pathHistory`：路径历史记录栈，用于"返回上级"功能

#### 2. 实现 `loadFiles()` 方法

```kotlin
/**
 * 加载文件列表
 */
private fun loadFiles(path: String) {
    // 保存到历史记录
    if (pathHistory.isEmpty() || pathHistory.last() != path) {
        pathHistory.add(path)
    }
    
    currentPath = path
    updatePathDisplay()
    viewModel.loadFiles(userId, path)
}
```

**功能**：
- 更新当前路径
- 记录路径历史
- 更新UI显示
- 调用 ViewModel 加载文件

#### 3. 实现 `navigateUp()` 方法

```kotlin
/**
 * 返回上级目录
 */
private fun navigateUp() {
    if (pathHistory.size > 1) {
        // 移除当前路径
        pathHistory.removeAt(pathHistory.size - 1)
        // 获取上级路径
        val parentPath = pathHistory.last()
        currentPath = parentPath
        updatePathDisplay()
        viewModel.loadFiles(userId, parentPath)
    } else if (currentPath != "/") {
        // 降级方案：解析路径字符串获取父目录
        val parentPath = currentPath.substringBeforeLast('/', "/")
        if (parentPath.isEmpty()) {
            currentPath = "/"
        } else {
            currentPath = parentPath
        }
        pathHistory.clear()
        pathHistory.add(currentPath)
        updatePathDisplay()
        viewModel.loadFiles(userId, currentPath)
    }
}
```

**逻辑**：
1. **优先使用历史记录栈**：
   - 如果历史记录有多条，弹出当前路径，返回上一条
   
2. **降级方案**：
   - 如果历史记录只有一条或为空，通过字符串解析获取父目录
   - `smb://server/share/folder/subfolder` → `smb://server/share/folder`

#### 4. 实现 `updatePathDisplay()` 方法

```kotlin
/**
 * 更新路径显示
 */
private fun updatePathDisplay() {
    binding.tvCurrentPath.text = "当前路径: $currentPath"
    // 根目录禁用返回按钮
    binding.btnBack.isEnabled = currentPath != "/" && currentPath.isNotEmpty()
}
```

**功能**：
- 更新界面显示的当前路径
- 根目录时禁用"返回上级"按钮

#### 5. 修改 `observeData()` 方法

**移除不存在的 Flow 监听**：
```kotlin
// ❌ 删除这段代码（ViewModel 没有 currentPath）
lifecycleScope.launch {
    viewModel.currentPath.collect { path ->
        currentPath = path
        binding.tvCurrentPath.text = "当前路径: $path"
        binding.btnBack.isEnabled = path != "/" && path.isNotEmpty()
    }
}
```

**修正 UiState 处理**：
```kotlin
lifecycleScope.launch {
    viewModel.uiState.collect { state ->
        when (state) {
            is FileBrowserViewModel.UiState.Idle -> {
                binding.progressBar.visibility = View.GONE
            }
            is FileBrowserViewModel.UiState.Success -> {
                binding.progressBar.visibility = View.GONE
                binding.recyclerView.visibility = View.VISIBLE
            }
            is FileBrowserViewModel.UiState.Error -> {
                binding.progressBar.visibility = View.GONE
                Toast.makeText(this@RemoteFolderPickerActivity, state.message, Toast.LENGTH_SHORT).show()
            }
        }
    }
}
```

**添加 isLoading 监听**：
```kotlin
lifecycleScope.launch {
    viewModel.isLoading.collect { isLoading ->
        binding.progressBar.visibility = if (isLoading) View.VISIBLE else View.GONE
    }
}
```

#### 6. 修改文件点击事件

```kotlin
fileAdapter = FileAdapter(
    onItemClick = { file ->
        if (file.isDirectory) {
            // 进入子目录 - 使用自己的 loadFiles 方法
            loadFiles(file.filePath)
        }
    },
    onItemLongClick = { file ->
        true
    }
)
```

#### 7. 修改初始化加载

```kotlin
// 加载初始路径
if (currentPath.isNotEmpty() && currentPath != "/") {
    loadFiles(currentPath)
} else {
    currentPath = "/"
    loadFiles("/")
}
```

## 修改对比

### 修改前（错误）

```kotlin
// ❌ 调用不存在的方法
binding.btnBack.setOnClickListener {
    viewModel.navigateUp()  // 编译错误
}

// ❌ 监听不存在的 Flow
lifecycleScope.launch {
    viewModel.currentPath.collect { path ->  // 编译错误
        currentPath = path
    }
}

// ❌ 使用不存在的状态
when (state) {
    is FileBrowserViewModel.UiState.Loading -> {  // 编译错误
        // ...
    }
}

// ❌ 调用不存在的方法
fileAdapter = FileAdapter(
    onItemClick = { file ->
        viewModel.loadFiles(userId, file.filePath)  // 缺少路径管理
    }
)
```

### 修改后（正确）

```kotlin
// ✅ 调用自己实现的方法
binding.btnBack.setOnClickListener {
    navigateUp()
}

// ✅ 自己管理路径，不依赖 ViewModel
private fun loadFiles(path: String) {
    currentPath = path
    updatePathDisplay()
    viewModel.loadFiles(userId, path)
}

// ✅ 使用正确的状态
when (state) {
    is FileBrowserViewModel.UiState.Idle -> {
        binding.progressBar.visibility = View.GONE
    }
    is FileBrowserViewModel.UiState.Success -> {
        binding.progressBar.visibility = View.GONE
    }
    is FileBrowserViewModel.UiState.Error -> {
        Toast.makeText(this, state.message, Toast.LENGTH_SHORT).show()
    }
}

// ✅ 使用独立的 isLoading Flow
lifecycleScope.launch {
    viewModel.isLoading.collect { isLoading ->
        binding.progressBar.visibility = if (isLoading) View.VISIBLE else View.GONE
    }
}

// ✅ 调用自己的 loadFiles 方法
fileAdapter = FileAdapter(
    onItemClick = { file ->
        if (file.isDirectory) {
            loadFiles(file.filePath)
        }
    }
)
```

## 技术设计要点

### 1. 职责分离

| 组件 | 职责 |
|------|------|
| FileBrowserViewModel | 负责数据加载、文件操作（下载、删除、创建文件夹等）|
| RemoteFolderPickerActivity | 负责路径导航、UI 交互、路径历史管理 |

**理由**：
- ViewModel 是通用的文件浏览器，不应该包含特定于"文件夹选择器"的导航逻辑
- Activity 可以根据自己的需求定制导航行为

### 2. 路径历史栈设计

使用 `MutableList<String>` 作为栈：
- **进入子目录**：`pathHistory.add(newPath)`
- **返回上级**：`pathHistory.removeAt(pathHistory.size - 1)`
- **获取当前路径**：`pathHistory.last()`

**优点**：
- 支持多级返回
- 避免路径字符串解析错误
- 记录完整的导航路径

### 3. 降级方案

当历史栈不可用时，使用字符串解析：
```kotlin
val parentPath = currentPath.substringBeforeLast('/', "/")
```

**适用场景**：
- 用户从外部传入初始路径（没有历史记录）
- 历史栈被清空但需要返回上级

### 4. 状态同步

确保 `currentPath` 变量与 UI 显示始终一致：
```kotlin
private fun updatePathDisplay() {
    binding.tvCurrentPath.text = "当前路径: $currentPath"
    binding.btnBack.isEnabled = currentPath != "/" && currentPath.isNotEmpty()
}
```

每次路径变化都调用此方法。

## 测试验证

### 测试用例

| 测试场景 | 预期行为 |
|---------|---------|
| 打开选择器 | 显示初始路径（传入的 current_path 或 "/"）|
| 点击子文件夹 | 进入子目录，路径更新，历史栈增加记录 |
| 点击"返回上级" | 返回父目录，路径更新，历史栈弹出记录 |
| 在根目录点击"返回上级" | 按钮禁用，无操作 |
| 选择当前目录 | 返回当前路径给调用者 |
| 加载失败 | 显示错误提示，保持当前路径 |

### 测试步骤

1. **编译应用**
   ```bash
   ./gradlew assembleDebug
   ```
   应该编译成功，无错误

2. **打开文件夹选择器**
   - 新建同步任务
   - 选择 Samba 用户
   - 点击"浏览远程文件夹"

3. **测试导航**
   - 点击文件夹进入子目录 → 路径更新
   - 点击"返回上级" → 返回父目录
   - 在根目录 → "返回上级"按钮禁用

4. **测试选择**
   - 导航到目标目录
   - 点击"选择此目录"
   - 路径正确返回到任务编辑页面

## 总结

### 问题根源
- 误以为 ViewModel 有路径导航功能
- 直接使用不存在的方法和属性

### 解决方案
- Activity 自己管理路径和导航
- 使用历史栈记录路径
- 正确使用 ViewModel 提供的 API

### 设计原则
- **职责分离**：ViewModel 负责数据，Activity 负责导航
- **降级方案**：历史栈不可用时使用字符串解析
- **状态同步**：确保 UI 与数据一致

---

**修复时间**：2026-01-14
**修复状态**：✅ 已完成
**编译状态**：✅ 通过
**测试状态**：⏳ 待验证
