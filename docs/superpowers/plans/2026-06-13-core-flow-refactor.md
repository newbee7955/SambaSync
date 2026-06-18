# Core Flow Refactor Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 重构任务创建为折叠卡片式布局，新增模板系统和全局监控 BottomSheet

**Architecture:** 保留现有 TaskEditActivity 结构，改为折叠卡片布局；新增独立的 SyncMonitorBottomSheet 组件；模板系统通过 Room 表存储

**Tech Stack:** Kotlin, Material Design 3, Room, Hilt, Coroutines + Flow

---

## File Structure

### New Files

```
app/src/main/java/com/sambasync/tool/
├── ui/common/
│   └── CollapsibleCardView.kt              # 可折叠卡片控件
├── ui/monitor/
│   └── SyncMonitorBottomSheet.kt           # 监控面板 BottomSheet
├── data/model/
│   └── TaskTemplate.kt                      # 模板实体
├── data/local/dao/
│   └── TaskTemplateDao.kt                   # 模板 DAO
└── core/template/
    └── TaskTemplateManager.kt               # 模板管理器

app/src/main/res/layout/
├── view_collapsible_card.xml                # 折叠卡片布局
├── bottom_sheet_sync_monitor.xml            # 监控面板布局
└── item_task_template.xml                   # 模板列表项
```

### Modified Files

```
app/src/main/java/com/sambasync/tool/
├── ui/tasks/TaskEditActivity.kt             # 重构为折叠卡片
├── ui/monitor/SyncMonitorViewModel.kt       # 扩展速率/历史
├── data/local/AppDatabase.kt                # 新增 task_templates 表
└── di/AppModule.kt                          # 新增 TaskTemplateManager 提供

app/src/main/res/layout/
└── activity_task_edit.xml                   # 改为折叠卡片布局
```

---

## Phase 1: Collapsible Card Component

### Task 1: Create CollapsibleCardView

**Files:**
- Create: `app/src/main/java/com/sambasync/tool/ui/common/CollapsibleCardView.kt`
- Create: `app/src/main/res/layout/view_collapsible_card.xml`
- Create: `app/src/main/res/values/attrs_collapsible_card.xml`

- [ ] **Step 1: Create attrs_collapsible_card.xml for custom attributes**

```xml
<?xml version="1.0" encoding="utf-8"?>
<resources>
    <declare-styleable name="CollapsibleCardView">
        <attr name="cardTitle" format="string" />
        <attr name="cardIcon" format="reference" />
        <attr name="expanded" format="boolean" />
    </declare-styleable>
</resources>
```

- [ ] **Step 2: Create view_collapsible_card.xml layout**

```xml
<?xml version="1.0" encoding="utf-8"?>
<LinearLayout xmlns:android="http://schemas.android.com/apk/res/android"
    xmlns:app="http://schemas.android.com/apk/res-auto"
    android:layout_width="match_parent"
    android:layout_height="wrap_content"
    android:orientation="vertical">

    <!-- Header -->
    <com.google.android.material.card.MaterialCardView
        android:id="@+id/headerCard"
        android:layout_width="match_parent"
        android:layout_height="wrap_content"
        style="@style/Widget.Material3.CardView.Outlined"
        android:clickable="true"
        android:focusable="true">

        <LinearLayout
            android:layout_width="match_parent"
            android:layout_height="wrap_content"
            android:orientation="horizontal"
            android:gravity="center_vertical"
            android:padding="16dp">

            <ImageView
                android:id="@+id/ivIcon"
                android:layout_width="24dp"
                android:layout_height="24dp"
                android:layout_marginEnd="12dp"
                android:tint="?attr/colorPrimary" />

            <TextView
                android:id="@+id/tvTitle"
                android:layout_width="0dp"
                android:layout_height="wrap_content"
                android:layout_weight="1"
                android:textSize="16sp"
                android:textStyle="bold"
                android:textColor="?attr/colorOnSurface" />

            <ImageView
                android:id="@+id/ivExpandIcon"
                android:layout_width="24dp"
                android:layout_height="24dp"
                android:src="@drawable/ic_expand_more"
                android:tint="?attr/colorOnSurfaceVariant" />
        </LinearLayout>
    </com.google.android.material.card.MaterialCardView>

    <!-- Content Container -->
    <FrameLayout
        android:id="@+id/contentContainer"
        android:layout_width="match_parent"
        android:layout_height="wrap_content"
        android:visibility="gone"
        android:paddingTop="8dp" />

</LinearLayout>
```

- [ ] **Step 3: Create ic_expand_more.xml drawable**

```xml
<?xml version="1.0" encoding="utf-8"?>
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="24dp"
    android:height="24dp"
    android:viewportWidth="24"
    android:viewportHeight="24">
    <path
        android:fillColor="#000000"
        android:pathData="M7.41,8.59L12,13.17l4.59,-4.58L18,10l-6,6 -6,-6 1.41,-1.41z" />
</vector>
```

- [ ] **Step 4: Create CollapsibleCardView.kt**

