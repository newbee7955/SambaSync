# UserConfigFragment 编译错误修复报告

## 修复时间
2026-01-13 18:13

## 错误清单

### 错误1: 参数类型不匹配
```
e: file:///D:/wjh/project/android/app/src/main/java/com/sambasync/tool/ui/users/UserConfigFragment.kt:54:62 
Argument type mismatch: actual type is 'kotlin.String', but 'com.sambasync.tool.data.model.SambaUser' was expected.
```
**原因**: `testConnection`方法期望接收`SambaUser`对象，但传递了`user.userId`字符串

**修复**: 
```kotlin
// 修复前
onTestClick = { user -> viewModel.testConnection(user.userId) }

// 修复后
onTestClick = { user -> viewModel.testConnection(user) }
```

### 错误2: 未解析的引用
```
e: file:///D:/wjh/project/android/app/src/main/java/com/sambasync/tool/ui/users/UserConfigFragment.kt:58:27 
Unresolved reference 'updateUserEnabled'.
```
**原因**: ViewModel中的方法名是`toggleUserEnabled`，不是`updateUserEnabled`

**修复**:
```kotlin
// 修复前
viewModel.updateUserEnabled(user.userId, enabled)

// 修复后
viewModel.toggleUserEnabled(user.userId, enabled)
```

### 错误3: 找不到参数名
```
e: file:///D:/wjh/project/android/app/src/main/java/com/sambasync/tool/ui/users/UserConfigFragment.kt:169:17 
No parameter with name 'encryptedPassword' found.
```
**原因**: `SambaUser`数据模型使用`passwordKey`字段存储密码密钥，不是`encryptedPassword`

**修复**:
```kotlin
// 修复前
encryptedPassword = password, // TODO: 加密

// 修复后
passwordKey = user?.passwordKey, // 保留原密钥，密码单独传递
```

### 错误4: 缺少参数值
```
e: file:///D:/wjh/project/android/app/src/main/java/com/sambasync/tool/ui/users/UserConfigFragment.kt:178:35 
No value passed for parameter 'password'.
```
**原因**: `addUser`和`updateUser`方法签名需要传递`password`参数

**修复**:
```kotlin
// 修复前
if (user == null) {
    viewModel.addUser(sambaUser)
} else {
    viewModel.updateUser(sambaUser)
}

// 修复后
// 密码单独传递，如果为空表示不修改密码
val newPassword = if (password.isNotEmpty()) password else null

if (user == null) {
    viewModel.addUser(sambaUser, newPassword)
} else {
    viewModel.updateUser(sambaUser, newPassword)
}
```

### 错误5: 参数类型不匹配
```
e: file:///D:/wjh/project/android/app/src/main/java/com/sambasync/tool/ui/users/UserConfigFragment.kt:194:38 
Argument type mismatch: actual type is 'kotlin.String', but 'com.sambasync.tool.data.model.SambaUser' was expected.
```
**原因**: `deleteUser`方法期望接收`SambaUser`对象，但传递了`user.userId`字符串

**修复**:
```kotlin
// 修复前
viewModel.deleteUser(user.userId)

// 修复后
viewModel.deleteUser(user)
```

## 核心问题分析

### 1. API不匹配
原始代码使用的API与实际ViewModel和数据模型定义不一致：
- 方法名错误：`updateUserEnabled` → `toggleUserEnabled`
- 参数类型错误：传递`userId: String`而不是`user: SambaUser`
- 字段名错误：`encryptedPassword` → `passwordKey`

### 2. 数据模型理解偏差
`SambaUser`采用了分离式密码存储设计：
- `passwordKey`: 存储在数据库中的密钥引用
- 实际密码: 存储在`EncryptedSharedPreferences`中
- ViewModel方法需要单独传递明文密码进行加密

### 3. 方法签名调整
为了支持密码加密存储，ViewModel的方法签名为：
```kotlin
fun addUser(user: SambaUser, password: String?)
fun updateUser(user: SambaUser, password: String? = null)
fun deleteUser(user: SambaUser)
fun testConnection(user: SambaUser)
fun toggleUserEnabled(userId: String, enabled: Boolean)
```

