package io.github.thawee.goodmiles.companion

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.ParcelUuid
import android.os.SystemClock
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.roundToInt

enum class BleCampKind(val broadcastsOnly: Boolean, val label: String) {
    BATTERY(false, "JK BMS Battery"),
    FRIDGE(false, "Compressor Fridge"),
    SENSOR(true, "Temp / Humidity (BTHome)"),
    WATER(true, "Fresh Water Tank (BTHome)"),
    GREY_TANK(true, "Grey Water Tank (BTHome)"),
    METERED_BATTERY(true, "12V Shunt Battery (BTHome)"),
    ;

    companion object {
        fun fromWire(raw: String?): BleCampKind? =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) }
    }
}

data class SavedBleDevice(
    val address: String,
    val name: String,
    val kind: BleCampKind,
    val lowPercent: Int = 20,
    val supplyTenths: Int = 120,
    val litres: Int = 40,
    val ampHours: Int = 120,
)

data class DiscoveredBleCandidate(
    val address: String,
    val name: String,
    val rssi: Int,
    val detectedKind: BleCampKind?,
    val previewHeadline: String? = null,
)

/**
 * Pure, unit-testable BLE protocol decoders for Ignition-Off Camp Mode:
 * - JK BMS v6+ 24-cell and 32-cell status frames (read-only 0x96 / 0x97 requests)
 * - BLE 0x1234 compressor fridges (WT-0001 / Alpicool / BrassMonkey read-only state query)
 * - BTHome v2 unencrypted passive advertisements (0xFCD2: temperature, humidity, fresh/grey water, 12V INA226 shunt)
 */
object DirectBleProtocols {
    fun bleUuid(short16: Int): UUID = UUID((short16.toLong() shl 32) or 0x1000L, -0x7FFFFF7FA064CB05L)

    val BTHOME_UUID: UUID = bleUuid(0xFCD2)
    val JK_SERVICE_UUID: UUID = bleUuid(0xFFE0)
    val JK_CHAR_UUID: UUID = bleUuid(0xFFE1)
    val FRIDGE_SERVICE_UUID: UUID = bleUuid(0x1234)
    val FRIDGE_WRITE_UUID: UUID = bleUuid(0x1235)
    val FRIDGE_NOTIFY_UUID: UUID = bleUuid(0x1236)
    val CCCD_UUID: UUID = bleUuid(0x2902)

    private val JK_REQ_START = byteArrayOf(0xAA.toByte(), 0x55, 0x90.toByte(), 0xEB.toByte())
    private val JK_REP_START = byteArrayOf(0x55, 0xAA.toByte(), 0xEB.toByte(), 0x90.toByte())
    private const val JK_REPLY_LEN = 300

    fun jkRequest(code: Int): ByteArray =
        JK_REQ_START.copyOf(20).also { buf ->
            buf[4] = code.toByte()
            buf[19] = (0 until 19).sumOf { buf.u8(it) }.toByte()
        }

    fun fridgeQuery(): ByteArray = byteArrayOf(0xFE.toByte(), 0xFE.toByte(), 3, 1, 2, 0)

    data class DecodedBattery(
        val chargePercent: Int,
        val voltageV: Double,
        val powerWatts: Int,
        val tempC: Double?,
        val minutesLeft: Int?,
        val faultWarning: String?,
    )

    data class DecodedFridge(
        val on: Boolean,
        val eco: Boolean,
        val currentC: Double,
        val targetC: Double,
        val supplyV: Double,
    )

    sealed interface DecodedBthome {
        val kind: BleCampKind
            get() = when (this) {
                is TempHumidity -> BleCampKind.SENSOR
                is FreshWater -> BleCampKind.WATER
                is GreyWater -> BleCampKind.GREY_TANK
                is ShuntBattery -> BleCampKind.METERED_BATTERY
            }

