package dev.marketwidget.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities

/** Network checks the workers make themselves, so a failed fetch can say why. */
object Connectivity {
    fun isOnline(context: Context): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return true
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    /**
     * A hint to add to a network error when Data Saver is on and this app is not exempt: Android
     * then blocks its background requests on mobile data. Null when that is not the case.
     */
    fun dataSaverHint(context: Context): String? {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return null
        val restricted = cm.restrictBackgroundStatus == ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED
        return if (restricted && cm.isActiveNetworkMetered) "Data Saver blocks this app's background data" else null
    }
}
