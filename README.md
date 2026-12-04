# Samba同步工具 - Android应用

## 项目简介

SambaSync 在安卓手机与 SMB 共享之间按任务同步文件，支持上传、下载、双向同步和定时执行。在“同步”中新建任务，选择方向、连接和手机目录，再预览两端的变更。

### 核心特性

- ✅ 独立的Samba用户账号管理体系
- ✅ 精细化同步规则配置（冲突处理、删除策略、增量同步）
- ✅ 在运行明细查看整体字节进度、当前文件进度和实时传输速度，切到后台也可从通知查看
- ✅ 支持断点续传和错误重试
- ✅ AES256加密存储敏感信息
- ✅ 后台任务持久化（WorkManager）
- ✅ Material Design 3设计语言

## 技术架构

### 架构模式
- **MVVM** (Model-View-ViewModel)
- **Repository Pattern** (数据源抽象层)
- **Clean Architecture** (职责分离)

### 核心技术栈

| 技术领域 | 使用库 | 版本 |
|---------|-------|------|
| 开发语言 | Kotlin | 2.0.21 |
| UI框架 | Material Design 3 | 1.11.0 |
| 依赖注入 | Hilt | 2.50 |
| 数据库 | Room | 2.6.1 |
| 异步处理 | Coroutines + Flow | 1.7.3 |
| 后台任务 | WorkManager | 2.9.0 |
| Samba协议 | JCIFS-NG | 2.1.9 |
| 安全加密 | Jetpack Security | 1.1.0-alpha06 |
| 图片加载 | Glide | 4.16.0 |

### 项目结构

```
app/
├── src/main/
│   ├── java/com/sambasync/tool/
│   │   ├── SambaSyncApplication.kt          # 应用程序类
│   │   ├── ui/                              # UI层
│   │   │   ├── MainActivity.kt
│   │   │   ├── tasks/                       # 任务管理模块
│   │   │   ├── users/                       # 用户配置模块
│   │   │   ├── files/                       # 文件浏览模块
│   │   │   ├── monitor/                     # 同步监控模块
│   │   │   └── settings/                    # 设置模块
│   │   ├── data/                            # 数据层
│   │   │   ├── model/                       # 数据模型
│   │   │   ├── repository/                  # Repository
│   │   │   └── local/                       # 本地数据源（Room）
│   │   ├── service/                         # 后台服务
│   │   ├── worker/                          # WorkManager Worker
│   │   ├── core/                            # 核心业务逻辑
│   │   │   ├── sync/                        # 同步计划、运行、调度
│   │   │   ├── samba/                       # 共享连接、传输、预览
│   │   │   └── storage/                     # 手机目录授权与文件提交
│   │   └── di/                              # 依赖注入
│   └── res/                                 # 资源文件
│       ├── layout/                          # 布局文件
│       ├── values/                          # 值资源
│       ├── drawable/                        # 图标资源
│       └── menu/                            # 菜单资源
└── build.gradle.kts                         # 模块配置
```

## 功能模块

### 同步

- 创建/编辑/删除同步任务
- 配置同步方向（本地→远程、远程→本地、双向）
- 设置冲突处理策略（本地优先、远端优先、保留两者、手动选择）
- 配置删除同步策略
- 文件过滤规则（扩展名、大小、修改时间）
- 定时同步调度（仅WiFi、充电时）
- 首次通过系统目录选择器授权。升级后需要重选目录时，选择原任务对应的目录即可保留配置与历史。
- “保存任务”只保存配置。“保存并执行”提交当前核对的清单。发现同名差异和删除时，可以逐项决定。

### 连接（右上角菜单）

- 添加/编辑/删除Samba用户
- 密码AES256加密存储
- 连接测试验证
- 换密、停用或更改服务器后，重新验证连接与账号身份
- 启用/禁用用户
- 普通共享要求 SMB 签名。要求原生加密的连接会在当前客户端无法证实该能力时停止。

### 文件

- 浏览Samba服务器文件
- 列表中可见的图片和视频会显示缩略图，滚出屏幕或切换目录会取消尚未完成的加载。
- 文件上传/下载（支持断点续传）
- 文件删除/重命名
- 按类型预览文件，Office 文件可交给系统应用打开
- 批量操作

### 活动

- 实时展示运行中任务进度
- 扫描进度、同步进度
- 核对开始、结束时间和实际提交字节数
- 历史记录查询
- 暂停/继续/取消操作
- 查看各文件的成功、失败、跳过或冲突结果，可以只重试失败项。

### 设置（右上角菜单）

- 全局同步规则默认值
- 网络配置（仅WiFi、移动网络提醒）
- 通知配置
- 日志管理（同步日志、文件操作日志、错误日志）
- 导出汇总诊断，查看逐文件结果时进入对应的运行明细
- 独立控制仅扫描与预览、定时执行和删除。无法安全覆盖时可保留原件，按清单中的新文件名另存。

## 1.1.0 内测

本轮验证使用 Android 9、Android 16 模拟器和本地签名 Samba 共享。迁移、实际传输、发布包与设备覆盖范围见[五阶段验收记录](openspec/changes/harden-sync-and-redesign-workflows/verification.md)。本地复测可按[快速测试指南](QUICK_TEST_GUIDE.md)操作。

## 构建说明

### 环境要求

- 使用 IDE 时选择支持 Android Gradle Plugin 8.13.2 的 Android Studio 版本
- JDK 17 或 21，本轮构建使用 JDK 21
- Android SDK 34
- Gradle 8.13，使用仓库自带的 Wrapper
- 最低支持Android 8.0 (API 26)

### 构建步骤

1. 克隆项目
```bash
git clone https://github.com/newbee7955/SambaSync.git
cd SambaSync
```

2. 使用Android Studio打开项目

3. Gradle同步
```bash
./gradlew build
```

4. 运行应用
```bash
./gradlew installDebug
```

### 生成APK

```bash
# Debug版本
./gradlew assembleDebug

# Release版本（需配置签名）
./gradlew assembleRelease
```

## 许可协议

Apache License 2.0

## 开发团队

- 架构设计：基于MVVM + Clean Architecture
- UI设计：遵循Material Design 3规范
- 安全设计：AES256加密 + Android Keystore

---

正式分批发布、实体手机和商用 NAS 的验收进度见[任务清单](openspec/changes/harden-sync-and-redesign-workflows/tasks.md)。
