package com.sambasync.tool.core.permission

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 电池优化管理器
 * 负责检查和请求电池优化豁免权限，确保后台定时任务可靠执行
 */
@Singleton
class BatteryOptimizationManager @Inject constructor(
    @ApplicationContext private val context: Context
) {
    
    /**
     * 检查是否已忽略电池优化
     * @return true: 已忽略电池优化，可以在后台长时间运行
     */
    fun isIgnoringBatteryOptimizations(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
            powerManager.isIgnoringBatteryOptimizations(context.packageName)
        } else {
            // Android 6.0以下没有电池优化限制
            true
        }
    }
    
    /**
     * 创建请求忽略电池优化的Intent
     * 引导用户到设置页面手动授权
     */
    fun createBatteryOptimizationIntent(): Intent? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:${context.packageName}")
            }
        } else {
            null
        }
    }
    
    /**
     * 获取电池优化状态说明文本
     */
    fun getBatteryOptimizationStatus(): String {
        return if (isIgnoringBatteryOptimizations()) {
            "已关闭电池优化 ✓\n应用可以在后台自动执行定时同步任务"
        } else {
            "电池优化已开启 ⚠\n可能影响后台定时同步的可靠性，建议关闭电池优化"
        }
    }
    
    /**
     * 获取使用建议
     */
    fun getRecommendation(): String {
        return """
            为确保定时同步任务能够在后台可靠执行，建议：
            
            1. 关闭应用的电池优化限制
            2. 定时任务设置为"仅WiFi"以节省流量
            3. 设置为"仅充电时"以节省电量
            4. 避免使用第三方清理软件强制关闭应用
            
            不同手机厂商可能有额外的后台限制：
            • 小米/红米：需在"自启动管理"中允许
            • 华为/荣耀：需在"应用启动管理"中设置为手动管理
            • OPPO/一加：需在"省电设置"中允许后台运行
            • vivo：需在"后台高耗电"中允许
        """.trimIndent()
    }
}
