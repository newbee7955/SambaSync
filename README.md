# Samba同步工具 - Android应用

## 项目简介

这是一个功能完整的安卓Samba文件同步工具，支持与远程Samba服务器进行双向自动/手动同步，对标FolderSync专业版。

### 核心特性

- ✅ 独立的Samba用户账号管理体系
- ✅ 精细化同步规则配置（冲突处理、删除策略、增量同步）
- ✅ 实时同步监控与进度可视化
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
| 开发语言 | Kotlin | 1.9.22 |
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
│   │   │   ├── local/                       # 本地数据源（Room）
│   │   │   └── remote/                      # 远程数据源（Samba）
│   │   ├── service/                         # 服务层
│   │   │   ├── SyncForegroundService.kt    # 前台服务
│   │   │   ├── SambaConnectionPool.kt      # 连接池
│   │   │   └── FileTransferService.kt      # 文件传输
│   │   ├── worker/                          # WorkManager Worker
│   │   ├── core/                            # 核心业务逻辑
│   │   │   ├── SyncEngine.kt               # 同步引擎
│   │   │   ├── ConflictResolver.kt         # 冲突解决器
│   │   │   └── ProgressTracker.kt          # 进度跟踪器
│   │   └── util/                            # 工具类
│   └── res/                                 # 资源文件
│       ├── layout/                          # 布局文件
│       ├── values/                          # 值资源
│       ├── drawable/                        # 图标资源
│       └── menu/                            # 菜单资源
└── build.gradle.kts                         # 模块配置
```

## 功能模块

### 1. 同步任务管理 (Tab1)
- 创建/编辑/删除同步任务
- 配置同步方向（本地→远程、远程→本地、双向）
- 设置冲突处理策略（本地优先、远端优先、保留两者、手动选择）
- 配置删除同步策略
- 文件过滤规则（扩展名、大小、修改时间）
- 定时同步调度（仅WiFi、充电时）

### 2. Samba用户配置 (Tab2)
- 添加/编辑/删除Samba用户
- 密码AES256加密存储
- 连接测试验证
- 导出/导入用户配置（JSON格式）
- 启用/禁用用户

### 3. Samba文件浏览 (Tab3)
- 浏览Samba服务器文件
- 文件上传/下载（支持断点续传）
- 文件删除/重命名
- 本地文件对比
- 批量操作

### 4. 同步监控 (Tab4)
- 实时展示运行中任务进度
- 扫描进度、同步进度
- 传输速率、剩余时间
- 历史记录查询
- 暂停/继续/取消操作

### 5. 设置与日志 (Tab5)
- 全局同步规则默认值
- 网络配置（仅WiFi、移动网络提醒）
- 通知配置
- 日志管理（同步日志、文件操作日志、错误日志）
- 日志导出/清理

## 开发进度

### ✅ 已完成

**Task-1: 项目框架搭建** (100%)
- ✅ Gradle配置和依赖库集成
- ✅ MVVM架构搭建（5个Fragment + ViewModel）
- ✅ Material Design 3主题配置
- ✅ Hilt依赖注入初始化
- ✅ 通知系统配置

**Task-2: Samba用户配置模块** (100%)
- ✅ Room数据库和DAO
- ✅ Jetpack Security密码加密
- ✅ JCIFS-NG连接池实现
- ✅ 用户配置Repository
- ✅ UserConfigViewModel业务逻辑
- ✅ 连接测试功能

**完成代码量**: ~1866行Kotlin代码

### 🔄 进行中

**Task-3: Samba文件浏览模块** (0%)
- 文件列表、上传下载、断点续传、文件对比功能

### 📋 待开发

- Task-4: 同步任务管理模块
- Task-5: 同步引擎核心逻辑
- Task-6: 同步监控模块
- Task-7: 设置与日志模块
- Task-8: 后台任务与通知
- Task-9: 权限适配与优化
- Task-10: 全流程测试与修复

## 构建说明

### 环境要求

- Android Studio Hedgehog | 2023.1.1 或更高版本
- JDK 17
- Android SDK 34
- Gradle 8.2
- 最低支持Android 8.0 (API 26)

### 构建步骤

1. 克隆项目
```bash
git clone <repository-url>
cd android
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

**注意**: 本项目目前处于开发阶段，部分功能尚未完全实现。请参考开发进度章节了解最新状态。