## 完整修复内容

### 修复1: UserConfigAdapter回调参数
```kotlin
userAdapter = UserConfigAdapter(
    onTestClick = { user -> viewModel.testConnection(user) },      // ✅ 传递完整user对象
    onEditClick = { user -> showEditUserDialog(user) },
    onDeleteClick = { user -> showDeleteConfirmDialog(user) },
    onEnabledChanged = { user, enabled -> 
        viewModel.toggleUserEnabled(user.userId, enabled)          // ✅ 使用正确方法名
    }
)
```

### 修复2: SambaUser对象构造
```kotlin
val sambaUser = SambaUser(
    userId = user?.userId ?: UUID.randomUUID().toString(),
    userAlias = alias,
    serverAddress = address,
    serverPort = port,
    loginAccount = if (isAnonymous) null else account,             // ✅ 匿名模式账号为null
    passwordKey = user?.passwordKey,                                // ✅ 保留原密钥
    isAnonymous = isAnonymous,
    defaultSharePath = sharePath,
    isEnabled = user?.isEnabled ?: true,
    lastTestTime = user?.lastTestTime,                              // ✅ 保留测试时间
    lastTestResult = user?.lastTestResult,                          // ✅ 保留测试结果
    createTime = user?.createTime ?: System.currentTimeMillis(),
    updateTime = System.currentTimeMillis()
)
```

### 修复3: 密码单独处理
```kotlin
// 密码单独传递，如果为空表示不修改密码
val newPassword = if (password.isNotEmpty()) password else null

if (user == null) {
    viewModel.addUser(sambaUser, newPassword)      // ✅ 新增用户，传递密码
} else {
    viewModel.updateUser(sambaUser, newPassword)   // ✅ 更新用户，可选密码
}
```

### 修复4: 删除用户
```kotlin
private fun showDeleteConfirmDialog(user: SambaUser) {
    MaterialAlertDialogBuilder(requireContext())
        .setTitle("删除用户")
        .setMessage(getString(R.string.user_delete_confirm))
        .setPositiveButton("删除") { _, _ ->
            viewModel.deleteUser(user)             // ✅ 传递完整user对象
        }
        .setNegativeButton("取消", null)
        .show()
}
```

## 设计优化

### 密码处理逻辑
1. **新增用户**: 必须提供密码（除非匿名访问）
2. **编辑用户**: 
   - 如果密码框为空 → 不修改密码（保留原passwordKey）
   - 如果填写密码 → 更新密码（Repository会重新加密）

### 匿名访问处理
```kotlin
loginAccount = if (isAnonymous) null else account
```
匿名模式下，账号字段设置为null，符合数据模型设计

### 测试结果保留
编辑用户时保留原有的测试时间和测试结果，避免丢失连接测试历史

## 测试建议

### 1. 新增用户测试
- 填写完整信息，点击保存
- 验证用户出现在列表中
- 检查数据库中是否正确保存

### 2. 编辑用户测试
**场景A: 不修改密码**
- 编辑用户，修改别名，密码框留空
- 保存后验证别名已更新，密码未变

**场景B: 修改密码**
- 编辑用户，输入新密码
- 保存后使用测试连接验证新密码

### 3. 匿名访问测试
- 新增用户时勾选"匿名访问"
- 验证账号和密码输入框被禁用
- 保存后检查loginAccount字段为null

### 4. 删除用户测试
- 点击删除按钮
- 确认对话框显示
- 确认删除后用户从列表消失

## 文件变更
- ✅ 修改：`app/src/main/java/com/sambasync/tool/ui/users/UserConfigFragment.kt`
  - 第54行: testConnection参数修正
  - 第58行: 方法名修正为toggleUserEnabled
  - 第168-176行: SambaUser构造参数修正
  - 第179-186行: 密码单独处理逻辑
  - 第199行: deleteUser参数修正

## 编译状态
✅ 所有5个编译错误已修复，代码应可正常编译
