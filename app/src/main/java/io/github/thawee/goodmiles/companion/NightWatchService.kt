package io.github.thawee.goodmiles.companion

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Keeps the camp devices watched while the phone is locked, until the user stops it. */
class NightWatchService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val watch by lazy { CampWatch.get(this) }
    private val store by lazy { CompanionStore(this) }
    private val wakeLock by lazy {
        getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "goodmiles:night-watch").apply { setReferenceCounted(false) }
    }
    private var loop: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            store.nightWatchOn = false
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification("Starting…"), foregroundType())
        } catch (e: Exception) {
            Log.w(TAG, "Night watch could not start", e)
            store.nightWatchOn = false
            stopSelf()
            return START_NOT_STICKY
        }
        store.nightWatchOn = true
        if (loop == null) loop = scope.launch { run() }
        return START_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        watch.endNight()
        if (wakeLock.isHeld) wakeLock.release()
        super.onDestroy()
    }

    private suspend fun run() {
        var devices: List<SavedBleDevice>? = null
        var scanStartedAt: Long? = null
        while (true) {
            wakeLock.acquire(WAKE_LIMIT_MS)
            val saved = withContext(Dispatchers.IO) { store.loadBleDevices() }
            watch.nightFollows(saved)
            val cabin = withContext(Dispatchers.IO) { cabinStatus() }
            val now = SystemClock.elapsedRealtime()
            if (cabin != null) {
                // Cabin needs the battery's and fridge's only Bluetooth connection.
                watch.monitor.stopWatch()
                scanStartedAt = null
                watch.onCabinDevices(cabin.devices)
            } else if (scanStartedAt == null || saved != devices || now - scanStartedAt >= SCAN_RESTART_MS) {
                watch.monitor.syncState(enabled = true, cabinWifiConnected = false, devices = saved, pollGapMs = POLL_GAP_MS)
                scanStartedAt = now
            }
            devices = saved
            watch.nightTick()
            val summary = watch.night.value?.summary(now).orEmpty()
            val text = if (cabin == null && !watch.monitor.bluetoothOn()) "Bluetooth is off · $summary" else summary
            getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(text))
            delay(CYCLE_MS)
        }
    }

    private fun cabinStatus(): CabinStatus? {
        val url = CabinRemoteClient.normalizeBaseUrl(store.cabinUrl) ?: return null
        return runCatching { CabinRemoteClient.fetchStatus(url) }.getOrNull()
    }

    private fun foregroundType(): Int =
        // Before Android 12 a Bluetooth scan needs location access, also from a service.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
        } else {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        }

    private fun notification(text: String): Notification {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Watch tonight", NotificationManager.IMPORTANCE_LOW),
        )
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, NightWatchService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_night)
            .setContentTitle("Watching the van tonight")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .addAction(0, "Stop", stop)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    companion object {
        private const val TAG = "NightWatch"
        private const val CHANNEL_ID = "night_watch"
        private const val NOTIFICATION_ID = 7001
        private const val ACTION_STOP = "io.github.thawee.goodmiles.companion.STOP_NIGHT_WATCH"
        private const val CYCLE_MS = 60_000L
        private const val POLL_GAP_MS = 60_000L

        /** Android moves a scan that runs for 10 minutes or more to the background, where it hears almost nothing. */
        private const val SCAN_RESTART_MS = 5 * 60_000L

        /** Renewed every cycle, so a stuck service cannot hold the phone awake. */
        private const val WAKE_LIMIT_MS = 5 * 60_000L

        fun start(context: Context) = ContextCompat.startForegroundService(context, Intent(context, NightWatchService::class.java))

        fun stop(context: Context) {
            CompanionStore(context).nightWatchOn = false
            context.stopService(Intent(context, NightWatchService::class.java))
        }
    }
}