        data class TempHumidity(val tempC: Double, val humidityPct: Int?, val batteryPct: Int?) : DecodedBthome
        data class ShuntBattery(val chargePct: Int?, val voltageV: Double, val powerWatts: Int) : DecodedBthome
        data class FreshWater(val litres: Double, val sensorProblem: Boolean) : DecodedBthome
        data class GreyWater(val nearlyFull: Boolean) : DecodedBthome
    }

    private val JK_FAULT_LABELS =
        mapOf(
            1 to "BMS overheat",
            5 to "Cell overvoltage",
            6 to "Charge overcurrent",
            7 to "Discharge overcurrent",
            8 to "Battery overheat",
            9 to "Low-temp cut",
            11 to "Cell undervoltage",
            12 to "Pack undervoltage",
            13 to "Overload protection",
            14 to "Short-circuit protection",
            15 to "MOS overheat",
            16 to "BMS hardware fault",
            17 to "BMS sensor fault",
            21 to "Connector overheat",
        )

    fun decodeJkBuffer(buffer: ByteArray): DecodedBattery? {
        val start = buffer.indexOfSeq(JK_REP_START)
        if (start < 0 || buffer.size - start < JK_REPLY_LEN) return null
        val frame = buffer.copyOfRange(start, start + JK_REPLY_LEN)
        val sum = (0 until JK_REPLY_LEN - 1).sumOf { frame.u8(it) }.toByte()
        if (sum != frame[JK_REPLY_LEN - 1] || frame.u8(4) != 0x02) return null

        return listOf(24, 32).firstNotNullOfOrNull { room ->
            val shift = (room - 24) * 4
            val cells = (0 until room).map { frame.u16(6 + it * 2) }.filter { it > 0 }
            val totalMv = frame.u32(118 + shift)
            val charge = frame.u8(141 + shift)
            val fullMah = frame.u32(146 + shift)
            val fits = cells.isNotEmpty() && abs(cells.sum() - totalMv) <= totalMv * 0.03 && charge <= 100 && fullMah > 0
            if (!fits) return@firstNotNullOfOrNull null
            val currentMa = frame.i32(126 + shift)
            val remainingMah = frame.u32(142 + shift)
            val volts = totalMv / 1000.0
            val watts = (volts * (currentMa / 1000.0)).roundToInt()
            val temps = listOfNotNull(frame.celsiusOrNull(130 + shift), frame.celsiusOrNull(132 + shift))
            val faultBits = if (room == 32) frame.i32(134 + shift) else frame.u16(136 + shift)
            val fault = JK_FAULT_LABELS.firstNotNullOfOrNull { (bit, label) -> label.takeIf { ((faultBits ushr bit) and 1) == 1 } }
            val minsLeft =
                if (currentMa < -200 && remainingMah > 0) {
                    ((remainingMah.toDouble() / -currentMa.toDouble()) * 60.0).roundToInt().coerceIn(1, 96 * 60)
                } else {
                    null
                }
            DecodedBattery(
                chargePercent = charge,
                voltageV = volts,
                powerWatts = watts,
                tempC = temps.maxOrNull(),
                minutesLeft = minsLeft,
                faultWarning = fault,
            )
        }
    }

    fun decodeFridgeReply(bytes: ByteArray): DecodedFridge? {
        for (start in 0..(bytes.size - 24)) {
            val restLen = bytes.u8(start + 2)
            val end = start + 3 + restLen
            val valid =
                bytes.u8(start) == 0xFE &&
                    bytes.u8(start + 1) == 0xFE &&
                    end <= bytes.size &&
                    restLen >= 21 &&
                    bytes.u8(start + 3) == 1 &&
                    ((start until end - 2).sumOf { bytes.u8(it) } and 0xFFFF) == ((bytes.u8(end - 2) shl 8) or bytes.u8(end - 1))
            if (!valid) continue
            val d = start + 4
            val fahrenheit = bytes.u8(d + 9) == 1
            fun toC(idx: Int): Double = bytes[idx].toInt().let { if (fahrenheit) (it - 32) * 5.0 / 9.0 else it.toDouble() }
            return DecodedFridge(
                on = bytes.u8(d + 1) == 1,
                eco = bytes.u8(d + 2) == 1,
                targetC = toC(d + 4),
                currentC = toC(d + 14),
                supplyV = bytes.u8(d + 16) + bytes.u8(d + 17) / 10.0,
            )
        }
        return null
    }

