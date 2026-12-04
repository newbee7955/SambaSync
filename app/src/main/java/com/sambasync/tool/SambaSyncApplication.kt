package com.sambasync.tool

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import com.sambasync.tool.core.notification.NotificationHelper
import com.sambasync.tool.core.sync.ScheduleManager
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject
import kotlinx.coroutines.*
import com.sambasync.tool.core.upload.UploadQueueManager
import com.sambasync.tool.data.repository.SambaUserRepository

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
    @Inject lateinit var accounts: dagger.Lazy<SambaUserRepository>
    @Inject lateinit var uploads: dagger.Lazy<UploadQueueManager>
    @Inject lateinit var previews: dagger.Lazy<com.sambasync.tool.core.samba.PreviewCache>
    @Inject lateinit var database: dagger.Lazy<com.sambasync.tool.data.local.AppDatabase>
    private val started = java.util.concurrent.atomic.AtomicBoolean()

    suspend fun checkStorage(): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            database.get().openHelper.writableDatabase
            if (started.compareAndSet(false, true)) {
                scheduleManager.initialize()
                CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                    runCatching { accounts.get().recoverCredentials() }
                    runCatching { uploads.get().recover() }
                    runCatching { previews.get().recover() }
                }
            }
            Unit
        }
    }

    override fun onCreate() {
        super.onCreate()
        
        // 通知渠道现在由 NotificationHelper 统一管理
        // 它在 Hilt 注入时会自动通过 init 块创建
        
        // 初始化定时同步调度管理器
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            checkStorage()
        }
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
