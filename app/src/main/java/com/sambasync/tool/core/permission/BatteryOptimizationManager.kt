package com.sambasync.tool.core.permission

import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class BatteryOptimizationManager @Inject constructor(
    @ApplicationContext private val context: Context
) {
    fun isIgnoringBatteryOptimizations(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
            powerManager.isIgnoringBatteryOptimizations(context.packageName)
        } else {
            true
        }
    }

    fun canScheduleExactAlarms(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            alarmManager.canScheduleExactAlarms()
        } else {
            true
        }
    }

    fun createBatteryOptimizationIntent(): Intent? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:${context.packageName}")
            }
        } else {
            null
        }
    }

    fun createExactAlarmSettingsIntent(): Intent? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                data = Uri.parse("package:${context.packageName}")
            }
        } else {
            null
        }
    }

    fun getBatteryOptimizationStatus(): String {
        return if (isIgnoringBatteryOptimizations()) {
            "已关闭电池优化\n应用可以在后台自动执行定时同步任务"
        } else {
            "电池优化已开启\n可能影响后台定时同步的可靠性，建议关闭电池优化"
        }
    }

    fun getExactAlarmStatus(): String {
        return if (canScheduleExactAlarms()) {
            "已允许精确闹钟\n定时同步可以按用户设置的时间触发"
        } else {
            "未允许精确闹钟\n系统可能延后定时同步，请在系统设置中允许精确闹钟"
        }
    }

    fun getRecommendation(): String {
        return """
            为确保定时同步任务能在后台可靠执行，建议：
            
            1. 允许精确闹钟，避免系统把定时时间大幅延后
            2. 关闭应用的电池优化限制
            3. 定时任务可设置为“仅 Wi-Fi”以节省流量
            4. 定时任务可设置为“仅充电时”以节省电量
            5. 避免使用第三方清理软件强制关闭应用
            
            不同手机厂商可能有额外的后台限制：
            - 小米/红米：需要在“自启动管理”中允许
            - 华为/荣耀：需要在“应用启动管理”中设置为手动管理并允许后台运行
            - OPPO/一加：需要在“省电设置”中允许后台运行
            - vivo：需要在“后台高耗电”中允许
        """.trimIndent()
    }
}