    private val BTHOME_SIZES =
        mapOf(
            0x00 to 1,
            0x01 to 1,
            0x02 to 2,
            0x03 to 2,
            0x0C to 2,
            0x20 to 1,
            0x26 to 1,
            0x2E to 1,
            0x3A to 1,
            0x45 to 2,
            0x55 to 4,
            0x5C to 4,
        )

    fun decodeBthome(data: ByteArray): DecodedBthome? {
        if (data.isEmpty() || (data.u8(0) shr 5) != 2 || (data.u8(0) and 0x01) != 0) return null
        val values = mutableMapOf<Int, Int>()
        var at = 1
        while (at < data.size) {
            val id = data.u8(at)
            val len = BTHOME_SIZES[id] ?: break
            if (at + len >= data.size) break
            var v = 0
            for (b in 0 until len) v = v or (data.u8(at + 1 + b) shl (8 * b))
            values[id] = v
            at += 1 + len
        }
        val tempC = values[0x45]?.let { it.toShort() / 10.0 } ?: values[0x02]?.let { it.toShort() / 100.0 }
        val mv = values[0x0C]
        val powerRaw = values[0x5C]
        val volumeMl = values[0x55]
        val wet = values[0x20]
        return when {
            tempC != null ->
                DecodedBthome.TempHumidity(
                    tempC = tempC,
                    humidityPct = values[0x2E] ?: values[0x03]?.let { it / 100 },
                    batteryPct = values[0x01],
                )
            mv != null && powerRaw != null ->
                DecodedBthome.ShuntBattery(
                    chargePct = values[0x01],
                    voltageV = mv / 1000.0,
                    powerWatts = (powerRaw / 100.0).roundToInt(),
                )
            volumeMl != null ->
                DecodedBthome.FreshWater(
                    litres = volumeMl.toUInt().toDouble() / 1000.0,
                    sensorProblem = values[0x26] == 1,
                )
            wet != null -> DecodedBthome.GreyWater(nearlyFull = wet == 1)
            else -> null
        }
    }

    fun toDeviceRemote(device: SavedBleDevice, battery: DecodedBattery): DeviceRemote {
        val powerLabel = if (battery.powerWatts > 0) "+${battery.powerWatts} W" else "${battery.powerWatts} W"
        val timeLabel =
            battery.minutesLeft?.let { mins ->
                if (mins >= 60) "${mins / 60}h ${mins % 60}m left" else "${mins}m left"
            }
        val detail =
            listOfNotNull(
                powerLabel,
                String.format(Locale.US, "%.2f V", battery.voltageV),
                battery.tempC?.let { "${it.roundToInt()}°C" },
                timeLabel,
            ).joinToString(" · ")
        val warning =
            when {
                battery.faultWarning != null -> battery.faultWarning
                battery.chargePercent <= device.lowPercent -> "Low battery (${battery.chargePercent}%)"
                (battery.tempC ?: 0.0) >= 50.0 -> "Battery hot (${battery.tempC?.roundToInt()}°C)"
                else -> null
            }
        return DeviceRemote(
            address = device.address,
            name = device.name,
            kind = device.kind.name,
            headline = "${battery.chargePercent}%",
            detail = detail,
            warning = warning,
            fresh = true,
        )
    }

