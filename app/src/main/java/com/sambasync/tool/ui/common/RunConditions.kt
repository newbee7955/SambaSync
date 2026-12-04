package com.sambasync.tool.ui.common

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.core.content.ContextCompat
import com.google.gson.Gson
import com.sambasync.tool.core.network.NetworkHelper
import com.sambasync.tool.core.network.NetworkState
import com.sambasync.tool.data.model.ScheduleConfig
import com.sambasync.tool.data.model.SyncLog
import com.sambasync.tool.data.model.SyncLogStatus
import com.sambasync.tool.data.model.SyncTask
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import javax.inject.Inject

data class DeviceConditions(val network: NetworkState, val charging: Boolean)

class RunConditions @Inject constructor(@ApplicationContext private val context: Context, network: NetworkHelper, private val gson: Gson) {
    private val power = callbackFlow {
        fun publish() {
            trySend(context.getSystemService(BatteryManager::class.java)?.isCharging == true)
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) = publish()
        }
        val filter = IntentFilter().apply {
            addAction(BatteryManager.ACTION_CHARGING)
            addAction(BatteryManager.ACTION_DISCHARGING)
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        publish()
        awaitClose { context.unregisterReceiver(receiver) }
    }
    val device = combine(network.networkState, power) { net, charging -> DeviceConditions(net, charging) }.distinctUntilChanged()

    fun waiting(log: SyncLog?, task: SyncTask?, device: DeviceConditions): String? {
        if (log?.status != SyncLogStatus.STARTED || task == null) return null
        val scheduled = if (log.triggerSource == "SCHEDULED") task.scheduleConfig?.let {
            runCatching { gson.fromJson(it, ScheduleConfig::class.java) }.getOrNull()
        } else null
        val wifiOnly = context.getSharedPreferences("app_settings", Context.MODE_PRIVATE).getBoolean("only_wifi_sync", true)
        val unmet = buildList {
            if (!device.network.isConnected) add("网络连接")
            else if ((wifiOnly || scheduled?.requireWiFi == true) && !device.network.isWifi) add("Wi-Fi")
            if (scheduled?.requireCharging == true && !device.charging) add("充电")
        }
        return unmet.takeIf { it.isNotEmpty() }?.joinToString("、", prefix = "等待")
            ?: "此计划要求系统确认设备空闲".takeIf { scheduled?.requireIdle == true }
    }
}
