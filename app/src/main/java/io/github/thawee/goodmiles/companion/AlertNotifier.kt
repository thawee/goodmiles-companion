package io.github.thawee.goodmiles.companion

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

private const val CHANNEL_ID = "camp_alerts"

/** Fires phone alerts when a monitored Camp device transitions into a warning state. */
class AlertNotifier(private val context: Context) {
    private val activeWarnings = mutableMapOf<String, String>()

    fun onDevicesUpdated(devices: List<DeviceRemote>) {
        val current = devices.mapNotNull { d -> d.warning?.let { d.address to "${d.name}: $it" } }.toMap()
        current.forEach { (address, message) ->
            if (activeWarnings[address] != message) {
                notifyAlert(address.hashCode(), message)
            }
        }
        activeWarnings.clear()
        activeWarnings.putAll(current)
    }

    private fun notifyAlert(id: Int, message: String) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Camp alerts", NotificationManager.IMPORTANCE_HIGH),
        )
        val notification =
            NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_launcher)
                .setContentTitle("Goodmiles Cabin alert")
                .setContentText(message)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .build()
        nm.notify(id, notification)
    }
}