    fun toDeviceRemote(device: SavedBleDevice, fridge: DecodedFridge): DeviceRemote {
        val mode = if (!fridge.on) "Off" else if (fridge.eco) "Eco" else "Max"
        val detail =
            listOf(
                mode,
                "Set ${fridge.targetC.roundToInt()}°C",
                String.format(Locale.US, "%.1f V", fridge.supplyV),
            ).joinToString(" · ")
        val lowLimit = (device.supplyTenths / 10.0) * if (fridge.supplyV >= 18.0) 2 else 1
        val warning =
            when {
                fridge.supplyV > 0.0 && fridge.supplyV < lowLimit ->
                    String.format(Locale.US, "Low supply (%.1f V)", fridge.supplyV)
                fridge.on && fridge.currentC > fridge.targetC + 6.0 ->
                    "Warm (${fridge.currentC.roundToInt()}°C vs ${fridge.targetC.roundToInt()}°C)"
                else -> null
            }
        return DeviceRemote(
            address = device.address,
            name = device.name,
            kind = device.kind.name,
            headline = if (fridge.on) "${fridge.currentC.roundToInt()}°C" else "Off · ${fridge.currentC.roundToInt()}°C",
            detail = detail,
            warning = warning,
            fresh = true,
        )
    }

    fun toDeviceRemote(device: SavedBleDevice, bthome: DecodedBthome): DeviceRemote =
        when (bthome) {
            is DecodedBthome.TempHumidity ->
                DeviceRemote(
                    address = device.address,
                    name = device.name,
                    kind = device.kind.name,
                    headline = String.format(Locale.US, "%.1f°C", bthome.tempC),
                    fresh = true,
                    detail =
                        listOfNotNull(
                            bthome.humidityPct?.let { "$it% RH" },
                            bthome.batteryPct?.let { "Sensor $it%" },
                        ).joinToString(" · ").ifBlank { "BTHome live" },
                )
            is DecodedBthome.ShuntBattery -> {
                val power = if (bthome.powerWatts > 0) "+${bthome.powerWatts} W" else "${bthome.powerWatts} W"
                val warn =
                    if (bthome.chargePct != null && bthome.chargePct <= device.lowPercent) {
                        "Low battery (${bthome.chargePct}%)"
                    } else {
                        null
                    }
                DeviceRemote(
                    address = device.address,
                    name = device.name,
                    kind = device.kind.name,
                    headline = bthome.chargePct?.let { "$it%" } ?: String.format(Locale.US, "%.2fV", bthome.voltageV),
                    detail = "$power · ${String.format(Locale.US, "%.2f V", bthome.voltageV)}",
                    warning = warn,
                    fresh = true,
                )
            }
            is DecodedBthome.FreshWater -> {
                val pct = ((bthome.litres / device.litres.coerceAtLeast(1)) * 100.0).roundToInt().coerceIn(0, 100)
                val warn =
                    when {
                        bthome.sensorProblem -> "Tank sensor mismatch"
                        pct <= device.lowPercent -> "Low fresh water (${bthome.litres.roundToInt()} L)"
                        else -> null
                    }
                DeviceRemote(
                    address = device.address,
                    name = device.name,
                    kind = device.kind.name,
                    headline = "$pct%",
                    detail = "${bthome.litres.roundToInt()} of ${device.litres} L",
                    litresLeft = bthome.litres.takeUnless { bthome.sensorProblem },
                    warning = warn,
                    fresh = true,
                )
            }
            is DecodedBthome.GreyWater ->
                DeviceRemote(
                    address = device.address,
                    name = device.name,
                    kind = device.kind.name,
                    headline = if (bthome.nearlyFull) "Full" else "OK",
                    detail = if (bthome.nearlyFull) "Empty grey tank soon" else "Below 75% mark",
                    warning = if (bthome.nearlyFull) "Grey tank nearly full" else null,
                    fresh = true,
                )
        }

