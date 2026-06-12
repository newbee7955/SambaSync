---
change: ui-visual-refresh
design-doc: docs/superpowers/specs/2026-06-12-ui-visual-refresh-design.md
base-ref: c5b8fd9595c9281a95360b19531d5a9bd16597de
---

# UI Visual Refresh Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Upgrade the app's visual aesthetics by integrating Material You Dynamic Colors, standardizing MD3 theme attributes in layouts and drawables, and adding animated vector drawables for sync feedback.

**Architecture:** We will apply `DynamicColors` at the Application level. We'll replace hardcoded HEX colors in `bg_status_*.xml` with theme attributes (`?attr/colorPrimaryContainer`, etc.) and standardize corners using `ShapeAppearanceOverlay`.

**Tech Stack:** Android XML Resources, Material Design 3 Components, AnimatedVectorDrawable.

---

### Task 1: Enable Material You Dynamic Colors

**Files:**
- Modify: `app/src/main/java/com/sambasync/tool/SambaSyncApplication.kt`

- [x] **Step 1: Write test to verify Dynamic Colors initialization (or application boot)**

```kotlin
// app/src/androidTest/java/com/sambasync/tool/ApplicationBootTest.kt
package com.sambasync.tool

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ApplicationBootTest {
    @Test
    fun useAppContext() {
        val appContext = InstrumentationRegistry.getInstrumentation().targetContext
        assertEquals("com.sambasync.tool", appContext.packageName)
    }
}
```

- [x] **Step 2: Run test to verify it fails/passes (baseline check)**

Run: `./gradlew app:connectedAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.sambasync.tool.ApplicationBootTest`
Expected: PASS or FAIL depending on emulator state.

- [x] **Step 3: Modify Application class to enable Dynamic Colors**

```kotlin
// app/src/main/java/com/sambasync/tool/SambaSyncApplication.kt
package com.sambasync.tool

import android.app.Application
import com.google.android.material.color.DynamicColors

class SambaSyncApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        DynamicColors.applyToActivitiesIfAvailable(this)
    }
}
```

- [x] **Step 4: Commit**

```bash
git add app/src/main/java/com/sambasync/tool/SambaSyncApplication.kt app/src/androidTest/java/com/sambasync/tool/ApplicationBootTest.kt
git commit -m "feat(theme): enable Material You Dynamic Colors in Application"
```

### Task 2: Standardize semantic colors and shapes in themes.xml

**Files:**
- Modify: `app/src/main/res/values/themes.xml`

- [x] **Step 1: Refactor styles to bind generic statuses to MD3 semantic tokens**

```xml
<!-- app/src/main/res/values/themes.xml (snippet to modify) -->
    <!-- Add or replace semantic mappings inside Theme.SambaSyncTool -->
    <item name="colorSuccess">?attr/colorPrimaryContainer</item>
    <item name="colorOnSuccess">?attr/colorOnPrimaryContainer</item>
    <item name="colorWarning">?attr/colorTertiaryContainer</item>
    <item name="colorOnWarning">?attr/colorOnTertiaryContainer</item>
    <item name="colorInfo">?attr/colorSecondaryContainer</item>
    <item name="colorOnInfo">?attr/colorOnSecondaryContainer</item>
```

- [x] **Step 2: Update ShapeAppearance for uniform MD3 corners**

```xml
<!-- app/src/main/res/values/themes.xml (snippet to modify) -->
    <!-- Make Card use Material3 medium corners -->
    <style name="ShapeAppearance.SambaSync.Card" parent="ShapeAppearance.Material3.Corner.Medium">
        <item name="cornerFamily">rounded</item>
        <item name="cornerSize">12dp</item>
    </style>
```

- [x] **Step 3: Commit**

```bash
git add app/src/main/res/values/themes.xml
git commit -m "style(theme): map semantic colors to MD3 containers and refine shape appearances"
```

### Task 3: Refactor status background drawables to use theme attributes

**Files:**
- Modify: `app/src/main/res/drawable/bg_status_success.xml`
- Modify: `app/src/main/res/drawable/bg_status_error.xml`
- Modify: `app/src/main/res/drawable/bg_status_warning.xml`
- Modify: `app/src/main/res/drawable/bg_status_info.xml`