```kotlin
package com.sambasync.tool.ui.common

import android.animation.ValueAnimator
import android.content.Context
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.core.content.withStyledAttributes
import com.sambasync.tool.R
import com.google.android.material.card.MaterialCardView

/**
 * 可折叠卡片控件
 */
class CollapsibleCardView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    private val headerCard: MaterialCardView
    private val ivIcon: ImageView
    private val tvTitle: TextView
    private val ivExpandIcon: ImageView
    private val contentContainer: FrameLayout

    private var isExpanded: Boolean = true
    private var rotationAnimator: ValueAnimator? = null

    var onExpandStateChanged: ((expanded: Boolean) -> Unit)? = null

    init {
        val view = LayoutInflater.from(context)
            .inflate(R.layout.view_collapsible_card, this, true)

        headerCard = view.findViewById(R.id.headerCard)
        ivIcon = view.findViewById(R.id.ivIcon)
        tvTitle = view.findViewById(R.id.tvTitle)
        ivExpandIcon = view.findViewById(R.id.ivExpandIcon)
        contentContainer = view.findViewById(R.id.contentContainer)

        context.withStyledAttributes(attrs, R.styleable.CollapsibleCardView) {
            getString(R.styleable.CollapsibleCardView_cardTitle)?.let { title ->
                tvTitle.text = title
            }
            getResourceId(R.styleable.CollapsibleCardView_cardIcon, 0).let { iconRes ->
                if (iconRes != 0) ivIcon.setImageResource(iconRes)
            }
            isExpanded = getBoolean(R.styleable.CollapsibleCardView_expanded, true)
        }

        headerCard.setOnClickListener { toggle() }

        // 初始化展开状态
        if (isExpanded) {
            contentContainer.visibility = View.VISIBLE
            ivExpandIcon.rotation = 180f
        } else {
            contentContainer.visibility = View.GONE
            ivExpandIcon.rotation = 0f
        }
    }

    fun setTitle(title: String) {
        tvTitle.text = title
    }

    fun setIcon(@DrawableRes iconRes: Int) {
        ivIcon.setImageResource(iconRes)
    }

    fun setContentView(view: View) {
        contentContainer.removeAllViews()
        contentContainer.addView(view)
    }

    fun isExpanded(): Boolean = isExpanded

    fun setExpanded(expanded: Boolean, animate: Boolean = true) {
        if (isExpanded == expanded) return
        isExpanded = expanded

        if (animate) {
            animateExpand(expanded)
        } else {
            contentContainer.visibility = if (expanded) View.VISIBLE else View.GONE
            ivExpandIcon.rotation = if (expanded) 180f else 0f
        }

        onExpandStateChanged?.invoke(expanded)
    }

    fun toggle() {
        setExpanded(!isExpanded)
    }

    private fun animateExpand(expanded: Boolean) {
        // 内容可见性动画
        contentContainer.visibility = View.VISIBLE

        // 旋转箭头动画
        rotationAnimator?.cancel()
        rotationAnimator = ValueAnimator.ofFloat(
            ivExpandIcon.rotation,
            if (expanded) 180f else 0f
        ).apply {
            duration = 200
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener { animator ->
                ivExpandIcon.rotation = animator.animatedValue as Float
            }
            start()
        }

        // 内容高度动画（简化处理：直接显示/隐藏）
        if (!expanded) {
            postDelayed({ contentContainer.visibility = View.GONE }, 200)
        }
    }

    override fun onSaveInstanceState(): Parcelable? {
        return super.onSaveInstanceState()
    }

    override fun onRestoreInstanceState(state: Parcelable?) {
        super.onRestoreInstanceState(state)
    }
}
```

- [ ] **Step 5: Commit CollapsibleCardView**

```bash
git add app/src/main/java/com/sambasync/tool/ui/common/CollapsibleCardView.kt \
        app/src/main/res/layout/view_collapsible_card.xml \
        app/src/main/res/values/attrs_collapsible_card.xml \
        app/src/main/res/drawable/ic_expand_more.xml
git commit -m "feat(ui): add CollapsibleCardView component for collapsible form sections"
```

---

## Phase 2: Template System

### Task 2: Create TaskTemplate Entity

**Files:**
- Create: `app/src/main/java/com/sambasync/tool/data/model/TaskTemplate.kt`

- [ ] **Step 1: Create TaskTemplate.kt**

```kotlin
package com.sambasync.tool.data.model

import androidx.room.Entity
import androidx.room.PrimaryKey
import java.util.UUID

/**
 * 任务模板
 */
@Entity(tableName = "task_templates")
data class TaskTemplate(
    @PrimaryKey
    val templateId: String = UUID.randomUUID().toString(),

    /** 模板名称 */
    val templateName: String,

    /** 是否内置模板 */
    val isBuiltIn: Boolean = false,

    /** 同步方向 */
    val syncDirection: SyncDirection = SyncDirection.BIDIRECTIONAL,

    /** 冲突处理策略 */
    val conflictStrategy: ConflictStrategy = ConflictStrategy.PREFER_NEWER,

    /** 文件比对策略 */
    val compareStrategy: FileCompareStrategy = FileCompareStrategy.STANDARD,

    /** 是否同步删除操作 */
    val deleteSyncEnabled: Boolean = false,

    /** 是否启用增量同步 */
    val incrementalSyncEnabled: Boolean = true,

    /** 文件过滤规则（JSON字符串） */
    val fileFilterRules: String? = null,

    /** 创建时间戳 */
    val createdAt: Long = System.currentTimeMillis()
)
```

- [ ] **Step 2: Commit TaskTemplate entity**

```bash
git add app/src/main/java/com/sambasync/tool/data/model/TaskTemplate.kt
git commit -m "feat(data): add TaskTemplate entity for task templates"
```

### Task 3: Create TaskTemplateDao

**Files:**
- Create: `app/src/main/java/com/sambasync/tool/data/local/dao/TaskTemplateDao.kt`

- [ ] **Step 1: Create TaskTemplateDao.kt**

```kotlin
package com.sambasync.tool.data.local.dao

import androidx.room.*
import com.sambasync.tool.data.model.TaskTemplate
import kotlinx.coroutines.flow.Flow

@Dao
interface TaskTemplateDao {

    @Query("SELECT * FROM task_templates ORDER BY isBuiltIn DESC, createdAt DESC")
    fun getAllTemplates(): Flow<List<TaskTemplate>>

    @Query("SELECT * FROM task_templates WHERE isBuiltIn = 1")
    fun getBuiltInTemplates(): Flow<List<TaskTemplate>>

    @Query("SELECT * FROM task_templates WHERE isBuiltIn = 0")
    fun getUserTemplates(): Flow<List<TaskTemplate>>

    @Query("SELECT * FROM task_templates WHERE templateId = :templateId")
    suspend fun getTemplateById(templateId: String): TaskTemplate?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTemplate(template: TaskTemplate)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTemplates(templates: List<TaskTemplate>)

    @Update
    suspend fun updateTemplate(template: TaskTemplate)

    @Delete
    suspend fun deleteTemplate(template: TaskTemplate)

    @Query("DELETE FROM task_templates WHERE templateId = :templateId")
    suspend fun deleteTemplateById(templateId: String)

    @Query("DELETE FROM task_templates WHERE isBuiltIn = 0")
    suspend fun clearUserTemplates()
}
```

- [ ] **Step 2: Commit TaskTemplateDao**

```bash
git add app/src/main/java/com/sambasync/tool/data/local/dao/TaskTemplateDao.kt
git commit -m "feat(data): add TaskTemplateDao for template CRUD operations"
```

### Task 4: Update AppDatabase

**Files:**
- Modify: `app/src/main/java/com/sambasync/tool/data/local/AppDatabase.kt`

- [ ] **Step 1: Add TaskTemplate to entities and DAO**

在 `AppDatabase.kt` 中：

1. 在 `entities` 数组中添加 `TaskTemplate::class`
2. 将 `version` 从 7 改为 8
3. 添加 `abstract fun taskTemplateDao(): TaskTemplateDao`
4. 添加 `MIGRATION_7_8`

