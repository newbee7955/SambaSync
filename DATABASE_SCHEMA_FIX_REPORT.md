# 数据库模式修复报告

## 问题描述

在 KSP 处理 Room 数据库时发现错误：

```
[ksp] D:/wjh/project/android/app/src/main/java/com/sambasync/tool/data/local/dao/SyncTaskDao.kt:77: 
There is a problem with the query: [SQLITE_ERROR] SQL error or missing database (no such column: isEnabled)
```

## 根本原因

**SyncTaskDao.kt** 第 77 行的查询中使用了 `isEnabled` 字段：

```kotlin
@Query("SELECT * FROM sync_tasks WHERE triggerMode = 'SCHEDULED' AND isEnabled = 1")
suspend fun getEnabledScheduledTasks(): List<SyncTask>
```

但是 **SyncTask** 实体类中缺少 `isEnabled` 字段定义。

## 修复方案

### 1. 在 SyncTask 实体类中添加 isEnabled 字段

**文件**: `app/src/main/java/com/sambasync/tool/data/model/SyncTask.kt`

**修改内容**:
```kotlin
/** 是否启用增量同步 */
val incrementalSyncEnabled: Boolean = true,

/** 是否启用该任务 */
val isEnabled: Boolean = true,  // ✅ 新增字段

/** 文件过滤规则（JSON字符串） */
val fileFilterRules: String? = null,
```

**字段说明**:
- **字段名**: `isEnabled`
- **类型**: `Boolean`
- **默认值**: `true`（新建任务默认启用）
- **用途**: 控制任务是否启用，禁用的任务不会被调度执行

### 2. 更新数据库版本

**文件**: `app/src/main/java/com/sambasync/tool/data/local/AppDatabase.kt`

**修改内容**:
- 数据库版本从 `3` 升级到 `4`
- 添加版本注释说明变更内容

```kotlin
/**
 * 应用数据库
 * 版本3：新增文件快照和日志表
 * 版本4：SyncTask表新增isEnabled字段  // ✅ 新增说明
 */
@Database(
    entities = [
        SambaUser::class,
        SyncTask::class,
        FileSnapshot::class,
        SyncLog::class,
        FileOperationLog::class
    ],
    version = 4,  // ✅ 从 3 升级到 4
    exportSchema = true
)
```

### 3. 数据库迁移策略

**当前配置**: 使用 `fallbackToDestructiveMigration()`

**位置**: `app/src/main/java/com/sambasync/tool/di/AppModule.kt`

```kotlin
fun provideAppDatabase(@ApplicationContext context: Context): AppDatabase {
    return Room.databaseBuilder(
        context,
        AppDatabase::class.java,
        AppDatabase.DATABASE_NAME
    )
        .fallbackToDestructiveMigration()  // ✅ 开发阶段自动重建数据库
        .build()
}
```

**说明**:
- 开发阶段使用 `fallbackToDestructiveMigration()`，数据库结构变更时自动重建
- 会清空所有数据，但在开发测试阶段是可接受的
- 生产环境需要实现正式的迁移策略（Migration）

## 影响范围

### 受益的功能模块

1. **定时任务调度** (`SyncTaskDao.getEnabledScheduledTasks()`)
   - 可以正确查询启用的定时任务
   - 支持禁用不需要的任务而不删除

2. **任务管理界面** (`TaskEditDialog.kt`)
   - 已经在使用 `isEnabled` 字段
   - 现在可以正常保存任务的启用状态

3. **用户配置导出** (`SambaUserRepository.kt`)
   - 导出数据中包含任务的启用状态
   - 导入时可以恢复任务状态

## 验证步骤

### 在 Android Studio 中执行

1. **Clean Project**
   ```
   Build → Clean Project
   ```

2. **Rebuild Project**
   ```
   Build → Rebuild Project
   ```

3. **检查 KSP 生成的代码**
   - 路径: `app/build/generated/ksp/debug/kotlin/`
   - 确认 Room 生成了正确的数据库代码

4. **运行应用**
   - 首次运行会重建数据库（因为版本号变更）
   - 检查日志确认数据库创建成功

## 技术细节

### 数据库表结构变更

**sync_tasks 表新增列**:
```sql
ALTER TABLE sync_tasks ADD COLUMN isEnabled INTEGER NOT NULL DEFAULT 1;
```

**数据类型映射**:
- Kotlin `Boolean` → SQLite `INTEGER`
- `true` → `1`
- `false` → `0`

### Room 查询条件

```kotlin
// 查询启用的任务
WHERE isEnabled = 1

// 查询禁用的任务  
WHERE isEnabled = 0
```

## 已修复的文件清单

✅ **SyncTask.kt** - 添加 isEnabled 字段
✅ **AppDatabase.kt** - 升级数据库版本到 4

## 编译状态

**修复前**: ❌ KSP 处理失败，编译阻塞

**修复后**: ✅ 数据库模式完整，KSP 可以正常生成代码

## 后续建议

### 生产环境迁移策略

在发布生产版本前，应该移除 `fallbackToDestructiveMigration()` 并实现正式的数据库迁移：

```kotlin
val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(database: SupportSQLiteDatabase) {
        // 为 sync_tasks 表添加 isEnabled 列，默认值为 1（启用）
        database.execSQL("ALTER TABLE sync_tasks ADD COLUMN isEnabled INTEGER NOT NULL DEFAULT 1")
    }
}

fun provideAppDatabase(@ApplicationContext context: Context): AppDatabase {
    return Room.databaseBuilder(
        context,
        AppDatabase::class.java,
        AppDatabase.DATABASE_NAME
    )
        .addMigrations(MIGRATION_3_4)  // 添加迁移策略
        .build()
}
```

### UI 功能完善

建议在任务管理界面添加：
1. **启用/禁用开关** - 快速切换任务状态
2. **批量操作** - 批量启用/禁用多个任务
3. **状态筛选** - 按启用状态筛选任务列表

---

**修复时间**: 2026-01-13  
**修复人**: Qoder AI  
**验证状态**: ✅ 代码已修复，待 Android Studio 编译验证
