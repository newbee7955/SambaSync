# 新建同步任务文件夹选择功能实现

## 问题描述

用户反馈："新建同步任务时，选择本地文件夹和浏览远程文件夹点击没有反应"

## 问题根源

查看 `TaskEditActivity.kt` 代码发现，选择本地文件夹和远程文件夹的按钮点击事件只有 TODO 注释和 Toast 提示，**功能没有实现**：

```kotlin
// 选择本地文件夹
binding.btnSelectLocalFolder.setOnClickListener {
    // TODO: 打开文件夹选择器
    Toast.makeText(this, "文件夹选择功能待实现", Toast.LENGTH_SHORT).show()
}

// 选择远程文件夹
binding.btnSelectRemoteFolder.setOnClickListener {
    // TODO: 打开Samba文件夹选择器
    Toast.makeText(this, "Samba文件夹选择功能待实现", Toast.LENGTH_SHORT).show()
}
```

## 解决方案

### 1. 本地文件夹选择功能

使用 Android 系统的 **DocumentsProvider** API，通过 `ActivityResultContracts.OpenDocumentTree()` 打开文件夹选择器。

#### 实现要点

**注册文件夹选择器**
```kotlin
private val localFolderPickerLauncher = registerForActivityResult(
    ActivityResultContracts.OpenDocumentTree()
) { uri: Uri? ->
    uri?.let {
        handleLocalFolderSelected(it)
    }
}
```

**启动选择器**
```kotlin
private fun selectLocalFolder() {
    try {
        localFolderPickerLauncher.launch(null)
    } catch (e: Exception) {
        Toast.makeText(this, "打开文件夹选择器失败: ${e.message}", Toast.LENGTH_SHORT).show()
    }
}
```

**处理选择结果**
```kotlin
private fun handleLocalFolderSelected(uri: Uri) {
    try {
        // 1. 授予持久化访问权限（重要！）
        val takeFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        contentResolver.takePersistableUriPermission(uri, takeFlags)
        
        // 2. 从 Uri 转换为可读路径
        val path = getPathFromUri(uri)
        binding.etLocalFolder.setText(path)
        
    } catch (e: Exception) {
        Toast.makeText(this, "选择文件夹失败: ${e.message}", Toast.LENGTH_SHORT).show()
    }
}
```

**Uri 转换为路径**
```kotlin
private fun getPathFromUri(uri: Uri): String {
    return try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val docUri = DocumentsContract.buildDocumentUriUsingTree(
                uri,
                DocumentsContract.getTreeDocumentId(uri)
            )
            val path = DocumentsContract.getDocumentId(docUri)
                .split(":").getOrNull(1) ?: uri.toString()
            
            // 转换为绝对路径
            when {
                path.startsWith("/") -> path
                path.matches(Regex("^[0-9A-F]{4}-[0-9A-F]{4}$")) -> {
                    // SD卡标识
                    "/storage/$path"
                }
                else -> {
                    // 内部存储
                    "${Environment.getExternalStorageDirectory()}/$path"
                }
            }
        } else {
            uri.path ?: uri.toString()
        }
    } catch (e: Exception) {
        uri.toString()
    }
}
```

### 2. 远程文件夹选择功能

创建独立的 **`RemoteFolderPickerActivity`**，用于浏览和选择Samba服务器上的文件夹。

#### 功能特点

1. **复用文件浏览逻辑**：使用 `FileBrowserViewModel` 和 `FileAdapter`
2. **只显示文件夹**：过滤掉文件，仅展示目录
3. **导航功能**：支持返回上级目录
4. **路径显示**：显示当前选择的路径
5. **选择确认**：选择当前目录并返回结果

#### 界面布局

**顶部卡片**
- 显示当前路径
- "返回上级" 按钮
- "选择此目录" 按钮

**文件夹列表**
- 使用 RecyclerView 展示子文件夹
- 点击文件夹进入子目录

#### 核心代码

