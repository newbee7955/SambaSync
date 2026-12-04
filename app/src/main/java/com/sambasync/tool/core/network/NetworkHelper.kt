package com.sambasync.tool.core.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 网络状态类型
 */
enum class NetworkType {
    WIFI,           // WiFi网络
    MOBILE,         // 移动网络
    ETHERNET,       // 以太网
    UNKNOWN,        // 未知类型
    DISCONNECTED    // 无网络连接
}

/**
 * 网络状态信息
 */
data class NetworkState(
    val isConnected: Boolean,
    val networkType: NetworkType,
    val isWifi: Boolean,
    val isMobile: Boolean,
    val isMetered: Boolean  // 是否是计费网络
)

/**
 * 网络状态帮助类
 * 用于检查网络状态、监听网络变化
 */
@Singleton
class NetworkHelper @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val connectivityManager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    
    private val _networkState = MutableStateFlow(getCurrentNetworkState())
    val networkState: StateFlow<NetworkState> = _networkState
    
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    
    init {
        registerNetworkCallback()
    }
    
    /**
     * 获取当前网络状态
     */
    fun getCurrentNetworkState(): NetworkState {
        val network = connectivityManager.activeNetwork
        return describe(connectivityManager.getNetworkCapabilities(network))
    }

    private fun describe(capabilities: NetworkCapabilities?): NetworkState {
        if (capabilities == null) {
            return NetworkState(
                isConnected = false,
                networkType = NetworkType.DISCONNECTED,
                isWifi = false,
                isMobile = false,
                isMetered = false
            )
        }
        
        val isWifi = capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
        val isMobile = capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
        val isEthernet = capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        val isMetered = !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        
        val networkType = when {
            isWifi -> NetworkType.WIFI
            isMobile -> NetworkType.MOBILE
            isEthernet -> NetworkType.ETHERNET
            else -> NetworkType.UNKNOWN
        }
        
        return NetworkState(
            isConnected = true,
            networkType = networkType,
            isWifi = isWifi,
            isMobile = isMobile,
            isMetered = isMetered
        )
    }
    
    /**
     * 检查是否有网络连接
     */
    fun isNetworkConnected(): Boolean {
        return getCurrentNetworkState().isConnected
    }
    
    /**
     * 检查是否是WiFi网络
     */
    fun isWifiConnected(): Boolean {
        return getCurrentNetworkState().isWifi
    }
    
    /**
     * 检查是否是移动网络
     */
    fun isMobileNetwork(): Boolean {
        return getCurrentNetworkState().isMobile
    }
    
    /**
     * 检查是否是计费网络（移动网络通常是计费的）
     */
    fun isMeteredNetwork(): Boolean {
        return getCurrentNetworkState().isMetered
    }
    
    /**
     * 注册网络状态监听
     */
    private fun registerNetworkCallback() {
        networkCallback = object : ConnectivityManager.NetworkCallback() {
            private var current: Network? = null

            override fun onAvailable(network: Network) {
                current = network
            }
            
            override fun onLost(network: Network) {
                if (current == network) {
                    current = null
                    _networkState.value = describe(null)
                }
            }
            
            override fun onCapabilitiesChanged(
                network: Network,
                networkCapabilities: NetworkCapabilities
            ) {
                if (current == network) _networkState.value = describe(networkCapabilities)
            }
        }
        
        try {
            connectivityManager.registerDefaultNetworkCallback(networkCallback!!)
        } catch (e: Exception) {
            // 忽略注册失败
        }
    }
    
    /**
     * 注销网络状态监听
     */
    fun unregisterNetworkCallback() {
        networkCallback?.let {
            try {
                connectivityManager.unregisterNetworkCallback(it)
            } catch (e: Exception) {
                // 忽略注销失败
            }
        }
        networkCallback = null
    }
}