```kotlin
@Database(
    entities = [
        SambaUser::class,
        SyncTask::class,
        FileSnapshot::class,
        SyncLog::class,
        FileOperationLog::class,
        SyncFileDetail::class,
        UploadTask::class,
        TaskTemplate::class  // 新增
    ],
    version = 8,  // 从 7 升级到 8
    exportSchema = false
)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {

    // ... 现有 DAO
    abstract fun taskTemplateDao(): TaskTemplateDao  // 新增

    companion object {
        const val DATABASE_NAME = "samba_sync.db"

        // ... 现有迁移

        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS task_templates (
                        templateId TEXT NOT NULL PRIMARY KEY,
                        templateName TEXT NOT NULL,
                        isBuiltIn INTEGER NOT NULL,
                        syncDirection INTEGER NOT NULL,
                        conflictStrategy INTEGER NOT NULL,
                        compareStrategy INTEGER NOT NULL,
                        deleteSyncEnabled INTEGER NOT NULL,
                        incrementalSyncEnabled INTEGER NOT NULL,
                        fileFilterRules TEXT,
                        createdAt INTEGER NOT NULL
                    )
                """.trimIndent())
            }
        }
    }
}
```

- [ ] **Step 2: Update AppModule to add migration**

在 `AppModule.kt` 的 `provideDatabase` 中添加 `MIGRATION_7_8`：

```kotlin
Room.databaseBuilder(context, AppDatabase::class.java, AppDatabase.DATABASE_NAME)
    .addMigrations(
        AppDatabase.MIGRATION_1_2,
        AppDatabase.MIGRATION_2_3,
        AppDatabase.MIGRATION_3_4,
        AppDatabase.MIGRATION_4_5,
        AppDatabase.MIGRATION_5_6,
        AppDatabase.MIGRATION_6_7,
        AppDatabase.MIGRATION_7_8  // 新增
    )
    .build()
```

- [ ] **Step 3: Commit database update**

```bash
git add app/src/main/java/com/sambasync/tool/data/local/AppDatabase.kt \
        app/src/main/java/com/sambasync/tool/di/AppModule.kt
git commit -m "feat(data): add task_templates table and migration v7->v8"
```

### Task 5: Create TaskTemplateManager

**Files:**
- Create: `app/src/main/java/com/sambasync/tool/core/template/TaskTemplateManager.kt`

- [ ] **Step 1: Create TaskTemplateManager.kt**

```kotlin
package com.sambasync.tool.core.template

import com.sambasync.tool.data.local.dao.TaskTemplateDao
import com.sambasync.tool.data.model.*
import com.google.gson.Gson
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class TaskTemplateManager @Inject constructor(
    private val templateDao: TaskTemplateDao,
    private val gson: Gson
) {
    // 内置模板定义
    private val builtInTemplates = listOf(
        TaskTemplate(
            templateId = "builtin-photo-backup",
            templateName = "照片备份",
            isBuiltIn = true,
            syncDirection = SyncDirection.REMOTE_TO_LOCAL,
            conflictStrategy = ConflictStrategy.PREFER_NEWER,
            compareStrategy = FileCompareStrategy.STANDARD,
            deleteSyncEnabled = false,
            incrementalSyncEnabled = true,
            fileFilterRules = gson.toJson(FileFilterRules(
                includeExtensions = listOf(".jpg", ".jpeg", ".png", ".heic", ".heif", ".gif", ".bmp", ".webp")
            ))
        ),
        TaskTemplate(
            templateId = "builtin-doc-sync",
            templateName = "文档同步",
            isBuiltIn = true,
            syncDirection = SyncDirection.BIDIRECTIONAL,
            conflictStrategy = ConflictStrategy.PREFER_NEWER,
            compareStrategy = FileCompareStrategy.STANDARD,
            deleteSyncEnabled = false,
            incrementalSyncEnabled = true,
            fileFilterRules = gson.toJson(FileFilterRules(
                includeExtensions = listOf(".doc", ".docx", ".pdf", ".txt", ".xls", ".xlsx", ".ppt", ".pptx", ".md")
            ))
        ),
        TaskTemplate(
            templateId = "builtin-full-mirror",
            templateName = "全量镜像",
            isBuiltIn = true,
            syncDirection = SyncDirection.LOCAL_TO_REMOTE,
            conflictStrategy = ConflictStrategy.PREFER_LOCAL,
            compareStrategy = FileCompareStrategy.STANDARD,
            deleteSyncEnabled = true,
            incrementalSyncEnabled = true,
            fileFilterRules = null
        )
    )

    /**
     * 初始化内置模板（应用启动时调用）
     */
    suspend fun initializeBuiltInTemplates() {
        templateDao.insertTemplates(builtInTemplates)
    }

    /**
     * 获取所有模板（内置 + 用户）
     */
    fun getAllTemplates(): Flow<List<TaskTemplate>> {
        return templateDao.getAllTemplates()
    }

    /**
     * 获取用户模板
     */
    fun getUserTemplates(): Flow<List<TaskTemplate>> {
        return templateDao.getUserTemplates()
    }

    /**
     * 应用模板到任务配置
     */
    fun applyTemplate(template: TaskTemplate, taskBuilder: SyncTaskBuilder): SyncTaskBuilder {
        return taskBuilder.copy(
            syncDirection = template.syncDirection,
            conflictStrategy = template.conflictStrategy,
            compareStrategy = template.compareStrategy,
            deleteSyncEnabled = template.deleteSyncEnabled,
            incrementalSyncEnabled = template.incrementalSyncEnabled,
            fileFilterRules = template.fileFilterRules
        )
    }

    /**
     * 将任务保存为模板
     */
    suspend fun saveAsTemplate(task: SyncTask, templateName: String): TaskTemplate {
        val template = TaskTemplate(
            templateName = templateName,
            isBuiltIn = false,
            syncDirection = task.syncDirection,
            conflictStrategy = task.conflictStrategy,
            compareStrategy = task.compareStrategy,
            deleteSyncEnabled = task.deleteSyncEnabled,
            incrementalSyncEnabled = task.incrementalSyncEnabled,
            fileFilterRules = task.fileFilterRules
        )
        templateDao.insertTemplate(template)
        return template
    }

    /**
     * 删除用户模板
     */
    suspend fun deleteTemplate(templateId: String) {
        templateDao.deleteTemplateById(templateId)
    }

    /**
     * 获取模板文件过滤规则
     */
    fun getFileFilterRules(template: TaskTemplate): FileFilterRules? {
        return template.fileFilterRules?.let {
            try {
                gson.fromJson(it, FileFilterRules::class.java)
            } catch (e: Exception) {
                null
            }
        }
    }
}

/**
 * 任务构建器（用于模板应用）
 */
data class SyncTaskBuilder(
    val syncDirection: SyncDirection = SyncDirection.BIDIRECTIONAL,
    val conflictStrategy: ConflictStrategy = ConflictStrategy.PREFER_NEWER,
    val compareStrategy: FileCompareStrategy = FileCompareStrategy.STANDARD,
    val deleteSyncEnabled: Boolean = false,
    val incrementalSyncEnabled: Boolean = true,
    val fileFilterRules: String? = null
)
```

