package com.fcg.core.work

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import com.fcg.core.model.DeviceConditions
import com.fcg.core.model.NetworkState

/**
 * Reads connectivity and charging state from Android system services. Any unknown/uncertain value
 * is reported as UNKNOWN (network) or not charging so conservative network policies hold work.
 */
class AndroidDeviceConditions(
    private val context: Context,
    private val connectivityManager: ConnectivityManager? =
        context.getSystemService(ConnectivityManager::class.java),
    private val batteryStatusProvider: () -> Int? = { readBatteryStatus(context) },
) : DeviceConditions {
    override fun networkState(): NetworkState {
        val manager = connectivityManager ?: return NetworkState.UNKNOWN
        val network = try {
            manager.activeNetwork
        } catch (_: SecurityException) {
            return NetworkState.UNKNOWN
        } ?: return NetworkState.OFFLINE
        val capabilities = try {
            manager.getNetworkCapabilities(network)
        } catch (_: SecurityException) {
            return NetworkState.UNKNOWN
        } ?: return NetworkState.UNKNOWN
        if (!capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
            return NetworkState.OFFLINE
        }
        return if (capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)) {
            NetworkState.UNMETERED
        } else {
            NetworkState.METERED
        }
    }

    override fun isCharging(): Boolean {
        val status = try {
            batteryStatusProvider()
        } catch (_: Exception) {
            null
        } ?: return false
        return status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
    }

    companion object {
        private fun readBatteryStatus(context: Context): Int? {
            val manager = context.getSystemService(BatteryManager::class.java)
            if (manager != null) {
                try {
                    if (manager.isCharging) return BatteryManager.BATTERY_STATUS_CHARGING
                } catch (_: Exception) {
                    // Fall through to the sticky broadcast.
                }
            }
            val intent: Intent? = try {
                context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            } catch (_: Exception) {
                null
            }
            val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
            return status.takeIf { it >= 0 }
        }
    }
}
