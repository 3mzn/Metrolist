package com.metrolist.music.services

import android.content.ComponentName
import android.content.Context
import android.os.PowerManager
import android.provider.Settings

object NowPlayingBridge {
    @Volatile
    private var serviceBound = false

    @Volatile
    var active: Boolean = false
        private set

    fun refresh(context: Context) {
        val appContext = context.applicationContext
        active = !DeviceGuard.isProtectedDevice(appContext) &&
            serviceBound && isAccessibilityEnabled(appContext) && isBatteryUnrestricted(appContext)
    }

    fun onServiceConnected(context: Context) {
        serviceBound = true
        refresh(context)
    }

    fun onServiceDisconnected() {
        serviceBound = false
        active = false
    }

    private fun isAccessibilityEnabled(context: Context): Boolean {
        val component = ComponentName(context, NowPlayingBridgeService::class.java)
        val full = component.flattenToString()
        val short = component.flattenToShortString()
        val enabled = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
        ) ?: return false
        return enabled.split(':').any { it.equals(full, ignoreCase = true) || it.equals(short, ignoreCase = true) }
    }

    private fun isBatteryUnrestricted(context: Context): Boolean {
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
        return powerManager.isIgnoringBatteryOptimizations(context.packageName)
    }
}