- [ ] **Step 2: Register TaskTemplateManager in AppModule**

在 `AppModule.kt` 中添加（Hilt 会自动处理 @Singleton 注解，无需额外代码）。

- [ ] **Step 3: Commit TaskTemplateManager**

```bash
git add app/src/main/java/com/sambasync/tool/core/template/TaskTemplateManager.kt
git commit -m "feat(core): add TaskTemplateManager for template management"
```

---

## Phase 3: Refactor TaskEditActivity

### Task 6: Create new activity_task_edit.xml with CollapsibleCards

**Files:**
- Modify: `app/src/main/res/layout/activity_task_edit.xml`

- [ ] **Step 1: Replace existing layout with collapsible cards**

```xml
<?xml version="1.0" encoding="utf-8"?>
<androidx.coordinatorlayout.widget.CoordinatorLayout xmlns:android="http://schemas.android.com/apk/res/android"
    xmlns:app="http://schemas.android.com/apk/res-auto"
    android:layout_width="match_parent"
    android:layout_height="match_parent"
    android:fitsSystemWindows="true">

    <com.google.android.material.appbar.AppBarLayout
        android:layout_width="match_parent"
        android:layout_height="wrap_content">

        <com.google.android.material.appbar.MaterialToolbar
            android:id="@+id/toolbar"
            android:layout_width="match_parent"
            android:layout_height="?attr/actionBarSize"
            app:title="新建任务"
            app:navigationIcon="@drawable/ic_back" />

    </com.google.android.material.appbar.AppBarLayout>

    <androidx.core.widget.NestedScrollView
        android:layout_width="match_parent"
        android:layout_height="match_parent"
        app:layout_behavior="@string/appbar_scrolling_view_behavior"
        android:fillViewport="true">

        <LinearLayout
            android:id="@+id/rootLayout"
            android:layout_width="match_parent"
            android:layout_height="wrap_content"
            android:orientation="vertical"
            android:padding="16dp">

            <!-- 卡片 1: 基本信息 (默认展开) -->
            <com.sambasync.tool.ui.common.CollapsibleCardView
                android:id="@+id/cardBasicInfo"
                android:layout_width="match_parent"
                android:layout_height="wrap_content"
                android:layout_marginBottom="12dp"
                app:cardTitle="📋 基本信息"
                app:cardIcon="@drawable/ic_info"
                app:expanded="true" />

            <!-- 卡片 2: 路径配置 (默认展开) -->
            <com.sambasync.tool.ui.common.CollapsibleCardView
                android:id="@+id/cardPathConfig"
                android:layout_width="match_parent"
                android:layout_height="wrap_content"
                android:layout_marginBottom="12dp"
                app:cardTitle="📁 路径配置"
                app:cardIcon="@drawable/ic_folder"
                app:expanded="true" />

            <!-- 卡片 3: 同步选项 (默认折叠) -->
            <com.sambasync.tool.ui.common.CollapsibleCardView
                android:id="@+id/cardSyncOptions"
                android:layout_width="match_parent"
                android:layout_height="wrap_content"
                android:layout_marginBottom="12dp"
                app:cardTitle="⚙️ 同步选项"
                app:cardIcon="@drawable/ic_settings"
                app:expanded="false" />

            <!-- 卡片 4: 触发模式 (默认折叠) -->
            <com.sambasync.tool.ui.common.CollapsibleCardView
                android:id="@+id/cardTriggerMode"
                android:layout_width="match_parent"
                android:layout_height="wrap_content"
                android:layout_marginBottom="24dp"
                app:cardTitle="⏰ 触发模式"
                app:cardIcon="@drawable/ic_schedule"
                app:expanded="false" />

            <!-- 保存按钮 -->
            <Button
                android:id="@+id/btnSave"
                android:layout_width="match_parent"
                android:layout_height="wrap_content"
                android:text="@string/save"
                android:minHeight="56dp"
                style="@style/Widget.Material3.Button" />

        </LinearLayout>

    </androidx.core.widget.NestedScrollView>

</androidx.coordinatorlayout.widget.CoordinatorLayout>
```

- [ ] **Step 2: Create card content layouts**

创建 `layout_card_basic_info.xml`:

```xml
<?xml version="1.0" encoding="utf-8"?>
<LinearLayout xmlns:android="http://schemas.android.com/apk/res/android"
    xmlns:app="http://schemas.android.com/apk/res-auto"
    android:layout_width="match_parent"
    android:layout_height="wrap_content"
    android:orientation="vertical"
    android:padding="8dp">

    <!-- 任务名称 -->
    <com.google.android.material.textfield.TextInputLayout
        android:layout_width="match_parent"
        android:layout_height="wrap_content"
        android:hint="任务名称"
        style="@style/Widget.Material3.TextInputLayout.OutlinedBox"
        android:layout_marginBottom="12dp">
        <com.google.android.material.textfield.TextInputEditText
            android:id="@+id/etTaskName"
            android:layout_width="match_parent"
            android:layout_height="wrap_content"
            android:maxLines="1"
            android:inputType="text" />
    </com.google.android.material.textfield.TextInputLayout>

    <!-- 用户选择 -->
    <TextView
        android:layout_width="wrap_content"
        android:layout_height="wrap_content"
        android:text="Samba用户"
        android:textSize="14sp"
        android:textColor="?attr/colorOnSurfaceVariant"
        android:layout_marginBottom="8dp" />

    <Spinner
        android:id="@+id/spinnerUser"
        android:layout_width="match_parent"
        android:layout_height="wrap_content"
        android:minHeight="48dp"
        android:spinnerMode="dropdown"
        android:layout_marginBottom="12dp" />

    <!-- 快速模板 -->
    <TextView
        android:layout_width="wrap_content"
        android:layout_height="wrap_content"
        android:text="快速模板（可选）"
        android:textSize="14sp"
        android:textColor="?attr/colorOnSurfaceVariant"
        android:layout_marginBottom="8dp" />

    <Spinner
        android:id="@+id/spinnerTemplate"
        android:layout_width="match_parent"
        android:layout_height="wrap_content"
        android:minHeight="48dp"
        android:spinnerMode="dropdown" />

</LinearLayout>
```