- [ ] **Step 1: Replace hardcoded HEX colors with semantic theme attributes in bg_status_success**

```xml
<?xml version="1.0" encoding="utf-8"?>
<shape xmlns:android="http://schemas.android.com/apk/res/android"
    android:shape="rectangle">
    <solid android:color="?attr/colorPrimaryContainer" />
    <corners android:radius="8dp" />
</shape>
```

- [ ] **Step 2: Replace hardcoded HEX colors in bg_status_error**

```xml
<?xml version="1.0" encoding="utf-8"?>
<shape xmlns:android="http://schemas.android.com/apk/res/android"
    android:shape="rectangle">
    <solid android:color="?attr/colorErrorContainer" />
    <corners android:radius="8dp" />
</shape>
```

- [ ] **Step 3: Replace hardcoded HEX colors in bg_status_warning**

```xml
<?xml version="1.0" encoding="utf-8"?>
<shape xmlns:android="http://schemas.android.com/apk/res/android"
    android:shape="rectangle">
    <solid android:color="?attr/colorTertiaryContainer" />
    <corners android:radius="8dp" />
</shape>
```

- [ ] **Step 4: Replace hardcoded HEX colors in bg_status_info**

```xml
<?xml version="1.0" encoding="utf-8"?>
<shape xmlns:android="http://schemas.android.com/apk/res/android"
    android:shape="rectangle">
    <solid android:color="?attr/colorSecondaryContainer" />
    <corners android:radius="8dp" />
</shape>
```

- [ ] **Step 5: Verify build succeeds**

Run: `./gradlew assembleDebug`
Expected: BUILD SUCCESSFUL

- [x] **Step 6: Commit**

```bash
git add app/src/main/res/drawable/bg_status_*.xml
git commit -m "style(drawable): replace hardcoded colors in status chips with MD3 dynamic tokens"
```

### Task 4: Add AnimatedVectorDrawable for sync rotation feedback

**Files:**
- Create: `app/src/main/res/animator/rotation_anim.xml`
- Create: `app/src/main/res/drawable/ic_sync_animated.xml`
- Modify: `app/src/main/res/drawable/ic_monitor.xml` (or whichever icon represents sync)

- [x] **Step 1: Create the rotation animator**

```xml
<!-- app/src/main/res/animator/rotation_anim.xml -->
<?xml version="1.0" encoding="utf-8"?>
<objectAnimator xmlns:android="http://schemas.android.com/apk/res/android"
    android:propertyName="rotation"
    android:valueFrom="0"
    android:valueTo="360"
    android:duration="1000"
    android:repeatCount="infinite"
    android:interpolator="@android:anim/linear_interpolator" />
```

- [x] **Step 2: Create the AnimatedVectorDrawable tying the icon to the animator**

```xml
<!-- app/src/main/res/drawable/ic_sync_animated.xml -->
<?xml version="1.0" encoding="utf-8"?>
<animated-vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:drawable="@drawable/ic_monitor">
    <target
        android:name="sync_group"
        android:animation="@animator/rotation_anim" />
</animated-vector>
```

*(Note: We assume `ic_monitor.xml` has a `<group android:name="sync_group" ...>` wrapper. If not, the implementer will wrap the `path` inside `ic_monitor.xml` with `<group android:name="sync_group" android:pivotX="12" android:pivotY="12">`)*

- [x] **Step 3: Modify ic_monitor.xml to include the group name and pivot**

Modify `ic_monitor.xml` to wrap its `<path>` tags inside:
```xml
<group
    android:name="sync_group"
    android:pivotX="12"
    android:pivotY="12">
    <!-- existing paths -->
</group>
```

- [x] **Step 4: Verify build succeeds**

Run: `./gradlew assembleDebug`
Expected: BUILD SUCCESSFUL

- [x] **Step 5: Commit**

```bash
git add app/src/main/res/animator/rotation_anim.xml app/src/main/res/drawable/ic_sync_animated.xml app/src/main/res/drawable/ic_monitor.xml
git commit -m "feat(ui): add continuous rotation AnimatedVectorDrawable for sync state"
```
