# 连接失败问题排查指南

## 当前问题

错误信息：`连接失败: no protocol: /`

这个错误说明传递给 JCIFS-NG 的路径是 `/`，而不是完整的 `smb://server/share/` 格式。

## 可能的原因

### 1. Samba 用户配置未保存服务器地址

**检查步骤**：
1. 打开 Samba 用户配置页面
2. 查看您配置的用户（别名"家里"）
3. 确认以下信息是否已填写：
   - ✅ 服务器地址（必填）
   - ✅ 端口号（默认 445）
   - ✅ 默认共享路径（您说是 "sync"）

### 2. TaskEditActivity 未获取到用户信息

**可能原因**：
- `availableUsers` 列表为空
- 用户数据加载失败
- Spinner 选择的索引错误

## 立即排查步骤

### 步骤 1：查看 Logcat 日志

运行以下命令查看详细日志：

```bash
adb logcat | grep -E "RemoteFolderPicker|TaskEditActivity"
```

**关键日志**：
```
D/RemoteFolderPicker: === 接收到的参数 ===
D/RemoteFolderPicker: userId: xxx
D/RemoteFolderPicker: userAlias: 家里
D/RemoteFolderPicker: serverAddress: [这里应该有服务器地址]
D/RemoteFolderPicker: serverPort: 22445
D/RemoteFolderPicker: defaultSharePath: sync
D/RemoteFolderPicker: inputPath: 
```

**如果 serverAddress 为空**：
```
E/RemoteFolderPicker: 服务器地址为空！
```
说明 Samba 用户配置有问题。

### 步骤 2：检查 Samba 用户配置

#### 方法 1：通过界面检查

1. 打开应用
2. 进入"Samba 用户配置"页面
3. 找到"家里"这个用户
4. 点击编辑
5. 查看"服务器地址"字段是否有值

#### 方法 2：通过数据库检查

```bash
# 进入应用数据库
adb shell "run-as com.sambasync.tool"
cd databases
sqlite3 samba_sync.db

# 查询用户配置
SELECT userId, userAlias, serverAddress, serverPort, defaultSharePath 
FROM samba_users 
WHERE userAlias = '家里';
```

**预期输出**：
```
xxx|家里|111.229.236.242|22445|sync
```

**如果 serverAddress 列为空或 NULL**：
说明配置时未保存服务器地址。

### 步骤 3：重新配置 Samba 用户

如果发现配置有问题，请重新配置：

1. **打开 Samba 用户配置页面**
2. **编辑"家里"用户**
3. **填写以下信息**：
   - 用户别名：`家里`
   - 服务器地址：`111.229.236.242`（您的服务器 IP）
   - 端口：`22445`
   - 登录账号：您的账号
   - 密码：您的密码
   - 默认共享路径：`/sync` 或 `sync`
4. **点击"测试连接"** - 确保连接成功
5. **保存配置**

### 步骤 4：重新尝试浏览文件夹

1. 进入"新建同步任务"
2. 选择"家里"用户
3. 点击"浏览远程文件夹"
4. 查看日志和界面反馈

## 预期正确的日志输出

```
D/RemoteFolderPicker: === 接收到的参数 ===
D/RemoteFolderPicker: userId: abc-123-def
D/RemoteFolderPicker: userAlias: 家里
D/RemoteFolderPicker: serverAddress: 111.229.236.242
D/RemoteFolderPicker: serverPort: 22445
D/RemoteFolderPicker: defaultSharePath: sync
D/RemoteFolderPicker: inputPath: 

D/RemoteFolderPicker: === 开始构建路径 ===
D/RemoteFolderPicker: inputPath: 
D/RemoteFolderPicker: serverAddress: 111.229.236.242
D/RemoteFolderPicker: serverPort: 22445
D/RemoteFolderPicker: defaultSharePath: sync
D/RemoteFolderPicker: basePath: smb://111.229.236.242:22445/
D/RemoteFolderPicker: 使用默认共享: smb://111.229.236.242:22445/sync/

D/FileBrowserViewModel: 开始加载文件: userId=abc-123-def, path=smb://111.229.236.242:22445/sync/
D/FileBrowserViewModel: 成功加载 5 个文件
```

## 临时解决方案

如果重新配置后仍有问题，可以尝试：

### 方案 1：手动输入完整路径

在"新建同步任务"页面：
1. 不点击"浏览"按钮
2. 直接在"远程文件夹路径"输入框输入：`smb://111.229.236.242:22445/sync/`
3. 保存任务

### 方案 2：使用默认端口

如果可能，修改 Samba 服务器使用默认端口 445：
1. 修改 Samba 配置
2. 重启 Samba 服务
3. 在应用中配置端口为 445
4. 路径会更简洁：`smb://111.229.236.242/sync/`

## 代码修改建议

如果您能提供日志，我可以进一步优化代码。当前已添加的日志会帮助我们精确定位问题。

### 已添加的诊断日志

1. **接收参数日志**：显示从 Intent 接收到的所有参数
2. **路径构建日志**：显示路径构建的每一步
3. **错误提示优化**：服务器地址为空时给出更明确的提示

## 下一步操作

请按照以下顺序操作：

1. ✅ **重新编译安装应用**（包含新的日志代码）
2. ✅ **打开 adb logcat**
   ```bash
   adb logcat | grep RemoteFolderPicker
   ```
3. ✅ **尝试浏览远程文件夹**
4. ✅ **复制完整的日志输出**
5. ✅ **告诉我日志内容**

这样我就能准确知道哪里出了问题。

---

**更新时间**：2026-01-14 12:15
**状态**：等待用户提供日志