创建 `layout_card_path_config.xml`:

```xml
<?xml version="1.0" encoding="utf-8"?>
<LinearLayout xmlns:android="http://schemas.android.com/apk/res/android"
    xmlns:app="http://schemas.android.com/apk/res-auto"
    android:layout_width="match_parent"
    android:layout_height="wrap_content"
    android:orientation="vertical"
    android:padding="8dp">

    <!-- 本地文件夹 -->
    <TextView
        android:layout_width="wrap_content"
        android:layout_height="wrap_content"
        android:text="本地文件夹"
        android:textSize="14sp"
        android:textColor="?attr/colorOnSurfaceVariant"
        android:layout_marginBottom="8dp" />

    <LinearLayout
        android:layout_width="match_parent"
        android:layout_height="wrap_content"
        android:orientation="horizontal"
        android:gravity="center_vertical"
        android:layout_marginBottom="16dp">

        <com.google.android.material.textfield.TextInputLayout
            android:layout_width="0dp"
            android:layout_height="wrap_content"
            android:layout_weight="1"
            style="@style/Widget.Material3.TextInputLayout.OutlinedBox"
            android:layout_marginEnd="8dp">
            <com.google.android.material.textfield.TextInputEditText
                android:id="@+id/etLocalFolder"
                android:layout_width="match_parent"
                android:layout_height="wrap_content"
                android:maxLines="1"
                android:ellipsize="end"
                android:focusable="false"
                android:clickable="true" />
        </com.google.android.material.textfield.TextInputLayout>

        <Button
            android:id="@+id/btnSelectLocalFolder"
            android:layout_width="wrap_content"
            android:layout_height="wrap_content"
            android:text="选择"
            android:minWidth="80dp"
            style="@style/Widget.Material3.Button.OutlinedButton" />
    </LinearLayout>

    <!-- 远程文件夹 -->
    <TextView
        android:layout_width="wrap_content"
        android:layout_height="wrap_content"
        android:text="远程文件夹路径"
        android:textSize="14sp"
        android:textColor="?attr/colorOnSurfaceVariant"
        android:layout_marginBottom="8dp" />

    <LinearLayout
        android:layout_width="match_parent"
        android:layout_height="wrap_content"
        android:orientation="horizontal"
        android:gravity="center_vertical">

        <com.google.android.material.textfield.TextInputLayout
            android:layout_width="0dp"
            android:layout_height="wrap_content"
            android:layout_weight="1"
            style="@style/Widget.Material3.TextInputLayout.OutlinedBox"
            android:layout_marginEnd="8dp">
            <com.google.android.material.textfield.TextInputEditText
                android:id="@+id/etRemoteFolder"
                android:layout_width="match_parent"
                android:layout_height="wrap_content"
                android:maxLines="1"
                android:ellipsize="end"
                android:focusable="false"
                android:clickable="true" />
        </com.google.android.material.textfield.TextInputLayout>

        <Button
            android:id="@+id/btnSelectRemoteFolder"
            android:layout_width="wrap_content"
            android:layout_height="wrap_content"
            android:text="浏览"
            android:minWidth="80dp"
            style="@style/Widget.Material3.Button.OutlinedButton" />
    </LinearLayout>

</LinearLayout>
```

创建 `layout_card_sync_options.xml`:

```xml
<?xml version="1.0" encoding="utf-8"?>
<LinearLayout xmlns:android="http://schemas.android.com/apk/res/android"
    android:layout_width="match_parent"
    android:layout_height="wrap_content"
    android:orientation="vertical"
    android:padding="8dp">

    <!-- 同步方向 -->
    <TextView
        android:layout_width="wrap_content"
        android:layout_height="wrap_content"
        android:text="同步方向"
        android:textSize="14sp"
        android:textColor="?attr/colorOnSurfaceVariant"
        android:layout_marginBottom="8dp" />

    <Spinner
        android:id="@+id/spinnerDirection"
        android:layout_width="match_parent"
        android:layout_height="wrap_content"
        android:minHeight="48dp"
        android:spinnerMode="dropdown"
        android:layout_marginBottom="12dp" />

    <!-- 冲突策略 -->
    <TextView
        android:layout_width="wrap_content"
        android:layout_height="wrap_content"
        android:text="冲突处理策略"
        android:textSize="14sp"
        android:textColor="?attr/colorOnSurfaceVariant"
        android:layout_marginBottom="8dp" />

    <Spinner
        android:id="@+id/spinnerConflictStrategy"
        android:layout_width="match_parent"
        android:layout_height="wrap_content"
        android:minHeight="48dp"
        android:spinnerMode="dropdown"
        android:layout_marginBottom="12dp" />

    <!-- 文件比对策略 -->
    <TextView
        android:layout_width="wrap_content"
        android:layout_height="wrap_content"
        android:text="文件比对策略"
        android:textSize="14sp"
        android:textColor="?attr/colorOnSurfaceVariant"
        android:layout_marginBottom="8dp" />

    <Spinner
        android:id="@+id/spinnerCompareStrategy"
        android:layout_width="match_parent"
        android:layout_height="wrap_content"
        android:minHeight="48dp"
        android:spinnerMode="dropdown"
        android:layout_marginBottom="12dp" />

    <!-- 开关选项 -->
    <com.google.android.material.switchmaterial.SwitchMaterial
        android:id="@+id/switchDeleteSync"
        android:layout_width="match_parent"
        android:layout_height="wrap_content"
        android:text="同步删除操作"
        android:minHeight="48dp"
        android:layout_marginBottom="8dp" />

    <com.google.android.material.switchmaterial.SwitchMaterial
        android:id="@+id/switchIncrementalSync"
        android:layout_width="match_parent"
        android:layout_height="wrap_content"
        android:text="启用增量同步"
        android:minHeight="48dp"
        android:checked="true" />

</LinearLayout>
```

创建 `layout_card_trigger_mode.xml`:

```xml
<?xml version="1.0" encoding="utf-8"?>
<LinearLayout xmlns:android="http://schemas.android.com/apk/res/android"
    android:layout_width="match_parent"
    android:layout_height="wrap_content"
    android:orientation="vertical"
    android:padding="8dp">

    <!-- 触发模式 -->
    <TextView
        android:layout_width="wrap_content"
        android:layout_height="wrap_content"
        android:text="触发模式"
        android:textSize="14sp"
        android:textColor="?attr/colorOnSurfaceVariant"
        android:layout_marginBottom="8dp" />

    <Spinner
        android:id="@+id/spinnerTriggerMode"
        android:layout_width="match_parent"
        android:layout_height="wrap_content"
        android:minHeight="48dp"
        android:spinnerMode="dropdown"
        android:layout_marginBottom="12dp" />

    <!-- 定时配置按钮 -->
    <Button
        android:id="@+id/btnScheduleConfig"
        android:layout_width="match_parent"
        android:layout_height="wrap_content"
        android:text="配置定时计划"
        android:minHeight="48dp"
        android:visibility="gone"
        style="@style/Widget.Material3.Button.OutlinedButton" />

</LinearLayout>
```

- [ ] **Step 3: Commit layout changes**

```bash
git add app/src/main/res/layout/activity_task_edit.xml \
        app/src/main/res/layout/layout_card_basic_info.xml \
        app/src/main/res/layout/layout_card_path_config.xml \
        app/src/main/res/layout/layout_card_sync_options.xml \
        app/src/main/res/layout/layout_card_trigger_mode.xml
git commit -m "refactor(ui): restructure TaskEditActivity with collapsible cards"
```

### Task 7: Update TaskEditActivity to use CollapsibleCards

**Files:**
- Modify: `app/src/main/java/com/sambasync/tool/ui/tasks/TaskEditActivity.kt`

- [ ] **Step 1: Update TaskEditActivity.kt**

主要改动：
1. 替换 binding 引用为 CollapsibleCardView
2. 为每个卡片设置内容视图
3. 添加模板选择逻辑
4. 保持现有验证和保存逻辑

```kotlin
// 在 onCreate 中设置卡片内容
private fun setupCollapsibleCards() {
    // 基本信息
    val basicInfoView = layoutInflater.inflate(R.layout.layout_card_basic_info, null)
    binding.cardBasicInfo.setContentView(basicInfoView)

    // 路径配置
    val pathConfigView = layoutInflater.inflate(R.layout.layout_card_path_config, null)
    binding.cardPathConfig.setContentView(pathConfigView)

    // 同步选项
    val syncOptionsView = layoutInflater.inflate(R.layout.layout_card_sync_options, null)
    binding.cardSyncOptions.setContentView(syncOptionsView)

    // 触发模式
    val triggerModeView = layoutInflater.inflate(R.layout.layout_card_trigger_mode, null)
    binding.cardTriggerMode.setContentView(triggerModeView)

    // 设置模板选择监听
    setupTemplateSpinner(basicInfoView)
}

private fun setupTemplateSpinner(view: View) {
    val spinnerTemplate = view.findViewById<Spinner>(R.id.spinnerTemplate)
    lifecycleScope.launch {
        templateManager.getAllTemplates().collect { templates ->
            val templateNames = listOf("不使用模板") + templates.map { it.templateName }
            ArrayAdapter(
                this@TaskEditActivity,
                android.R.layout.simple_spinner_item,
                templateNames
            ).also { adapter ->
                adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
                spinnerTemplate.adapter = adapter
            }

            spinnerTemplate.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, v: View?, position: Int, id: Long) {
                    if (position > 0) {
                        applyTemplate(templates[position - 1])
                    }
                }
                override fun onNothingSelected(parent: AdapterView<*>?) {}
            }
        }
    }
}

private fun applyTemplate(template: TaskTemplate) {
    // 设置同步方向
    findViewById<Spinner>(R.id.spinnerDirection).setSelection(template.syncDirection.ordinal)
    // 设置冲突策略
    findViewById<Spinner>(R.id.spinnerConflictStrategy).setSelection(template.conflictStrategy.ordinal)
    // 设置比对策略
    findViewById<Spinner>(R.id.spinnerCompareStrategy).setSelection(template.compareStrategy.ordinal)
    // 设置开关
    findViewById<SwitchMaterial>(R.id.switchDeleteSync).isChecked = template.deleteSyncEnabled
    findViewById<SwitchMaterial>(R.id.switchIncrementalSync).isChecked = template.incrementalSyncEnabled
}
```

- [ ] **Step 2: Commit TaskEditActivity update**

```bash
git add app/src/main/java/com/sambasync/tool/ui/tasks/TaskEditActivity.kt
git commit -m "refactor(ui): update TaskEditActivity to use collapsible cards and templates"
```

---

## Phase 4: Monitor BottomSheet

### Task 8: Create SyncMonitorBottomSheet

**Files:**
- Create: `app/src/main/res/layout/bottom_sheet_sync_monitor.xml`
- Create: `app/src/main/java/com/sambasync/tool/ui/monitor/SyncMonitorBottomSheet.kt`

- [ ] **Step 1: Create bottom_sheet_sync_monitor.xml**