    /** Extracts configured BLE devices from a Goodmiles Cabin Camp backup JSON so the user doesn't have to pair twice. */
    @Suppress("UNCHECKED_CAST")
    fun importDevicesFromCampBackup(campBackupJson: String): List<SavedBleDevice> =
        runCatching {
            val root = SimpleJson.parseObject(campBackupJson)
            root.arr("devices").mapNotNull { it as? Map<String, Any?> }.mapNotNull { d ->
                val addr = d.str("address")?.trim()?.uppercase()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                val kind = BleCampKind.fromWire(d.str("kind")) ?: return@mapNotNull null
                val name = d.str("name")?.trim()?.ifEmpty { kind.label } ?: kind.label
                SavedBleDevice(
                    address = addr,
                    name = name,
                    kind = kind,
                    lowPercent = d.intVal("lowPercent") ?: 20,
                    supplyTenths = d.intVal("supplyTenths") ?: 120,
                    litres = d.intVal("litres") ?: 40,
                    ampHours = d.intVal("ampHours") ?: 120,
                )
            }
        }.getOrDefault(emptyList())

    private fun ByteArray.u8(at: Int): Int = this[at].toInt() and 0xFF
    private fun ByteArray.u16(at: Int): Int = u8(at) or (u8(at + 1) shl 8)
    private fun ByteArray.i32(at: Int): Int = u16(at) or (u16(at + 2) shl 16)
    private fun ByteArray.u32(at: Int): Long = i32(at).toLong() and 0xFFFF_FFFFL
    private fun ByteArray.celsiusOrNull(at: Int): Double? = (u16(at).toShort() / 10.0).takeIf { it in -50.0..150.0 }
    private fun ByteArray.indexOfSeq(seq: ByteArray): Int =
        (0..size - seq.size).firstOrNull { i -> seq.indices.all { j -> this[i + j] == seq[j] } } ?: -1
}

/**
 * Manages phone-direct BLE monitoring when Cabin Wi-Fi is offline (van ignition off),
 * and yields active GATT slots automatically as soon as Cabin Wi-Fi connects.
 */