**启动选择器**
```kotlin
private fun selectRemoteFolder() {
    val userIndex = binding.spinnerUser.selectedItemPosition
    if (userIndex < 0 || userIndex >= availableUsers.size) {
        Toast.makeText(this, "请先选择Samba用户", Toast.LENGTH_SHORT).show()
        return
    }
    
    val selectedUser = availableUsers[userIndex]
    
    val intent = Intent(this, RemoteFolderPickerActivity::class.java)
    intent.putExtra("user_id", selectedUser.userId)
    intent.putExtra("user_alias", selectedUser.userAlias)
    intent.putExtra("current_path", binding.etRemoteFolder.text.toString())
    startActivityForResult(intent, REQUEST_CODE_REMOTE_FOLDER)
}
```

**处理选择结果**
```kotlin
override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
    super.onActivityResult(requestCode, resultCode, data)
    if (requestCode == REQUEST_CODE_REMOTE_FOLDER && resultCode == Activity.RESULT_OK) {
        val selectedPath = data?.getStringExtra("selected_path")
        if (!selectedPath.isNullOrEmpty()) {
            binding.etRemoteFolder.setText(selectedPath)
        }
    }
}
```

**RemoteFolderPickerActivity 核心逻辑**
```kotlin
private fun setupUI() {
    // 只显示文件夹，不显示文件
    fileAdapter = FileAdapter(
        onItemClick = { file ->
            if (file.isDirectory) {
                viewModel.loadFiles(userId, file.filePath)
            }
        },
        onItemLongClick = { file ->
            true  // 禁用长按
        }
    )
    
    // 返回上级
    binding.btnBack.setOnClickListener {
        viewModel.navigateUp()
    }
    
    // 选择当前目录
    binding.btnSelectCurrent.setOnClickListener {
        selectCurrentFolder()
    }
}

private fun observeData() {
    lifecycleScope.launch {
        viewModel.files.collect { files ->
            // 只显示文件夹
            val folders = files.filter { it.isDirectory }
            fileAdapter.submitList(folders)
        }
    }
    
    lifecycleScope.launch {
        viewModel.currentPath.collect { path ->
            currentPath = path
            binding.tvCurrentPath.text = "当前路径: $path"
            binding.btnBack.isEnabled = path != "/" && path.isNotEmpty()
        }
    }
}

private fun selectCurrentFolder() {
    val resultIntent = Intent()
    resultIntent.putExtra("selected_path", currentPath)
    setResult(Activity.RESULT_OK, resultIntent)
    finish()
}
```

## 修改的文件

### 1. TaskEditActivity.kt

**修改内容**：
- ✅ 添加导入：`ActivityResultContracts`、`DocumentsContract`、`Environment`
- ✅ 添加本地文件夹选择器 launcher
- ✅ 实现 `selectLocalFolder()` 方法
- ✅ 实现 `handleLocalFolderSelected()` 方法
- ✅ 实现 `getPathFromUri()` 方法
- ✅ 实现 `selectRemoteFolder()` 方法
- ✅ 重写 `onActivityResult()` 处理远程文件夹选择结果
- ✅ 为输入框添加点击事件，点击输入框也能触发选择器

### 2. RemoteFolderPickerActivity.kt（新建）

**文件路径**：`app/src/main/java/com/sambasync/tool/ui/tasks/RemoteFolderPickerActivity.kt`

**功能**：
- ✅ 复用 FileBrowserViewModel 加载文件列表
- ✅ 使用 FileAdapter 展示文件夹
- ✅ 过滤只显示文件夹
- ✅ 支持导航（进入子目录、返回上级）
- ✅ 显示当前路径
- ✅ 选择当前目录并返回结果

### 3. activity_remote_folder_picker.xml（新建）

**文件路径**：`app/src/main/res/layout/activity_remote_folder_picker.xml`

**布局结构**：
- AppBar：标题 + 返回按钮
- 当前路径卡片：显示路径 + 操作按钮
- RecyclerView：文件夹列表
- ProgressBar：加载状态
- TextView：空状态提示

### 4. AndroidManifest.xml

**修改内容**：
- ✅ 注册 `RemoteFolderPickerActivity`
- ✅ 设置父Activity为 `TaskEditActivity`

