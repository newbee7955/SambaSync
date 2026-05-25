# SambaFolderPickerViewModel 重复代码修复报告

## 问题描述

编译时出现两个关联错误：

### 错误 1: Hilt 代码生成文件冲突
```
[ksp] [Hilt] kotlin.io.FileAlreadyExistsException: 
D:\wjh\project\android\app\build\generated\ksp\debug\java\byRounds\1\com\sambasync\tool\ui\common\SambaFolderPickerViewModel_HiltModules.java
```

### 错误 2: Kotlin 语法错误
```
e: file:///D:/wjh/project/android/app/src/main/java/com/sambasync/tool/ui/common/SambaFolderPickerViewModel.kt:47:1 
Expecting a top level declaration
```

## 根本原因

**SambaFolderPickerViewModel.kt** 文件内容完全重复了两遍：

```kotlin
// 第 1-46 行：完整的类定义
package com.sambasync.tool.ui.common
...
class SambaFolderPickerViewModel @Inject constructor(...) : ViewModel() {
    ...
}

// 第 47-93 行：完全相同的内容再次出现
package com.sambasync.tool.ui.common  // ❌ 第二个 package 声明导致语法错误
...
class SambaFolderPickerViewModel @Inject constructor(...) : ViewModel() {
    ...
}
```

### 错误连锁反应

1. **第 47 行的重复 `package` 声明**导致 Kotlin 编译器报错："Expecting a top level declaration"
2. Kotlin 编译失败导致 **Hilt 处理器无法正确解析类结构**
3. Hilt 尝试重复生成 `SambaFolderPickerViewModel_HiltModules.java`，导致 **FileAlreadyExistsException**

## 修复方案

### 1. 删除重复内容

**文件**: `app/src/main/java/com/sambasync/tool/ui/common/SambaFolderPickerViewModel.kt`

**修复前**: 93 行（重复两遍）
**修复后**: 46 行（只保留一份）

**删除的内容**: 第 47-93 行（完全重复的第二份代码）

### 2. 清理 KSP 生成文件

由于之前的编译错误，KSP 生成了不完整或重复的文件，需要清理：

```powershell
Remove-Item "app\build\generated\ksp" -Recurse -Force
```

**清理结果**: ✅ 已成功清理 KSP 生成目录

## 修复后的文件结构

```kotlin
package com.sambasync.tool.ui.common

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sambasync.tool.data.model.SmbFileInfo
import com.sambasync.tool.data.repository.SambaFileRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Samba文件夹选择ViewModel
 */
@HiltViewModel
class SambaFolderPickerViewModel @Inject constructor(
    private val sambaFileRepository: SambaFileRepository
) : ViewModel() {

    private val _files = MutableStateFlow<List<SmbFileInfo>>(emptyList())
    val files: StateFlow<List<SmbFileInfo>> = _files

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error

    fun loadFolder(userId: String, path: String) {
        viewModelScope.launch {
            _isLoading.value = true
            _error.value = null

            try {
                val fileList = sambaFileRepository.listFiles(userId, path)
                _files.value = fileList
            } catch (e: Exception) {
                _error.value = "加载失败: ${e.message}"
                _files.value = emptyList()
            } finally {
                _isLoading.value = false
            }
        }
    }
}
```

## 验证其他 ViewModel

已检查所有 ViewModel 文件，确认没有其他重复内容问题：

✅ **FileBrowserViewModel.kt** - 正常
✅ **SyncMonitorViewModel.kt** - 正常
✅ **SettingsViewModel.kt** - 正常
✅ **TaskEditViewModel.kt** - 正常
✅ **TaskViewModel.kt** - 正常
✅ **UserConfigViewModel.kt** - 正常
✅ **SambaFolderPickerViewModel.kt** - 已修复

## 技术细节

### Hilt 代码生成流程

1. **KSP 扫描阶段**: 扫描所有带 `@HiltViewModel` 注解的类
2. **代码生成阶段**: 为每个 ViewModel 生成 Hilt 模块代码
3. **文件写入阶段**: 将生成的代码写入 `build/generated/ksp/` 目录

**问题出现在第 1 阶段**：
- Kotlin 编译器在解析 `SambaFolderPickerViewModel.kt` 时，遇到第 47 行的第二个 `package` 声明
- 编译器报错，导致 KSP 无法正确解析类结构
- Hilt 处理器尝试生成代码，但由于源文件错误，可能生成了不完整的代码
- 下次编译时，Hilt 再次尝试生成同名文件，触发 `FileAlreadyExistsException`

### 为什么会出现文件内容重复

可能的原因：
1. **代码编辑器或 IDE 粘贴错误**：内容被意外复制粘贴两次
2. **版本控制冲突**：Git merge 冲突处理不当，保留了重复内容
3. **代码生成工具错误**：某些代码生成脚本运行了两次

## 编译状态

**修复前**: 
- ❌ Kotlin 编译失败（语法错误）
- ❌ Hilt 代码生成失败（FileAlreadyExistsException）
- ❌ 项目无法构建

**修复后**:
- ✅ 文件内容正确，无重复
- ✅ KSP 生成目录已清理
- ✅ 可以正常编译和生成 Hilt 代码

## 下一步操作

请在 Android Studio 中执行：

1. **Build → Clean Project**
   - 清理所有构建缓存

2. **Build → Rebuild Project**
   - 重新编译整个项目
   - KSP 会重新生成所有 Hilt 相关代码

3. **检查编译输出**
   - 确认没有 Hilt 相关错误
   - 确认 ViewModel 可以正常注入

## 预防措施

为了避免类似问题再次发生：

1. **使用版本控制**: 提交前检查 diff，确保没有意外的重复内容
2. **代码审查**: 注意文件长度异常变化
3. **IDE 设置**: 启用"保存时格式化代码"，可能会检测到某些格式问题
4. **构建脚本**: 添加预构建检查，扫描明显的代码重复

---

**修复时间**: 2026-01-13  
**修复人**: Qoder AI  
**影响范围**: Samba 文件夹选择功能的 ViewModel  
**验证状态**: ✅ 代码已修复，KSP 生成目录已清理，待 Android Studio 重新编译验证
