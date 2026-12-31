package io.github.thawee.goodmiles.companion

import android.content.Intent
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val BleOkGreen = Color(0xFF22C55E)
private val BleWarnAmber = Color(0xFFF59E0B)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DirectBleCampCard(
    cabinConnected: Boolean,
    bleWatchEnabled: Boolean,
    hasBlePermissions: Boolean,
    savedDevices: List<SavedBleDevice>,
    liveReadings: Map<String, DeviceRemote>,
    discoveredCandidates: List<DiscoveredBleCandidate>,
    scanning: Boolean,
    night: NightWatch?,
    onToggleNight: (Boolean) -> Unit,
    onTestAlarm: () -> Unit,
    onToggleWatch: (Boolean) -> Unit,
    onRequestPermissions: () -> Unit,
    onStartScan: () -> Unit,
    onStopScan: () -> Unit,
    onSaveDevice: (SavedBleDevice) -> Unit,
    onDeleteDevice: (String) -> Unit,
    cabinReadings: List<DeviceRemote> = emptyList(),
) {
    var showAddDialog by remember { mutableStateOf(false) }
    var editingCandidate by remember { mutableStateOf<DiscoveredBleCandidate?>(null) }

    val badge =
        when {
            night != null -> "WATCHING TONIGHT"
            cabinConnected -> "CABIN + BROADCAST RECOVERY"
            bleWatchEnabled && hasBlePermissions && savedDevices.isNotEmpty() -> "PHONE BLUETOOTH WATCH"
            else -> "IGNITION-OFF READY"
        }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(16.dp),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "IGNITION-OFF BLE CAMP MONITOR",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    badge,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (badge == "PHONE BLUETOOTH WATCH" || night != null) BleOkGreen else BleWarnAmber,
                    modifier =
                        Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                            .padding(horizontal = 7.dp, vertical = 2.dp),
                )
            }
            Spacer(Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Direct Phone Bluetooth Watch", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Text(
                        if (cabinConnected) {
                            "Cabin owns battery and fridge Bluetooth. The phone can recover missing broadcast sensors without taking those connections."
                        } else {
                            "Phone Bluetooth takes over when Cabin is offline. Keep Bluetooth on and stay near the van."
                        },
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = bleWatchEnabled, onCheckedChange = onToggleWatch)
            }

            if (!hasBlePermissions) {
                Spacer(Modifier.height(8.dp))
                Button(onClick = onRequestPermissions, modifier = Modifier.fillMaxWidth()) {
                    Text("Allow Bluetooth Access for Overnight Watch")
                }
            }

            if (savedDevices.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Sleep · Watch tonight", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        Text(
                            night?.summary(SystemClock.elapsedRealtime())
                                ?: "Keeps watching while the phone is locked. Rings if a device warns or sends nothing for 15 minutes. Keep the phone near the van and on its charger.",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = night != null, onCheckedChange = onToggleNight)
                }
                val context = LocalContext.current
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = onTestAlarm) { Text("Test alarm") }
                    val unrestricted = context.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(context.packageName) == true
                    if (!unrestricted) {
                        TextButton(
                            onClick = { runCatching { context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) } },
                        ) { Text("Allow all-night battery use") }
                    }
                }
            }

            if (cabinConnected && savedDevices.any { !it.kind.broadcastsOnly && cabinReadings.none { r -> r.address.equals(it.address, true) && r.isFreshReading() } }) {
                Text("Battery or fridge missing? Switch off Cabin after enabling Watch tonight. The phone will take over when Cabin goes offline.", fontSize = 12.sp, color = BleWarnAmber)
            }

            CampInsightsCard(night = night)

            if (savedDevices.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                savedDevices.forEach { dev ->
                    val direct = liveReadings[dev.address.uppercase()]
                    val remote = cabinReadings.find { it.address.equals(dev.address, true) }
                    val reading = if (cabinConnected && remote?.isFreshReading() == true) remote else direct ?: remote
                    val fresh = reading?.isFreshReading() == true
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(dev.name, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                            Text(
                                if (fresh) reading.detail.orEmpty() else "${dev.kind.label} · no recent reading",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            (night?.devices?.get(dev.address.uppercase())?.problem ?: reading?.warning?.takeIf { fresh })?.let { warn ->
                                Text(warn, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.error)
                            }
                            if (dev.kind == BleCampKind.WATER && fresh) WaterDaysText(reading.litresLeft)
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                if (fresh) reading.headline ?: "--" else "Unknown",
                                fontSize = 20.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (!fresh) MaterialTheme.colorScheme.onSurfaceVariant else if (reading.warning != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                            )
                            TextButton(onClick = { onDeleteDevice(dev.address) }) {
                                Text("×", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            } else if (savedDevices.isEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    "Tip: Download your Camp backup from Cabin once to auto-import all BLE devices, or scan below.",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = {
                    if (!hasBlePermissions) {
                        onRequestPermissions()
                    } else {
                        showAddDialog = true
                        onStartScan()
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(if (savedDevices.isEmpty()) "Scan & Add BLE Camp Device" else "Add / Manage BLE Devices (${savedDevices.size})")
            }
        }
    }

    if (showAddDialog) {
        AlertDialog(
            onDismissRequest = {
                onStopScan()
                showAddDialog = false
            },
            title = { Text(if (scanning) "Scanning Nearby Camp BLE…" else "Nearby BLE Camp Devices") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (discoveredCandidates.isEmpty()) {
                        Text(
                            if (scanning) {
                                "Listening for JK BMS batteries, WT-0001 fridges, and BTHome v2 sensors (press BOOT on ESP32 to broadcast now)…"
                            } else {
                                "No new devices found. Close vendor battery/fridge apps first so they advertise."
                            },
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        discoveredCandidates.take(8).forEach { cand ->
                            Column(
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(MaterialTheme.colorScheme.surfaceVariant)
                                        .clickable {
                                            onStopScan()
                                            editingCandidate = cand
                                        }.padding(10.dp),
                            ) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(cand.name, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                    Text(cand.previewHeadline ?: "${cand.rssi} dBm", fontSize = 12.sp, color = BleOkGreen)
                                }
                                Text(
                                    "${cand.detectedKind?.label ?: "Tap to choose type"} · ${cand.address}",
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                if (!scanning) {
                    TextButton(onClick = onStartScan) { Text("Scan Again") }
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        onStopScan()
                        showAddDialog = false
                    },
                ) { Text("Close") }
            },
        )
    }

    editingCandidate?.let { cand ->
        var customName by remember(cand.address) { mutableStateOf(cand.name) }
        var chosenKind by remember(cand.address) { mutableStateOf(cand.detectedKind ?: BleCampKind.BATTERY) }
        var tankOrAh by remember(cand.address, chosenKind) {
            mutableStateOf(if (chosenKind == BleCampKind.WATER) "40" else "120")
        }
        AlertDialog(
            onDismissRequest = { editingCandidate = null },
            title = { Text("Save Camp BLE Device") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = customName,
                        onValueChange = { customName = it },
                        label = { Text("Display name (e.g. 24V A/C Battery)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text("Device protocol:", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        BleCampKind.entries.forEach { kind ->
                            val selected = chosenKind == kind
                            Text(
                                text = kind.label,
                                fontSize = 12.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                color = if (selected) Color.White else MaterialTheme.colorScheme.onSurface,
                                modifier =
                                    Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant)
                                        .clickable { chosenKind = kind }
                                        .padding(horizontal = 10.dp, vertical = 6.dp),
                            )
                        }
                    }
                    if (chosenKind == BleCampKind.WATER || chosenKind == BleCampKind.METERED_BATTERY) {
                        OutlinedTextField(
                            value = tankOrAh,
                            onValueChange = { tankOrAh = it.filter(Char::isDigit) },
                            label = { Text(if (chosenKind == BleCampKind.WATER) "Tank size (Litres)" else "Battery capacity (Ah)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val sizeNum = tankOrAh.toIntOrNull() ?: 40
                        onSaveDevice(
                            SavedBleDevice(
                                address = cand.address.uppercase(),
                                name = customName.trim().ifEmpty { chosenKind.label },
                                kind = chosenKind,
                                litres = if (chosenKind == BleCampKind.WATER) sizeNum.coerceIn(5, 500) else 40,
                                ampHours = if (chosenKind == BleCampKind.METERED_BATTERY) sizeNum.coerceIn(10, 1000) else 120,
                            ),
                        )
                        editingCandidate = null
                        showAddDialog = false
                    },
                ) { Text("Save Device") }
            },
            dismissButton = {
                TextButton(onClick = { editingCandidate = null }) { Text("Cancel") }
            },
        )
    }
}