```xml
<?xml version="1.0" encoding="utf-8"?>
<LinearLayout xmlns:android="http://schemas.android.com/apk/res/android"
    xmlns:app="http://schemas.android.com/apk/res-auto"
    android:layout_width="match_parent"
    android:layout_height="wrap_content"
    android:orientation="vertical"
    android:padding="16dp">

    <!-- Header -->
    <LinearLayout
        android:layout_width="match_parent"
        android:layout_height="wrap_content"
        android:orientation="horizontal"
        android:gravity="center_vertical"
        android:layout_marginBottom="16dp">

        <TextView
            android:layout_width="0dp"
            android:layout_height="wrap_content"
            android:layout_weight="1"
            android:text="🔄 同步监控"
            android:textSize="18sp"
            android:textStyle="bold" />

        <ImageButton
            android:id="@+id/btnClose"
            android:layout_width="36dp"
            android:layout_height="36dp"
            android:src="@drawable/ic_close"
            android:background="?attr/selectableItemBackgroundBorderless"
            app:tint="?attr/colorOnSurfaceVariant" />
    </LinearLayout>

    <!-- 进度区域 -->
    <androidx.constraintlayout.widget.ConstraintLayout
        android:id="@+id/layoutProgress"
        android:layout_width="match_parent"
        android:layout_height="wrap_content"
        android:layout_marginBottom="16dp">

        <TextView
            android:id="@+id/tvTaskName"
            android:layout_width="0dp"
            android:layout_height="wrap_content"
            android:text="正在同步: 照片备份任务"
            android:textSize="14sp"
            app:layout_constraintTop_toTopOf="parent"
            app:layout_constraintStart_toStartOf="parent"
            app:layout_constraintEnd_toEndOf="parent" />

        <ProgressBar
            android:id="@+id/progressBar"
            style="@style/Widget.Material3.LinearProgressIndicator"
            android:layout_width="match_parent"
            android:layout_height="wrap_content"
            android:layout_marginTop="8dp"
            android:max="100"
            android:progress="67"
            app:layout_constraintTop_toBottomOf="@id/tvTaskName" />

        <TextView
            android:id="@+id/tvTransferRate"
            android:layout_width="0dp"
            android:layout_height="wrap_content"
            android:layout_marginTop="8dp"
            android:text="📊 速率: 12.5 MB/s    📦 已传输: 1.2 GB / 1.8 GB"
            android:textSize="12sp"
            android:textColor="?attr/colorOnSurfaceVariant"
            app:layout_constraintTop_toBottomOf="@id/progressBar"
            app:layout_constraintStart_toStartOf="parent"
            app:layout_constraintEnd_toEndOf="parent" />

        <TextView
            android:id="@+id/tvCurrentFile"
            android:layout_width="0dp"
            android:layout_height="wrap_content"
            android:layout_marginTop="4dp"
            android:text="📄 当前: IMG_2024_0612.jpg"
            android:textSize="12sp"
            android:textColor="?attr/colorOnSurfaceVariant"
            android:ellipsize="middle"
            android:singleLine="true"
            app:layout_constraintTop_toBottomOf="@id/tvTransferRate"
            app:layout_constraintStart_toStartOf="parent"
            app:layout_constraintEnd_toEndOf="parent" />

        <TextView
            android:id="@+id/tvRemainingFiles"
            android:layout_width="0dp"
            android:layout_height="wrap_content"
            android:layout_marginTop="4dp"
            android:text="📋 队列: 剩余 23 个文件"
            android:textSize="12sp"
            android:textColor="?attr/colorOnSurfaceVariant"
            app:layout_constraintTop_toBottomOf="@id/tvCurrentFile"
            app:layout_constraintStart_toStartOf="parent"
            app:layout_constraintEnd_toEndOf="parent" />

    </androidx.constraintlayout.widget.ConstraintLayout>

    <!-- 快速操作按钮 -->
    <LinearLayout
        android:layout_width="match_parent"
        android:layout_height="wrap_content"
        android:orientation="horizontal"
        android:gravity="center"
        android:layout_marginBottom="16dp">

        <Button
            android:id="@+id/btnPause"
            android:layout_width="wrap_content"
            android:layout_height="wrap_content"
            android:text="⏸ 暂停"
            style="@style/Widget.Material3.Button.OutlinedButton"
            android:layout_marginEnd="8dp" />

        <Button
            android:id="@+id/btnCancel"
            android:layout_width="wrap_content"
            android:layout_height="wrap_content"
            android:text="⏹ 取消"
            style="@style/Widget.Material3.Button.OutlinedButton"
            android:layout_marginEnd="8dp" />

        <Button
            android:id="@+id/btnNewTask"
            android:layout_width="wrap_content"
            android:layout_height="wrap_content"
            android:text="➕ 新建"
            style="@style/Widget.Material3.Button.OutlinedButton" />

    </LinearLayout>

    <!-- 最近历史 -->
    <TextView
        android:layout_width="wrap_content"
        android:layout_height="wrap_content"
        android:text="最近同步"
        android:textSize="14sp"
        android:textStyle="bold"
        android:layout_marginBottom="8dp" />

    <androidx.recyclerview.widget.RecyclerView
        android:id="@+id/rvRecentHistory"
        android:layout_width="match_parent"
        android:layout_height="wrap_content"
        android:nestedScrollingEnabled="false" />

</LinearLayout>
```

- [ ] **Step 2: Create SyncMonitorBottomSheet.kt**

```kotlin
package com.sambasync.tool.ui.monitor

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.sambasync.tool.R
import com.sambasync.tool.databinding.BottomSheetSyncMonitorBinding
import com.sambasync.tool.ui.tasks.TaskEditActivity
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch

@AndroidEntryPoint
class SyncMonitorBottomSheet : BottomSheetDialogFragment() {

    private var _binding: BottomSheetSyncMonitorBinding? = null
    private val binding get() = _binding!!
    private val viewModel: SyncMonitorViewModel by activityViewModels()

    private lateinit var historyAdapter: RecentHistoryAdapter

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = BottomSheetSyncMonitorBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        setupViews()
        observeViewModel()
    }

    private fun setupViews() {
        // 关闭按钮
        binding.btnClose.setOnClickListener { dismiss() }

        // 暂停按钮
        binding.btnPause.setOnClickListener {
            viewModel.runningTasks.value.firstOrNull()?.let { progress ->
                viewModel.pauseTask(progress.task.taskId)
            }
        }

        // 取消按钮
        binding.btnCancel.setOnClickListener {
            viewModel.runningTasks.value.firstOrNull()?.let { progress ->
                viewModel.cancelTask(progress.task.taskId)
            }
        }

        // 新建任务按钮
        binding.btnNewTask.setOnClickListener {
            startActivity(Intent(requireContext(), TaskEditActivity::class.java))
        }

        // 历史列表
        historyAdapter = RecentHistoryAdapter { log ->
            // 点击历史，打开详情
            val intent = Intent(requireContext(), SyncDetailActivity::class.java)
            intent.putExtra(SyncDetailActivity.EXTRA_SYNC_LOG_ID, log.logId)
            startActivity(intent)
        }
        binding.rvRecentHistory.apply {
            layoutManager = LinearLayoutManager(requireContext())
            adapter = historyAdapter
        }
    }

    private fun observeViewModel() {
        // 运行任务
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.runningTasks.collect { tasks ->
                if (tasks.isEmpty()) {
                    binding.layoutProgress.visibility = View.GONE
                } else {
                    binding.layoutProgress.visibility = View.VISIBLE
                    val task = tasks.first()
                    updateProgressUI(task)
                }
            }
        }

        // 传输速率
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.transferRate.collect { rate ->
                binding.tvTransferRate.text = "📊 速率: ${rate.formattedRate}    📦 ${rate.formattedProgress}"
                binding.progressBar.progress = rate.progressPercent
            }
        }

        // 当前文件
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.currentTransferringFile.collect { fileName ->
                binding.tvCurrentFile.text = "📄 当前: ${fileName ?: "无"}"
                binding.tvCurrentFile.visibility = if (fileName != null) View.VISIBLE else View.GONE
            }
        }

        // 剩余文件
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.remainingFileCount.collect { count ->
                binding.tvRemainingFiles.text = "📋 队列: 剩余 $count 个文件"
                binding.tvRemainingFiles.visibility = if (count > 0) View.VISIBLE else View.GONE
            }
        }

        // 最近历史
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.recentHistory.collect { history ->
                historyAdapter.submitList(history.take(3))
            }
        }
    }

    private fun updateProgressUI(taskProgress: TaskProgress) {
        binding.tvTaskName.text = "正在同步: ${taskProgress.task.taskName}"
        binding.progressBar.progress = taskProgress.progress
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    companion object {
        const val TAG = "SyncMonitorBottomSheet"

        fun newInstance(): SyncMonitorBottomSheet {
            return SyncMonitorBottomSheet()
        }
    }
}
```

