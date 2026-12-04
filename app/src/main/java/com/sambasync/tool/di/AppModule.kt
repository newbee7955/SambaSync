package com.sambasync.tool.di

import android.content.Context
import androidx.room.Room
import androidx.work.WorkManager
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.sambasync.tool.data.local.AppDatabase
import com.sambasync.tool.data.local.dao.SambaUserDao
import com.sambasync.tool.data.local.dao.SyncTaskDao
import com.sambasync.tool.data.local.dao.FileSnapshotDao
import com.sambasync.tool.data.local.dao.SyncLogDao
import com.sambasync.tool.data.local.dao.FileOperationLogDao
import com.sambasync.tool.data.local.dao.SyncFileDetailDao
import com.sambasync.tool.data.local.dao.UploadTaskDao
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/**
 * 应用级依赖注入模块
 */
@Module
@InstallIn(SingletonComponent::class)
object AppModule {
    
    /**
     * 提供Room数据库实例
     */
    @Provides
    @Singleton
    fun provideAppDatabase(@ApplicationContext context: Context): AppDatabase {
        return Room.databaseBuilder(
            context,
            AppDatabase::class.java,
            AppDatabase.DATABASE_NAME
        )
            .addMigrations(AppDatabase.MIGRATION_5_6)
            .addMigrations(AppDatabase.MIGRATION_6_7)
            .addMigrations(AppDatabase.MIGRATION_7_8)
            .addMigrations(AppDatabase.MIGRATION_8_9)
            .addMigrations(AppDatabase.MIGRATION_9_10)
            .build()
    }
    
    /**
     * 提供SambaUserDao
     */
    @Provides
    @Singleton
    fun provideSambaUserDao(database: AppDatabase): SambaUserDao {
        return database.sambaUserDao()
    }
    
    /**
     * 提供SyncTaskDao
     */
    @Provides
    @Singleton
    fun provideSyncTaskDao(database: AppDatabase): SyncTaskDao {
        return database.syncTaskDao()
    }
    
    /**
     * 提供FileSnapshotDao
     */
    @Provides
    @Singleton
    fun provideFileSnapshotDao(database: AppDatabase): FileSnapshotDao {
        return database.fileSnapshotDao()
    }
    
    /**
     * 提供SyncLogDao
     */
    @Provides
    @Singleton
    fun provideSyncLogDao(database: AppDatabase): SyncLogDao {
        return database.syncLogDao()
    }
    
    /**
     * 提供FileOperationLogDao
     */
    @Provides
    @Singleton
    fun provideFileOperationLogDao(database: AppDatabase): FileOperationLogDao {
        return database.fileOperationLogDao()
    }
    
    /**
     * 提供SyncFileDetailDao
     */
    @Provides
    @Singleton
    fun provideSyncFileDetailDao(database: AppDatabase): SyncFileDetailDao {
        return database.syncFileDetailDao()
    }
    
    /**
     * 提供UploadTaskDao
     */
    @Provides
    @Singleton
    fun provideUploadTaskDao(database: AppDatabase): UploadTaskDao {
        return database.uploadTaskDao()
    }
    
    /**
     * 提供Gson实例
     */
    @Provides
    @Singleton
    fun provideGson(): Gson {
        return GsonBuilder()
            .setPrettyPrinting()
            .create()
    }
    
    /**
     * 提供WorkManager实例
     */
    @Provides
    @Singleton
    fun provideWorkManager(@ApplicationContext context: Context): WorkManager {
        return WorkManager.getInstance(context)
    }
}