class DirectBleMonitor(
    private val context: Context,
    private val onReading: (fresh: DeviceRemote, all: List<DeviceRemote>) -> Unit,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _liveReadings = MutableStateFlow<Map<String, DeviceRemote>>(emptyMap())
    val liveReadings: StateFlow<Map<String, DeviceRemote>> = _liveReadings.asStateFlow()

    private val _discovered = MutableStateFlow<List<DiscoveredBleCandidate>>(emptyList())
    val discovered: StateFlow<List<DiscoveredBleCandidate>> = _discovered.asStateFlow()

    private val _scanningForNew = MutableStateFlow(false)
    val scanningForNew: StateFlow<Boolean> = _scanningForNew.asStateFlow()

    private var watchJob: Job? = null
    private var expiryJob: Job? = null
    private var activeWatch: Pair<List<SavedBleDevice>, Long>? = null
    private val heardAt = ConcurrentHashMap<String, Long>()
    private var discoveryJob: Job? = null
    private var passiveCallback: ScanCallback? = null

    fun requiredPermissions(): Array<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }

    fun hasBlePermissions(): Boolean =
        requiredPermissions().all { perm ->
            ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
        }

    fun bluetoothOn(): Boolean = adapter() != null

    private fun adapter(): BluetoothAdapter? =
        context.getSystemService(BluetoothManager::class.java)?.adapter?.takeIf { it.isEnabled }

    /** Updates the active Ignition-Off watch loop. Stops immediately when [cabinWifiConnected] is true. */
    fun syncState(
        enabled: Boolean,
        cabinWifiConnected: Boolean,
        devices: List<SavedBleDevice>,
        pollGapMs: Long = 20_000L,
    ) {
        if (!enabled || cabinWifiConnected || devices.isEmpty() || !hasBlePermissions()) {
            stopWatch()
            return
        }
        if (activeWatch == (devices to pollGapMs) && bluetoothOn()) return
        startWatch(devices, pollGapMs)
    }

    @SuppressLint("MissingPermission")
    private fun startWatch(devices: List<SavedBleDevice>, pollGapMs: Long) {
        stopWatch()
        val btAdapter = adapter() ?: return
        activeWatch = devices.toList() to pollGapMs
        if (expiryJob == null) expiryJob = scope.launch {
            while (isActive) {
                delay(60_000L)
                val now = SystemClock.elapsedRealtime()
                _liveReadings.update { readings ->
                    readings.mapValues { (address, reading) ->
                        if (now - (heardAt[address] ?: 0L) >= NightWatch.SILENT_MS) {
                            reading.copy(fresh = false, headline = null, warning = null, detail = "No recent reading", litresLeft = null)
                        } else reading
                    }
                }
            }
        }
        val byAddress = devices.associateBy { it.address.uppercase() }

        // 1. Passive BTHome v2 broadcast listener for sensors, water tanks, and 12V shunt
        if (devices.any { it.kind.broadcastsOnly }) {
            val scanner = btAdapter.bluetoothLeScanner
            if (scanner != null) {
                val cb =
                    object : ScanCallback() {
                        override fun onScanResult(callbackType: Int, result: ScanResult) {
                            if (passiveCallback !== this) return
                            val addr = result.device?.address?.uppercase() ?: return
                            val saved = byAddress[addr] ?: return
                            val payload = result.scanRecord?.getServiceData(ParcelUuid(DirectBleProtocols.BTHOME_UUID)) ?: return
                            val decoded = DirectBleProtocols.decodeBthome(payload) ?: return
                            if (decoded.kind == saved.kind) publishReading(DirectBleProtocols.toDeviceRemote(saved, decoded))
                        }
                    }
                // Android stops a scan without filters while the screen is off.
                val filters =
                    devices.filter { it.kind.broadcastsOnly && BluetoothAdapter.checkBluetoothAddress(it.address.uppercase()) }
                        .map { ScanFilter.Builder().setDeviceAddress(it.address.uppercase()).build() } +
                        ScanFilter.Builder().setServiceData(ParcelUuid(DirectBleProtocols.BTHOME_UUID), byteArrayOf()).build()
                val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_BALANCED).build()
                runCatching {
                    scanner.startScan(filters, settings, cb)
                    passiveCallback = cb
                }
            }
        }

        // 2. Sequential GATT poll loop for JK BMS battery and BLE 0x1234 compressor fridge
        val gattDevices = devices.filter { !it.kind.broadcastsOnly }
        if (gattDevices.isNotEmpty()) {
            watchJob =
                scope.launch {
                    while (isActive) {
                        val activeAdapter = adapter()
                        if (activeAdapter != null) {
                            for (dev in gattDevices) {
                                if (!isActive) break
                                val reading = pollGattOnce(activeAdapter, dev)
                                if (isActive && reading != null) publishReading(reading)
                                delay(1_500L)
                            }
                        }
                        delay(pollGapMs)
                    }
                }
        }
    }

    @SuppressLint("MissingPermission")
    fun stopWatch() {
        activeWatch = null
        expiryJob?.cancel()
        expiryJob = null
        _liveReadings.value = emptyMap()
        heardAt.clear()
        watchJob?.cancel()
        watchJob = null
        val cb = passiveCallback
        passiveCallback = null
        if (cb != null && hasBlePermissions()) {
            runCatching { adapter()?.bluetoothLeScanner?.stopScan(cb) }
        }
    }

    @SuppressLint("MissingPermission")
    fun startDiscoveryScan(existingAddresses: Set<String>) {
        if (!hasBlePermissions()) return
        val scanner = adapter()?.bluetoothLeScanner ?: return
        discoveryJob?.cancel()
        _discovered.value = emptyList()
        _scanningForNew.value = true
        val found = LinkedHashMap<String, DiscoveredBleCandidate>()
        val cb =
            object : ScanCallback() {
                override fun onScanResult(callbackType: Int, result: ScanResult) {
                    val addr = result.device?.address?.uppercase() ?: return
                    if (addr in existingAddresses) return
                    val record = result.scanRecord
                    val name = (record?.deviceName ?: result.device?.name)?.trim().orEmpty()
                    val uuids = record?.serviceUuids?.map { it.uuid }.orEmpty()
                    val bthomeBytes = record?.getServiceData(ParcelUuid(DirectBleProtocols.BTHOME_UUID))
                    val bthome = bthomeBytes?.let(DirectBleProtocols::decodeBthome)
                    val kind =
                        when {
                            bthome != null -> bthome.kind
                            DirectBleProtocols.FRIDGE_SERVICE_UUID in uuids ||
                                name.startsWith("WT-", ignoreCase = true) ||
                                name.contains("Alpicool", ignoreCase = true) -> BleCampKind.FRIDGE
                            DirectBleProtocols.JK_SERVICE_UUID in uuids ||
                                name.contains("JK", ignoreCase = true) ||
                                name.contains("BMS", ignoreCase = true) -> BleCampKind.BATTERY
                            else -> null
                        }
                    if (kind == null && name.isBlank()) return
                    val preview =
                        when (bthome) {
                            is DirectBleProtocols.DecodedBthome.TempHumidity -> String.format(Locale.US, "%.1f°C", bthome.tempC)
                            is DirectBleProtocols.DecodedBthome.FreshWater -> "${bthome.litres.roundToInt()} L"
                            is DirectBleProtocols.DecodedBthome.GreyWater -> if (bthome.nearlyFull) "Full" else "OK"
                            is DirectBleProtocols.DecodedBthome.ShuntBattery -> String.format(Locale.US, "%.2f V", bthome.voltageV)
                            null -> null
                        }
                    found[addr] =
                        DiscoveredBleCandidate(
                            address = addr,
                            name = name.ifBlank { kind?.label ?: addr },
                            rssi = result.rssi,
                            detectedKind = kind,
                            previewHeadline = preview,
                        )
                    _discovered.value = found.values.sortedByDescending { (if (it.detectedKind != null) 1000 else 0) + it.rssi }
                }
            }
        discoveryJob =
            scope.launch {
                val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
                runCatching { scanner.startScan(null, settings, cb) }
                try {
                    delay(12_000L)
                } finally {
                    runCatching { scanner.stopScan(cb) }
                    _scanningForNew.value = false
                }
            }
    }

    fun stopDiscoveryScan() {
        discoveryJob?.cancel()
        discoveryJob = null
        _scanningForNew.value = false
    }

    private fun publishReading(remote: DeviceRemote) {
        val address = remote.address.uppercase()
        heardAt[address] = SystemClock.elapsedRealtime()
        _liveReadings.update { it + (address to remote.copy(fresh = true)) }
        onReading(remote.copy(fresh = true), _liveReadings.value.values.toList())
    }

    @SuppressLint("MissingPermission")
    private suspend fun pollGattOnce(
        btAdapter: BluetoothAdapter,
        saved: SavedBleDevice,
    ): DeviceRemote? {
        val device: BluetoothDevice = runCatching { btAdapter.getRemoteDevice(saved.address) }.getOrNull() ?: return null
        val stepEvents = Channel<Int>(Channel.UNLIMITED)
        val incoming = Channel<ByteArray>(Channel.UNLIMITED)
        var gatt: BluetoothGatt? = null

        val callback =
            object : BluetoothGattCallback() {
                override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
                    if (status == BluetoothGatt.GATT_SUCCESS && newState == BluetoothProfile.STATE_CONNECTED) {
                        stepEvents.trySend(1)
                    } else {
                        stepEvents.close()
                        incoming.close()
                    }
                }

                override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
                    if (status == BluetoothGatt.GATT_SUCCESS) stepEvents.trySend(2) else stepEvents.close()
                }

                override fun onDescriptorWrite(g: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
                    stepEvents.trySend(3)
                }

                override fun onCharacteristicChanged(
                    g: BluetoothGatt,
                    characteristic: BluetoothGattCharacteristic,
                    value: ByteArray,
                ) {
                    incoming.trySend(value)
                }

                @Suppress("DEPRECATION")
                @Deprecated("Pre-API 33 GATT callback")
                override fun onCharacteristicChanged(
                    g: BluetoothGatt,
                    characteristic: BluetoothGattCharacteristic,
                ) {
                    characteristic.value?.let { incoming.trySend(it.copyOf()) }
                }
            }

        return try {
            gatt = device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE) ?: return null
            withTimeoutOrNull(10_000L) { stepEvents.receiveCatching().getOrNull() } ?: return null
            if (!gatt.discoverServices()) return null
            withTimeoutOrNull(6_000L) { stepEvents.receiveCatching().getOrNull() } ?: return null

            val (serviceUuid, writeUuid, notifyUuid) =
                when (saved.kind) {
                    BleCampKind.BATTERY ->
                        Triple(
                            DirectBleProtocols.JK_SERVICE_UUID,
                            DirectBleProtocols.JK_CHAR_UUID,
                            DirectBleProtocols.JK_CHAR_UUID,
                        )
                    BleCampKind.FRIDGE ->
                        Triple(
                            DirectBleProtocols.FRIDGE_SERVICE_UUID,
                            DirectBleProtocols.FRIDGE_WRITE_UUID,
                            DirectBleProtocols.FRIDGE_NOTIFY_UUID,
                        )
                    else -> return null
                }
            val service = gatt.getService(serviceUuid) ?: return null
            val chars = service.characteristics
            val notifyChar =
                chars.firstOrNull {
                    it.uuid == notifyUuid && (it.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0
                } ?: return null
            val writeChar =
                chars.firstOrNull {
                    it.uuid == writeUuid &&
                        (it.properties and (BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE)) != 0
                } ?: return null

            gatt.setCharacteristicNotification(notifyChar, true)
            val cccd = notifyChar.getDescriptor(DirectBleProtocols.CCCD_UUID)
            if (cccd != null) {
                @Suppress("DEPRECATION")
                cccd.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                @Suppress("DEPRECATION")
                gatt.writeDescriptor(cccd)
                withTimeoutOrNull(4_000L) { stepEvents.receiveCatching().getOrNull() }
            }

            fun writePacket(payload: ByteArray) {
                @Suppress("DEPRECATION")
                writeChar.value = payload
                writeChar.writeType = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
                @Suppress("DEPRECATION")
                gatt.writeCharacteristic(writeChar)
            }

            when (saved.kind) {
                BleCampKind.BATTERY -> {
                    writePacket(DirectBleProtocols.jkRequest(0x97))
                    delay(250L)
                    writePacket(DirectBleProtocols.jkRequest(0x96))
                    var acc = ByteArray(0)
                    withTimeoutOrNull(5_000L) {
                        while (isActive) {
                            val chunk = incoming.receiveCatching().getOrNull() ?: break
                            acc += chunk
                            val decoded = DirectBleProtocols.decodeJkBuffer(acc)
                            if (decoded != null) return@withTimeoutOrNull DirectBleProtocols.toDeviceRemote(saved, decoded)
                        }
                        null
                    }
                }
                BleCampKind.FRIDGE -> {
                    writePacket(DirectBleProtocols.fridgeQuery())
                    var acc = ByteArray(0)
                    withTimeoutOrNull(5_000L) {
                        while (isActive) {
                            val chunk = incoming.receiveCatching().getOrNull() ?: break
                            acc += chunk
                            val decoded = DirectBleProtocols.decodeFridgeReply(acc)
                            if (decoded != null) return@withTimeoutOrNull DirectBleProtocols.toDeviceRemote(saved, decoded)
                        }
                        null
                    }
                }
            }
        } catch (_: Exception) {
            null
        } finally {
            runCatching { gatt?.disconnect() }
            runCatching { gatt?.close() }
        }
    }
}
