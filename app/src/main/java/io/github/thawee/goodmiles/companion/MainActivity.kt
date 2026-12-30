package io.github.thawee.goodmiles.companion

import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.roundToInt
import kotlin.math.sqrt

private val CompanionColors =
    darkColorScheme(
        primary = Color(0xFF3B82F6),
        secondary = Color(0xFF14B8A6),
        background = Color(0xFF0B1220),
        surface = Color(0xFF141E33),
        surfaceVariant = Color(0xFF1D2B47),
        onBackground = Color(0xFFEEF3FB),
        onSurface = Color(0xFFEEF3FB),
        onSurfaceVariant = Color(0xFF9EB0C9),
        error = Color(0xFFEF4444),
    )

class MainActivity : ComponentActivity() {
    private val incomingShare = mutableStateOf<QueuedTripItem?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleIncoming(intent)
        setContent {
            MaterialTheme(colorScheme = CompanionColors) {
                CompanionApp(
                    sharedItem = incomingShare.value,
                    onConsumeShare = { incomingShare.value = null },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncoming(intent)
    }

    private fun handleIncoming(intent: Intent?) {
        if (intent == null) return
        val item =
            when (intent.action) {
                Intent.ACTION_SEND -> {
                    val text = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim().orEmpty()
                    val url = Regex("https://\\S+").find(text)?.value
                    val label = intent.getStringExtra(Intent.EXTRA_SUBJECT)?.trim()?.ifBlank { null }
                        ?: text.replace(url.orEmpty(), "").trim().ifBlank { "Shared camp link" }
                    url?.let { QueuedTripItem(System.currentTimeMillis(), label, url = it) }
                }
                Intent.ACTION_VIEW -> {
                    val data = intent.data
                    if (data?.scheme == "geo") {
                        val coords = data.schemeSpecificPart.substringBefore('?').split(',')
                        val lat = coords.getOrNull(0)?.toDoubleOrNull()
                        val lon = coords.getOrNull(1)?.toDoubleOrNull()
                        if (lat != null && lon != null) {
                            QueuedTripItem(System.currentTimeMillis(), "Shared map pin", latitude = lat, longitude = lon)
                        } else {
                            null
                        }
                    } else {
                        null
                    }
                }
                else -> null
            }
        if (item != null) incomingShare.value = item
    }
}

private enum class Tab(val label: String) {
    CABIN("Cabin"),
    LEVELER("Leveler"),
    TRIP("Trip & Sync"),
    VAN("Van & DTC"),
}

@Composable
private fun CompanionApp(
    sharedItem: QueuedTripItem?,
    onConsumeShare: () -> Unit,
) {
    val context = LocalContext.current
    val store = remember(context) { CompanionStore(context) }
    val notifier = remember(context) { AlertNotifier(context) }
    val scope = rememberCoroutineScope()

    var tab by remember { mutableStateOf(Tab.CABIN) }
    var urlInput by remember { mutableStateOf(store.cabinUrl) }
    var status by remember { mutableStateOf<CabinStatus?>(null) }
    var connected by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var queue by remember { mutableStateOf(store.loadQueue()) }
    var goodmilesSummary by remember {
        mutableStateOf(store.loadGoodmilesBackup()?.let { runCatching { GoodmilesBackupParser.parse(it) }.getOrNull() })
    }
    var hasCampBackup by remember { mutableStateOf(store.loadCampBackup() != null) }
    var lastParked by remember { mutableStateOf(store.loadParked()) }

    val discovered by remember(context) { discoverCabinFlow(context) }.collectAsStateWithLifecycle(emptyList())

    LaunchedEffect(sharedItem) {
        if (sharedItem != null) {
            queue = queue + sharedItem
            store.saveQueue(queue)
            message = "Queued \"${sharedItem.name}\" for van sync"
            tab = Tab.TRIP
            onConsumeShare()
        }
    }

    LaunchedEffect(discovered) {
        if (urlInput.isBlank() && discovered.isNotEmpty()) {
            urlInput = discovered.first().url
            store.cabinUrl = urlInput
        }
    }

    LaunchedEffect(urlInput) {
        val base = CabinRemoteClient.normalizeBaseUrl(urlInput)
        if (base == null) {
            connected = false
            return@LaunchedEffect
        }
        while (true) {
            val fetched = withContext(Dispatchers.IO) { runCatching { CabinRemoteClient.fetchStatus(base) }.getOrNull() }
            if (fetched != null) {
                status = fetched
                connected = true
                notifier.onDevicesUpdated(fetched.devices)
                fetched.parked?.let { p ->
                    if (lastParked != p) {
                        lastParked = p
                        store.saveParked(p)
                    }
                }
            } else {
                connected = false
            }
            delay(if (tab == Tab.LEVELER) 400L else 1500L)
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                Tab.entries.forEach { t ->
                    NavigationBarItem(
                        selected = tab == t,
                        onClick = { tab = t },
                        icon = { Text(t.label.take(2).uppercase(), fontWeight = FontWeight.Bold) },
                        label = { Text(t.label, maxLines = 1) },
                    )
                }
            }
        },
    ) { padding ->
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .padding(horizontal = 16.dp, vertical = 12.dp)
                    .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Goodmiles Companion", fontSize = 24.sp, fontWeight = FontWeight.ExtraBold)
            if (message.isNotBlank()) {
                Text(message, color = MaterialTheme.colorScheme.secondary, fontSize = 14.sp)
            }
            when (tab) {
                Tab.CABIN ->
                    CabinTab(
                        urlInput = urlInput,
                        onUrlChange = {
                            urlInput = it
                            store.cabinUrl = it
                        },
                        discovered = discovered,
                        connected = connected,
                        status = status,
                        parked = status?.parked ?: lastParked,
                        onToggleChecklist = { item ->
                            scope.launch {
                                val res = withContext(Dispatchers.IO) { runCatching { CabinRemoteClient.toggleChecklist(urlInput, item) }.getOrNull() }
                                if (res?.ok == true) {
                                    status = withContext(Dispatchers.IO) { runCatching { CabinRemoteClient.fetchStatus(urlInput) }.getOrNull() } ?: status
                                }
                            }
                        },
                    )
                Tab.LEVELER -> LevelerTab(remoteLevel = status?.level, connected = connected)
                Tab.TRIP ->
                    TripSyncTab(
                        connected = connected,
                        urlInput = urlInput,
                        queue = queue,
                        hasCampBackup = hasCampBackup,
                        onAddQueue = { item ->
                            queue = queue + item
                            store.saveQueue(queue)
                        },
                        onRemoveQueue = { id ->
                            queue = queue.filterNot { it.id == id }
                            store.saveQueue(queue)
                        },
                        onSyncQueue = {
                            scope.launch {
                                val remaining = mutableListOf<QueuedTripItem>()
                                var sent = 0
                                for (item in queue) {
                                    val res =
                                        withContext(Dispatchers.IO) {
                                            runCatching {
                                                when {
                                                    item.url != null -> CabinRemoteClient.sendLink(urlInput, item.name, item.url)
                                                    item.latitude != null && item.longitude != null ->
                                                        CabinRemoteClient.sendSpot(urlInput, item.name, item.latitude, item.longitude)
                                                    else -> RemoteResult(false, "Invalid item")
                                                }
                                            }.getOrNull()
                                        }
                                    if (res?.ok == true) sent++ else remaining.add(item)
                                }
                                queue = remaining
                                store.saveQueue(queue)
                                message = "Synced $sent item(s) to Goodmiles Cabin"
                            }
                        },
                        onPullBackup = {
                            scope.launch {
                                val json = withContext(Dispatchers.IO) { runCatching { CabinRemoteClient.fetchBackup(urlInput) }.getOrNull() }
                                if (json != null) {
                                    store.saveCampBackup(json)
                                    hasCampBackup = true
                                    message = "Saved latest Camp backup on phone"
                                } else {
                                    message = "Could not download Camp backup"
                                }
                            }
                        },
                        onUploadPlaces = { bytes ->
                            scope.launch {
                                val res = withContext(Dispatchers.IO) { runCatching { CabinRemoteClient.uploadPlaces(urlInput, bytes) }.getOrNull() }
                                message = res?.message ?: "Upload failed"
                            }
                        },
                    )
                Tab.VAN ->
                    VanDtcTab(
                        summary = goodmilesSummary,
                        onImportGoodmilesBackup = { text ->
                            val parsed = runCatching { GoodmilesBackupParser.parse(text) }.getOrNull()
                            if (parsed != null) {
                                store.saveGoodmilesBackup(text)
                                goodmilesSummary = parsed
                                message = "Loaded Goodmiles backup for ${parsed.name}"
                            } else {
                                message = "Could not read Goodmiles backup JSON"
                            }
                        },
                    )
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun CabinTab(
    urlInput: String,
    onUrlChange: (String) -> Unit,
    discovered: List<DiscoveredCabin>,
    connected: Boolean,
    status: CabinStatus?,
    parked: ParkedRemote?,
    onToggleChecklist: (String) -> Unit,
) {
    val context = LocalContext.current
    SectionCard("Connection") {
        Text(
            if (connected) "Connected to ${status?.app} ${status?.version}" else "Offline — open Phone Remote in Goodmiles Cabin on the same Wi-Fi/hotspot",
            color = if (connected) Color(0xFF22C55E) else MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 14.sp,
        )
        if (discovered.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            discovered.forEach { van ->
                Button(
                    onClick = { onUrlChange(van.url) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Connect to ${van.name} (auto-discovered)")
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = urlInput,
            onValueChange = onUrlChange,
            label = { Text("Cabin Remote URL (from QR code)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
    }

    status?.goodmiles?.let { gm ->
        SectionCard(gm.carName ?: "Goodmiles OBD") {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                MetricBox("Connection", gm.connection.replaceFirstChar { it.uppercase() })
                gm.coolantC?.let { MetricBox("Coolant", "$it °C") }
                gm.rpm?.let { MetricBox("RPM", "%,d".format(it)) }
                gm.batteryV?.let { MetricBox("Battery", "${"%.1f".format(it)}V") }
            }
            if (gm.boostKpa != null || gm.rangeKm != null || gm.atfC != null) {
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    gm.boostKpa?.let { MetricBox("Boost", "$it kPa") }
                    gm.rangeKm?.let { MetricBox("Est. range", "~%,d km".format(it)) }
                    gm.atfC?.let { MetricBox("ATF", "$it °C") }
                }
            }
            gm.nextService?.let { svc ->
                Spacer(Modifier.height(6.dp))
                Text(
                    "Service: $svc",
                    fontSize = 13.sp,
                    color = if (gm.nextServiceOverdue) Color(0xFFF59E0B) else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            gm.expiringPaper?.let { paper ->
                Spacer(Modifier.height(4.dp))
                Text("Paper: $paper", fontSize = 13.sp, color = Color(0xFFF59E0B), fontWeight = FontWeight.SemiBold)
            }
            if (gm.dtcCodes.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                Text(
                    "Active DTCs: ${gm.dtcCodes.joinToString(", ")}",
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.error,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }

    parked?.let { pin ->
        SectionCard("Where I Parked (Saved on Phone)") {
            Text(
                pin.label ?: "${"%.5f".format(pin.latitude)}, ${"%.5f".format(pin.longitude)}",
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                "Synced from Goodmiles Cabin — works offline even after walking away from van Wi-Fi.",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = {
                    val uri = Uri.parse("geo:${pin.latitude},${pin.longitude}?q=${pin.latitude},${pin.longitude}(Parked+Van)")
                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, uri)) }
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Walk Back to Van (Open in Maps)")
            }
        }
    }

    status?.tonight?.let { t ->
        SectionCard("Tonight · ${t.spotName}") {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                MetricBox("Lowest", "${t.lowC.roundToInt()}°C")
                MetricBox("Rain", if (t.rainMm > 0) "${"%.1f".format(t.rainMm)} mm" else "Dry")
                t.sunrise?.let { MetricBox("Sunrise", it) }
                t.pm25UgM3?.let { pm ->
                    MetricBox("PM2.5", "${pm.roundToInt()} µg/m³", warn = pm > 35.0)
                }
            }
        }
    }

    if (status != null && status.devices.isNotEmpty()) {
        SectionCard("Camp Devices") {
            status.devices.forEach { dev ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(dev.name, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                        val sub =
                            listOfNotNull(
                                dev.detail,
                                dev.sunriseChargePercent?.let { "~$it% at sunrise" },
                            ).joinToString(" · ")
                        if (sub.isNotBlank()) Text(sub, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
                        dev.warning?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp, fontWeight = FontWeight.SemiBold) }
                    }
                    Text(
                        dev.headline ?: "--",
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (dev.warning != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }
    }

    if (status != null && status.checklist.isNotEmpty()) {
        SectionCard("Before Leaving") {
            status.checklist.forEach { item ->
                Row(
                    modifier = Modifier.fillMaxWidth().clickable { onToggleChecklist(item.item) }.padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = item.ticked, onCheckedChange = { onToggleChecklist(item.item) })
                    Text(item.item, fontSize = 16.sp)
                }
            }
        }
    }
}

@Composable
private fun LevelerTab(
    remoteLevel: LevelRemote?,
    connected: Boolean,
) {
    val context = LocalContext.current
    var localPitch by remember { mutableDoubleStateOf(0.0) }
    var localRoll by remember { mutableDoubleStateOf(0.0) }
    var zeroPitch by remember { mutableDoubleStateOf(0.0) }
    var zeroRoll by remember { mutableDoubleStateOf(0.0) }
    var hasLocal by remember { mutableStateOf(false) }

    DisposableEffect(context, connected) {
        if (connected && remoteLevel != null) return@DisposableEffect onDispose {}
        val sm = context.getSystemService(SensorManager::class.java)
        val sensor = sm?.getDefaultSensor(Sensor.TYPE_GRAVITY) ?: sm?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        if (sm == null || sensor == null) return@DisposableEffect onDispose {}
        val listener =
            object : SensorEventListener {
                override fun onSensorChanged(e: SensorEvent) {
                    if (e.values.size < 3) return
                    val x = e.values[0].toDouble()
                    val y = e.values[1].toDouble()
                    val z = e.values[2].toDouble()
                    val p = Math.toDegrees(atan2(y, sqrt(x * x + z * z)))
                    val r = Math.toDegrees(atan2(x, sqrt(y * y + z * z)))
                    localPitch = if (!hasLocal) p else localPitch * 0.8 + p * 0.2
                    localRoll = if (!hasLocal) r else localRoll * 0.8 + r * 0.2
                    hasLocal = true
                }

                override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
            }
        sm.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI)
        onDispose { sm.unregisterListener(listener) }
    }

    val vanLevel = if (connected) remoteLevel else null
    val usingVan = vanLevel != null
    val pitch = vanLevel?.pitchDeg ?: (localPitch - zeroPitch)
    val roll = vanLevel?.rollDeg ?: (localRoll - zeroRoll)
    val isLevel = vanLevel?.isLevel ?: (abs(pitch) <= 1.5 && abs(roll) <= 1.5)

    SectionCard(if (usingVan) "Live Van Leveler (from Head Unit)" else "Phone Tilt Sensor (Local Fallback)") {
        Text(
            if (usingVan) "Stand outside placing leveling blocks while watching your head unit's live pitch and roll."
            else "Connect to Goodmiles Cabin to stream the van's calibrated leveler, or lay your phone flat on a counter.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 14.sp,
        )
        Spacer(Modifier.height(16.dp))
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(220.dp)) {
                val r = size.minDimension / 2f - 8f
                val c = Offset(size.width / 2f, size.height / 2f)
                drawCircle(Color(0xFF31466D), radius = r, center = c, style = Stroke(4f))
                drawCircle(Color(0xFF31466D), radius = r * 0.22f, center = c, style = Stroke(3f))
                drawLine(Color(0xFF243454), Offset(c.x - r, c.y), Offset(c.x + r, c.y), 2f)
                drawLine(Color(0xFF243454), Offset(c.x, c.y - r), Offset(c.x, c.y + r), 2f)
                val dx = (roll / 10.0).coerceIn(-1.0, 1.0).toFloat() * (r - 22f)
                val dy = (pitch / 10.0).coerceIn(-1.0, 1.0).toFloat() * (r - 22f)
                drawCircle(
                    color = if (isLevel) Color(0xFF22C55E) else Color(0xFFF59E0B),
                    radius = 20f,
                    center = Offset(c.x + dx, c.y + dy),
                )
            }
        }
        Spacer(Modifier.height(16.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            MetricBox("Pitch", "${"%.1f".format(pitch)}°")
            MetricBox("Roll", "${"%.1f".format(roll)}°")
            MetricBox("Status", if (isLevel) "Level" else "Adjust", warn = !isLevel)
        }
        if (!usingVan) {
            Spacer(Modifier.height(12.dp))
            OutlinedButton(
                onClick = {
                    zeroPitch = localPitch
                    zeroRoll = localRoll
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Set local zero")
            }
        }
    }
}

@Composable
private fun TripSyncTab(
    connected: Boolean,
    urlInput: String,
    queue: List<QueuedTripItem>,
    hasCampBackup: Boolean,
    onAddQueue: (QueuedTripItem) -> Unit,
    onRemoveQueue: (Long) -> Unit,
    onSyncQueue: () -> Unit,
    onPullBackup: () -> Unit,
    onUploadPlaces: (ByteArray) -> Unit,
) {
    val context = LocalContext.current
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }

    val pickGpx =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri == null) return@rememberLauncherForActivityResult
            val bytes = runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()
            if (bytes != null) onUploadPlaces(bytes)
        }

    SectionCard("Plan Camp Spots & Links (Couch Queue)") {
        Text("Add links here or Share any Google Maps pin to Goodmiles Companion, then push to your van in one tap.", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp)
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Spot or map name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(6.dp))
        OutlinedTextField(value = url, onValueChange = { url = it }, label = { Text("https:// link (Google Maps / My Maps)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(8.dp))
        Button(
            onClick = {
                if (url.trim().startsWith("https://")) {
                    onAddQueue(QueuedTripItem(System.currentTimeMillis(), name.trim().ifBlank { "Camp link" }, url = url.trim()))
                    name = ""
                    url = ""
                }
            },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("Add to queue")
        }
        if (queue.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            queue.forEach { item ->
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(item.name, fontWeight = FontWeight.SemiBold)
                        Text(item.url ?: "${item.latitude}, ${item.longitude}", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                    }
                    OutlinedButton(onClick = { onRemoveQueue(item.id) }) { Text("Remove") }
                }
            }
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = onSyncQueue,
                enabled = connected && urlInput.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Push ${queue.size} item(s) to Van")
            }
        }
    }

    SectionCard("GPX / KML & Camp Backup Sync") {
        Button(
            onClick = { pickGpx.launch(arrayOf("*/*")) },
            enabled = connected,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("Upload GPX / KML file to Van")
        }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(
            onClick = onPullBackup,
            enabled = connected,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(if (hasCampBackup) "Refresh Camp backup copy on phone" else "Download Camp backup to phone")
        }
        if (hasCampBackup) {
            Spacer(Modifier.height(6.dp))
            Text("An off-unit copy of your Camp backup is saved on this phone.", color = Color(0xFF22C55E), fontSize = 13.sp)
        }
    }
}

@Composable
private fun VanDtcTab(
    summary: GoodmilesVehicleSummary?,
    onImportGoodmilesBackup: (String) -> Unit,
) {
    val context = LocalContext.current
    var query by remember { mutableStateOf("") }
    var shownCount by remember { mutableIntStateOf(6) }
    val results = remember(query) { DtcLookup.search(query) }

    val pickGoodmiles =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri == null) return@rememberLauncherForActivityResult
            val text = runCatching { context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } }.getOrNull()
            if (text != null) onImportGoodmilesBackup(text)
        }

    SectionCard("Goodmiles Van & Service Mirror") {
        if (summary == null) {
            Text("Import a Goodmiles Maintenance backup JSON file to inspect fuel economy, tank range, and service intervals on your phone.", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp)
        } else {
            Text(summary.name, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                summary.odometerKm?.let { MetricBox("Odometer", "%,d km".format(it)) }
                summary.avgKmPerLitre?.let { MetricBox("Economy", "${"%.1f".format(it)} km/L") }
                summary.estimatedRangeKm?.let { MetricBox("Est. range", "~%,d km".format(it)) }
            }
            if (summary.services.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                Text("Upcoming service", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                summary.services.take(5).forEach { svc ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(svc.name, fontSize = 14.sp)
                        val left = svc.kmLeft?.let { if (it <= 0) "Due now" else "%,d km left".format(it) } ?: "Set schedule"
                        Text(left, fontSize = 14.sp, color = if ((svc.kmLeft ?: 1) <= 1000) Color(0xFFF59E0B) else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            if (summary.papers.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                Text("Vehicle papers & expiry", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                summary.papers.forEach { paper ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column(Modifier.weight(1f)) {
                            Text(paper.title, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            val meta = listOfNotNull(paper.reference, paper.note).joinToString(" · ")
                            if (meta.isNotBlank()) Text(meta, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        val statusText =
                            when {
                                paper.daysLeft == null -> paper.expiryDate ?: "No date"
                                paper.daysLeft < 0 -> "Expired ${-paper.daysLeft}d ago"
                                paper.daysLeft == 0L -> "Expires today"
                                else -> "${paper.daysLeft}d left"
                            }
                        val color =
                            when {
                                paper.isExpired -> MaterialTheme.colorScheme.error
                                paper.isExpiringSoon -> Color(0xFFF59E0B)
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        Text(statusText, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = color)
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(onClick = { pickGoodmiles.launch(arrayOf("application/json", "*/*")) }, modifier = Modifier.fillMaxWidth()) {
            Text(if (summary == null) "Import Goodmiles backup JSON" else "Refresh Goodmiles backup JSON")
        }
    }

    SectionCard("Offline OBD2 & Diesel Fault Code Guide") {
        OutlinedTextField(
            value = query,
            onValueChange = {
                query = it
                shownCount = 10
            },
            label = { Text("Search code or symptom (e.g. P0299, P1186, turbo)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        results.take(shownCount).forEach { dtc ->
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = 5.dp)
                        .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(10.dp))
                        .padding(10.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(dtc.code, fontWeight = FontWeight.ExtraBold, color = if (dtc.urgent) Color(0xFFF59E0B) else MaterialTheme.colorScheme.primary)
                    Text(dtc.title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                }
                Text(dtc.advice, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (results.size > shownCount) {
            OutlinedButton(
                onClick = { shownCount += 15 },
                colors = ButtonDefaults.outlinedButtonColors(),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Show more (${results.size - shownCount} remaining)")
            }
        }
    }
}

@Composable
private fun SectionCard(
    title: String,
    content: @Composable () -> Unit,
) = Card(
    modifier = Modifier.fillMaxWidth(),
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    shape = RoundedCornerShape(16.dp),
) {
    Column(Modifier.padding(16.dp)) {
        Text(title.uppercase(), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(8.dp))
        content()
    }
}

@Composable
private fun MetricBox(
    label: String,
    value: String,
    warn: Boolean = false,
) = Column {
    Text(value, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = if (warn) Color(0xFFF59E0B) else MaterialTheme.colorScheme.onSurface)
    Text(label, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
