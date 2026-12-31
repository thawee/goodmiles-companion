package io.github.thawee.goodmiles.companion

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

private const val CHANNEL_ID = "camp_alerts"
private const val NIGHT_CHANNEL_ID = "night_alarms"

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

    /** Plays at the alarm volume, so a phone on silent still wakes its owner. An urgent alarm repeats until it is opened or dismissed. */
    fun ring(alarm: NightAlarm) {
        if (!allowed()) return
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(
            NotificationChannel(NIGHT_CHANNEL_ID, "Night alarms", NotificationManager.IMPORTANCE_HIGH).apply {
                setSound(
                    RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM),
                    AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build(),
                )
                enableVibration(true)
            },
        )
        val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val notification =
            NotificationCompat.Builder(context, NIGHT_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_night)
                .setContentTitle("Van alarm")
                .setContentText(alarm.text)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
        if (alarm.urgent) notification.flags = notification.flags or Notification.FLAG_INSISTENT
        nm.notify(NIGHT_CHANNEL_ID, alarm.address.hashCode(), notification)
    }

    private fun allowed(): Boolean =
        Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun notifyAlert(id: Int, message: String) {
        if (!allowed()) return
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