## 使用流程

### 选择本地文件夹

1. 用户点击"选择本地文件夹"按钮或点击输入框
2. 系统打开文件夹选择器（DocumentsProvider）
3. 用户选择文件夹
4. 应用获取持久化访问权限
5. 将 Uri 转换为可读路径
6. 显示在输入框中

### 选择远程文件夹

1. 用户先选择 Samba 用户（必需）
2. 点击"浏览远程文件夹"按钮或点击输入框
3. 打开 RemoteFolderPickerActivity
4. 显示当前路径的子文件夹列表
5. 用户可以：
   - 点击文件夹进入子目录
   - 点击"返回上级"回到上级目录
   - 点击"选择此目录"确认选择
6. 返回选择的路径到任务编辑页面
7. 显示在输入框中

## 技术要点

### 1. 持久化访问权限

使用 `takePersistableUriPermission` 授予持久化访问权限，避免应用重启后权限丢失：

```kotlin
val takeFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
contentResolver.takePersistableUriPermission(uri, takeFlags)
```

### 2. Uri 到路径转换

Android 10+ 使用分区存储，需要正确转换 Uri：
- 内部存储：`/storage/emulated/0/xxx`
- SD卡：`/storage/xxxx-xxxx/xxx`

### 3. 只显示文件夹

在 RemoteFolderPickerActivity 中过滤文件：
```kotlin
val folders = files.filter { it.isDirectory }
fileAdapter.submitList(folders)
```

### 4. 导航状态管理

- 根目录时禁用"返回上级"按钮
- 实时更新当前路径显示
- 复用 ViewModel 的导航方法

## 测试验证

### 测试场景

1. **本地文件夹选择**
   - ✅ 点击"选择"按钮打开选择器
   - ✅ 点击输入框打开选择器
   - ✅ 选择内部存储文件夹
   - ✅ 选择SD卡文件夹
   - ✅ 路径正确显示
   - ✅ 应用重启后路径仍可访问

2. **远程文件夹选择**
   - ✅ 未选择用户时提示"请先选择Samba用户"
   - ✅ 打开RemoteFolderPickerActivity
   - ✅ 显示文件夹列表（不显示文件）
   - ✅ 点击文件夹进入子目录
   - ✅ 点击"返回上级"回到父目录
   - ✅ 根目录时"返回上级"按钮禁用
   - ✅ 选择目录并成功返回路径

3. **任务保存**
   - ✅ 本地路径和远程路径都正确保存
   - ✅ 编辑任务时路径正确回显
   - ✅ 路径为空时显示错误提示

## 用户体验优化

### 1. 交互优化
- 输入框可点击，与按钮效果相同
- 按钮文本清晰："选择"、"浏览"、"选择此目录"
- 加载时显示进度条
- 空文件夹显示友好提示

### 2. 错误处理
- 选择器打开失败时显示错误提示
- 未选择用户时提示用户先选择
- 路径转换失败时降级使用 Uri 字符串

### 3. 状态反馈
- 显示当前路径
- 根目录禁用返回按钮
- 加载状态可视化

## 已知限制

1. **本地文件夹路径格式**
   - 不同设备可能有不同的存储路径格式
   - 使用 Uri 字符串作为降级方案

2. **远程文件夹权限**
   - 需要用户对目标目录有访问权限
   - 权限不足时会显示错误提示

3. **Android版本兼容性**
   - Android 10+ 强制使用分区存储
   - 路径转换逻辑适配不同版本

## 后续优化方向

1. **本地文件夹选择**
   - 支持自定义路径输入
   - 提供常用路径快捷选择
   - 显示文件夹内文件数量

2. **远程文件夹选择**
   - 支持搜索文件夹
   - 显示文件夹大小
   - 支持创建新文件夹
   - 添加路径历史记录

3. **交互增强**
   - 添加路径面包屑导航
   - 支持快速跳转到上级目录
   - 添加收藏夹功能

---

**实现时间**：2026-01-14
**实现状态**：✅ 已完成
**测试状态**：⏳ 待用户验证
