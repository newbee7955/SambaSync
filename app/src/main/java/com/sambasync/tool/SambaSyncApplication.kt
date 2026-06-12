package com.sambasync.tool

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import com.google.android.material.color.DynamicColors
import com.sambasync.tool.core.notification.NotificationHelper
import com.sambasync.tool.core.sync.ScheduleManager
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

/**
 * Samba同步工具 - 应用程序类
 * 负责初始化Hilt依赖注入、WorkManager、通知渠道等全局配置
 */
@HiltAndroidApp
class SambaSyncApplication : Application(), Configuration.Provider {

    @Inject
    lateinit var workerFactory: HiltWorkerFactory
    
    @Inject
    lateinit var scheduleManager: ScheduleManager

    override fun onCreate() {
        super.onCreate()
        
        // 启用 Material You 动态颜色
        DynamicColors.applyToActivitiesIfAvailable(this)
        
        // 通知渠道现在由 NotificationHelper 统一管理
        // 它在 Hilt 注入时会自动通过 init 块创建
        
        // 初始化定时同步调度管理器
        scheduleManager.initialize()
    }

    /**
     * 配置WorkManager使用Hilt提供的WorkerFactory
     */
    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(workerFactory)
            .setMinimumLoggingLevel(android.util.Log.INFO)
            .build()
}