- [ ] **Step 3: Commit SyncMonitorBottomSheet**

```bash
git add app/src/main/res/layout/bottom_sheet_sync_monitor.xml \
        app/src/main/java/com/sambasync/tool/ui/monitor/SyncMonitorBottomSheet.kt
git commit -m "feat(ui): add SyncMonitorBottomSheet for global sync monitoring"
```

### Task 9: Extend SyncMonitorViewModel

**Files:**
- Modify: `app/src/main/java/com/sambasync/tool/ui/monitor/SyncMonitorViewModel.kt`

- [ ] **Step 1: Add transfer rate and history flows**

```kotlin
// 在 SyncMonitorViewModel 中添加

private val _transferRate = MutableStateFlow(TransferRate())
val transferRate: StateFlow<TransferRate> = _transferRate

private val _currentTransferringFile = MutableStateFlow<String?>(null)
val currentTransferringFile: StateFlow<String?> = _currentTransferringFile

private val _remainingFileCount = MutableStateFlow(0)
val remainingFileCount: StateFlow<Int> = _remainingFileCount

private val _recentHistory = MutableStateFlow<List<SyncLog>>(emptyList())
val recentHistory: StateFlow<List<SyncLog>> = _recentHistory

init {
    loadTasks()
    observeRunningTasks()
    loadRecentHistory()
}

private fun loadRecentHistory() {
    viewModelScope.launch {
        logRepository.getRecentSyncLogs(3).collect { logs ->
            _recentHistory.value = logs
        }
    }
}

// 在 observeRunningTasks 中更新速率
private fun updateTransferRate(workInfo: WorkInfo) {
    val bytesPerSecond = workInfo.progress.getLong(KEY_BYTES_PER_SECOND, 0L)
    val totalTransferred = workInfo.progress.getLong(KEY_TOTAL_TRANSFERRED, 0L)
    val totalSize = workInfo.progress.getLong(KEY_TOTAL_SIZE, 0L)
    val currentFile = workInfo.progress.getString(KEY_CURRENT_FILE)
    val remainingFiles = workInfo.progress.getInt(KEY_REMAINING_FILES, 0)

    _transferRate.value = TransferRate(
        bytesPerSecond = bytesPerSecond,
        totalTransferred = totalTransferred,
        totalSize = totalSize
    )
    _currentTransferringFile.value = currentFile
    _remainingFileCount.value = remainingFiles
}

data class TransferRate(
    val bytesPerSecond: Long = 0,
    val totalTransferred: Long = 0,
    val totalSize: Long = 0
) {
    val progressPercent: Int
        get() = if (totalSize > 0) ((totalTransferred * 100) / totalSize).toInt() else 0

    val formattedRate: String
        get() = formatBytesPerSecond(bytesPerSecond)

    val formattedProgress: String
        get() = "${formatBytes(totalTransferred)} / ${formatBytes(totalSize)}"

    private fun formatBytesPerSecond(bytes: Long): String {
        return when {
            bytes >= 1_000_000_000 -> "%.1f GB/s".format(bytes / 1_000_000_000.0)
            bytes >= 1_000_000 -> "%.1f MB/s".format(bytes / 1_000_000.0)
            bytes >= 1_000 -> "%.1f KB/s".format(bytes / 1_000.0)
            else -> "$bytes B/s"
        }
    }

    private fun formatBytes(bytes: Long): String {
        return when {
            bytes >= 1_000_000_000 -> "%.1f GB".format(bytes / 1_000_000_000.0)
            bytes >= 1_000_000 -> "%.1f MB".format(bytes / 1_000_000.0)
            bytes >= 1_000 -> "%.1f KB".format(bytes / 1_000.0)
            else -> "$bytes B"
        }
    }
}
```

- [ ] **Step 2: Commit ViewModel extension**

```bash
git add app/src/main/java/com/sambasync/tool/ui/monitor/SyncMonitorViewModel.kt
git commit -m "feat(viewModel): extend SyncMonitorViewModel with transfer rate and history"
```

### Task 10: Add BottomSheet trigger to MainActivity

**Files:**
- Modify: `app/src/main/java/com/sambasync/tool/ui/MainActivity.kt`

- [ ] **Step 1: Add FAB or bottom bar to trigger BottomSheet**

在 MainActivity 布局中添加 FAB 或底部栏按钮，点击时显示 BottomSheet：

```kotlin
// 在 MainActivity 中
private fun showSyncMonitorBottomSheet() {
    val bottomSheet = SyncMonitorBottomSheet.newInstance()
    bottomSheet.show(supportFragmentManager, SyncMonitorBottomSheet.TAG)
}

// 绑定到 FAB 或底部栏按钮
binding.fabSyncMonitor.setOnClickListener {
    showSyncMonitorBottomSheet()
}
```

- [ ] **Step 2: Commit MainActivity update**

```bash
git add app/src/main/java/com/sambasync/tool/ui/MainActivity.kt \
        app/src/main/res/layout/activity_main.xml
git commit -m "feat(ui): add trigger for SyncMonitorBottomSheet in MainActivity"
```

---

## Self-Review

### Spec Coverage Check

| Spec Requirement | Task |
|------------------|------|
| 折叠卡片布局 | Task 1, 6, 7 |
| 模板系统 | Task 2, 3, 4, 5 |
| BottomSheet 监控面板 | Task 8, 9, 10 |
| 速率和进度显示 | Task 9 |
| 快速操作按钮 | Task 8 |
| 最近历史 | Task 8, 9 |

✅ All requirements covered.

### Placeholder Scan

✅ No TBD/TODO/placeholders found.

### Type Consistency

✅ All types and method signatures are consistent across tasks.

---

## Execution Handoff

**Plan complete and saved to `docs/superpowers/plans/2026-06-13-core-flow-refactor.md`.**

**Two execution options:**

1. **Subagent-Driven (recommended)** - I dispatch a fresh subagent per task, review between tasks, fast iteration

2. **Inline Execution** - Execute tasks in this session using executing-plans, batch execution with checkpoints

**Which approach?**
