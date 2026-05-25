package com.sambasync.tool.core.permission

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.activity.result.ActivityResultLauncher
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 权限管理器
 * 统一管理应用所需的各种权限
 */
@Singleton
class PermissionManager @Inject constructor(
    @ApplicationContext private val context: Context
) {
    
    /**
     * 检查存储权限
     */
    fun hasStoragePermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            // Android 11及以上，检查MANAGE_EXTERNAL_STORAGE
            Environment.isExternalStorageManager()
        } else {
            // Android 10及以下，检查READ/WRITE_EXTERNAL_STORAGE
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
        }
    }
    
    /**
     * 检查通知权限（Android 13+）
     */
    fun hasNotificationPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            // Android 12及以下默认有通知权限
            true
        }
    }
    
    /**
     * 获取存储权限请求列表
     */
    fun getStoragePermissions(): Array<String> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            // Android 11+需要通过Intent跳转设置
            emptyArray()
        } else {
            arrayOf(
                Manifest.permission.READ_EXTERNAL_STORAGE,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            )
        }
    }
    
    /**
     * 获取通知权限（Android 13+）
     */
    fun getNotificationPermission(): String? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.POST_NOTIFICATIONS
        } else {
            null
        }
    }
    
    /**
     * 打开存储权限设置页面（Android 11+）
     */
    fun openStoragePermissionSettings(activity: Activity) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                    data = Uri.parse("package:${context.packageName}")
                }
                activity.startActivity(intent)
            } catch (e: Exception) {
                // 如果无法打开特定设置页面，打开应用设置
                openAppSettings(activity)
            }
        }
    }
    
    /**
     * 打开应用设置页面
     */
    fun openAppSettings(activity: Activity) {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.parse("package:${context.packageName}")
        }
        activity.startActivity(intent)
    }
    
    /**
     * 权限状态
     */
    sealed class PermissionStatus {
        object Granted : PermissionStatus()
        object Denied : PermissionStatus()
        object NeedRationale : PermissionStatus()
        object PermanentlyDenied : PermissionStatus()
    }
    
    /**
     * 权限类型
     */
    enum class PermissionType {
        STORAGE,
        NOTIFICATION,
        ALL
    }
    
    /**
     * 检查是否需要显示权限说明
     */
    fun shouldShowRequestPermissionRationale(
        activity: Activity,
        permission: String
    ): Boolean {
        return activity.shouldShowRequestPermissionRationale(permission)
    }
    
    /**
     * 获取权限说明文本
     */
    fun getPermissionRationale(permissionType: PermissionType): String {
        return when (permissionType) {
            PermissionType.STORAGE -> "存储权限用于访问本地文件夹，进行文件同步操作。"
            PermissionType.NOTIFICATION -> "通知权限用于显示同步进度和完成状态，帮助您及时了解同步情况。"
            PermissionType.ALL -> "应用需要存储权限访问文件，以及通知权限显示同步状态。"
        }
    }
    
    /**
     * 检查所有必需权限
     */
    fun hasAllRequiredPermissions(): Boolean {
        return hasStoragePermission() && hasNotificationPermission()
    }
}
