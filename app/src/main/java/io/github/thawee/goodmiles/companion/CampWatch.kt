package io.github.thawee.goodmiles.companion

import android.content.Context
import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * The one Bluetooth monitor in the app, shared by the screen and [NightWatchService], because a battery or fridge accepts
 * a single connection. While [night] is set, the service decides what the monitor does. State changes on the main thread.
 */
class CampWatch private constructor(context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val notifier = AlertNotifier(context)
    private val insights = CampInsightsStore(context)
    private val _report = MutableStateFlow(insights.loadReport())
    val report: StateFlow<OvernightReport?> = _report
    private var screenEnabled = false
    private var screenDevices = emptyList<SavedBleDevice>()
    private var cabinReadings: List<DeviceRemote>? = null
    private val _night = MutableStateFlow<NightWatch?>(null)
    val night: StateFlow<NightWatch?> = _night

    val monitor =
        DirectBleMonitor(context) { fresh, all ->
            scope.launch {
                if (_night.value != null) heard(listOf(fresh)) else notifier.onDevicesUpdated(all)
            }
        }

    fun onCabinDevices(devices: List<DeviceRemote>) {
        cabinReadings = devices
        if (_night.value == null) {
            notifier.onDevicesUpdated(devices.filter(DeviceRemote::isFreshReading))
            syncMonitor(screenEnabled, screenDevices, devices)
        } else {
            heard(devices.filter(DeviceRemote::isFreshReading))
        }
    }

    fun syncFromScreen(enabled: Boolean, cabinWifiConnected: Boolean, devices: List<SavedBleDevice>) {
        screenEnabled = enabled
        screenDevices = devices
        if (!cabinWifiConnected) cabinReadings = null
        if (_night.value == null) syncMonitor(enabled, devices, if (cabinWifiConnected) cabinReadings.orEmpty() else null)
    }

    fun syncNight(devices: List<SavedBleDevice>, cabin: List<DeviceRemote>?, restartScan: Boolean = false) {
        if (restartScan) monitor.stopWatch()
        syncMonitor(true, devices, cabin, pollGapMs = 60_000L)
    }

    private fun syncMonitor(enabled: Boolean, saved: List<SavedBleDevice>, cabin: List<DeviceRemote>?, pollGapMs: Long = 20_000L) {
        monitor.syncState(enabled, cabinWifiConnected = false, devices = directRecoveryDevices(saved, cabin, enabled), pollGapMs = pollGapMs)
    }

    fun onScreenClosed() {
        monitor.stopDiscoveryScan()
        if (_night.value == null) monitor.stopWatch()
    }

    fun nightFollows(devices: List<SavedBleDevice>) {
        if (_night.value == null) {
            val previous = _report.value
            if (previous == null || previous.endedAtMs != null) {
                _report.value = OvernightReport(System.currentTimeMillis()).also(insights::saveReport)
            }
        }
        _night.value = (_night.value ?: NightWatch()).following(devices, now())
    }

    fun nightTick() = step { it.tick(now()) }

    fun endNight() {
        if (_night.value != null) {
            _report.value = _report.value?.copy(endedAtMs = System.currentTimeMillis())?.also(insights::saveReport)
        }
        _night.value = null
        monitor.stopWatch()
    }

    fun testAlarm() = notifier.ring(NightAlarm("test", "This is how a night alarm sounds. Swipe it away to stop it.", urgent = true))

    private fun heard(readings: List<DeviceRemote>) = readings.forEach { reading ->
        step { it.heard(reading, now()) }
        if (_night.value != null) {
            val next = _report.value?.heard(reading, System.currentTimeMillis())
            if (next != _report.value) _report.value = next?.also(insights::saveReport)
        }
    }

    private fun step(next: (NightWatch) -> NightStep) {
        val result = next(_night.value ?: return)
        _night.value = result.watch
        result.alarms.forEach(notifier::ring)
    }

    private fun now() = SystemClock.elapsedRealtime()

    companion object {
        @Volatile private var instance: CampWatch? = null

        fun get(context: Context): CampWatch =
            instance ?: synchronized(this) { instance ?: CampWatch(context.applicationContext).also { instance = it } }
    }
}
