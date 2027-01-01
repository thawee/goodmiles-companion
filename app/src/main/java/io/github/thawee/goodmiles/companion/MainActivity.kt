package io.github.thawee.goodmiles.companion

import android.Manifest
import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.ViewTreeObserver
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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

private val OkGreen = Color(0xFF0D9488)
private val WarnAmber = Color(0xFFF59E0B)

class MainActivity : ComponentActivity() {
    private val incomingShare = mutableStateOf<QueuedTripItem?>(null)
    private val incomingCabinUrl = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        handleIncoming(intent)
        setContent {
            MaterialTheme(colorScheme = CompanionColors) {
                CompanionApp(
                    sharedItem = incomingShare.value,
                    sharedCabinUrl = incomingCabinUrl.value,
                    onConsumeShare = { incomingShare.value = null },
                    onConsumeCabinUrl = { incomingCabinUrl.value = null },
                )
            }
        }
        val decor = window.decorView
        decor.viewTreeObserver.addOnDrawListener(object : ViewTreeObserver.OnDrawListener {
            private var drawn = false
            override fun onDraw() {
                if (drawn) return
                drawn = true
                decor.post {
                    PhoneDiagnostics.markFirstDraw()
                    if (decor.viewTreeObserver.isAlive) decor.viewTreeObserver.removeOnDrawListener(this)
                }
            }
        })
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncoming(intent)
    }

    private fun handleIncoming(intent: Intent?) {
        if (intent == null) return
        when (intent.action) {
            Intent.ACTION_SEND -> {
                val text = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim().orEmpty()
                // If user shared a local Cabin QR URL from their camera app, connect directly instead of queuing.
                val localCabin = CompanionHelpers.extractLocalCabinUrl(text)
                if (localCabin != null) {
                    incomingCabinUrl.value = localCabin
                    return
                }
                val url = Regex("https://\\S+").find(text)?.value
                val coords = TripPlanCodec.extractCoordinates(text)
                val label =
                    intent.getStringExtra(Intent.EXTRA_SUBJECT)?.trim()?.ifBlank { null }
                        ?: text.replace(url.orEmpty(), "").trim().ifBlank { "Shared trip stop" }
                if (url != null || coords != null) {
                    incomingShare.value =
                        QueuedTripItem(
                            id = System.currentTimeMillis(),
                            name = label,
                            url = url,
                            latitude = coords?.first,
                            longitude = coords?.second,
                        )
                }
            }
            Intent.ACTION_VIEW -> {
                val data = intent.data
                if (data?.scheme == "geo") {
                    val coords = data.schemeSpecificPart.substringBefore('?').split(',')
                    val lat = coords.getOrNull(0)?.toDoubleOrNull()
                    val lon = coords.getOrNull(1)?.toDoubleOrNull()
                    if (lat != null && lon != null) {
                        incomingShare.value = QueuedTripItem(System.currentTimeMillis(), "Shared map pin", latitude = lat, longitude = lon)
                    }
                }
            }
        }
    }
}

private enum class Tab(val label: String) {
    CABIN("Cabin"),
    LEVELER("Leveler"),
    TRIP("Trip"),
    VAN("Van & DTC"),
}

@Composable
private fun CompanionApp(
    sharedItem: QueuedTripItem?,
    sharedCabinUrl: String?,
    onConsumeShare: () -> Unit,
    onConsumeCabinUrl: () -> Unit,
) {
    val context = LocalContext.current
    val store = remember(context) { CompanionStore(context) }
    val campWatch = remember(context) { CampWatch.get(context) }
    val bleMonitor = campWatch.monitor
    var bluetoothAvailable by remember { mutableStateOf(bleMonitor.bluetoothOn()) }
    DisposableEffect(context, bleMonitor) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                bluetoothAvailable = bleMonitor.bluetoothOn()
            }
        }
        context.registerReceiver(receiver, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED))
        onDispose { context.unregisterReceiver(receiver) }
    }
    val night by campWatch.night.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    DisposableEffect(campWatch) {
        // Resumes a night that a phone restart or a force stop cut short.
        if (store.nightWatchOn && campWatch.night.value == null) NightWatchService.start(context)
        onDispose { campWatch.onScreenClosed() }
    }

    val failedWrites by store.failedWrites.collectAsStateWithLifecycle()
    val documentRecoveries by store.recoveries.collectAsStateWithLifecycle()

    fun toast(msg: String) {
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(if (store.failedWrites.value.isEmpty()) msg else "Could not save on this phone. Keep the app open and retry below.")
        }
    }

    var tab by remember { mutableStateOf(Tab.CABIN) }
    var urlInput by remember { mutableStateOf(store.cabinUrl) }
    var recentUrls by remember { mutableStateOf(store.loadRecentUrls()) }
    var status by remember { mutableStateOf(store.loadLastStatus()) }
    var lastCabinContactMs by remember { mutableStateOf(store.lastCabinContactMs()) }
    var statusClockMs by remember { mutableStateOf(System.currentTimeMillis()) }
    var showPhoneStatus by remember { mutableStateOf(false) }
    var pilotSnapshot by remember { mutableStateOf<PhonePilotSnapshot?>(null) }
    LaunchedEffect(showPhoneStatus) {
        if (showPhoneStatus) pilotSnapshot = withContext(Dispatchers.IO) { PhoneDiagnostics.snapshot(context) }
        else pilotSnapshot = null
    }
    var connected by remember { mutableStateOf(false) }
    var queue by remember { mutableStateOf(store.loadQueue()) }
    var syncingQueue by remember { mutableStateOf(false) }
    var tripPlan by remember { mutableStateOf(store.loadTripPlan()) }
    var tripDirty by remember { mutableStateOf(store.tripPlanDirty) }
    var goodmilesSummary by remember {
        mutableStateOf(store.loadGoodmilesBackup()?.let { runCatching { GoodmilesBackupParser.parse(it) }.getOrNull() })
    }
    var hasCampBackup by remember { mutableStateOf(store.loadCampBackup() != null) }
    var lastParked by remember { mutableStateOf(store.loadParked()) }
    var dtcQuery by remember { mutableStateOf("") }
    var showQrScanner by remember { mutableStateOf(false) }
    var showConnectionEditor by remember { mutableStateOf(false) }
    var pollTrigger by remember { mutableIntStateOf(0) }
    var syncingGoodmiles by remember { mutableStateOf(false) }
    val dashboardScroll = rememberScrollState()
    var availableUpdate by remember { mutableStateOf<CompanionUpdateManifest?>(null) }
    var updateStatus by remember { mutableStateOf("v${BuildConfig.VERSION_NAME} (installed)") }
    var updateChecking by remember { mutableStateOf(false) }
    var updateDownloading by remember { mutableStateOf(false) }
    var updateProgress by remember { mutableStateOf(0f) }
    var downloadedApk by remember { mutableStateOf<java.io.File?>(null) }

    // Standalone features: Direct BLE camp watch, 2-way Van & Expense logger, Trip diesel/weather, Packing & Diary
    var bleWatchEnabled by remember { mutableStateOf(store.bleWatchEnabled) }
    var savedBleDevices by remember {
        mutableStateOf(
            store.loadBleDevices().ifEmpty {
                store.loadCampBackup()?.let(DirectBleProtocols::importDevicesFromCampBackup).orEmpty()
            },
        )
    }
    var hasBlePermissions by remember { mutableStateOf(bleMonitor.hasBlePermissions()) }
    val liveBleReadings by bleMonitor.liveReadings.collectAsStateWithLifecycle()
    val discoveredBle by bleMonitor.discovered.collectAsStateWithLifecycle()
    val scanningBle by bleMonitor.scanningForNew.collectAsStateWithLifecycle()

    var vanLogbook by remember { mutableStateOf(store.loadVanLogbook()) }
    var pushingVanEntries by remember { mutableStateOf(false) }
    var dieselPriceThb by remember { mutableDoubleStateOf(store.dieselPriceThb) }
    var stopForecasts by remember { mutableStateOf<Map<Long, StopForecast>>(emptyMap()) }
    var loadingForecasts by remember { mutableStateOf(false) }
    var packingChecklist by remember { mutableStateOf(store.loadPackingChecklist()) }
    var campsiteDiary by remember { mutableStateOf(store.loadCampsiteDiary()) }
    var editingDiaryEntry by remember { mutableStateOf<CampsiteDiaryEntry?>(null) }

    val effectiveVehicleSummary = remember(goodmilesSummary, vanLogbook) {
        VanLoggerCodec.mergedVehicleSummary(goodmilesSummary, vanLogbook)
    }

    fun mergeImportedBleDevices(incoming: List<SavedBleDevice>) {
        if (incoming.isEmpty()) return
        val existingByAddr = savedBleDevices.associateBy { it.address.uppercase() }.toMutableMap()
        var changed = false
        for (dev in incoming) {
            val key = dev.address.uppercase()
            val old = existingByAddr[key]
            // Older Cabin releases labelled broadcast shunts as single-link JK batteries.
            if (old == null) {
                existingByAddr[key] = dev
                changed = true
            } else if (old.kind == BleCampKind.BATTERY && dev.kind == BleCampKind.METERED_BATTERY) {
                existingByAddr[key] = old.copy(kind = dev.kind)
                changed = true
            }
        }
        if (changed) {
            savedBleDevices = existingByAddr.values.toList()
            store.saveBleDevices(savedBleDevices)
        }
    }

    fun pushPendingVanEntries(afterDone: (() -> Unit)? = null) {
        if (!connected || urlInput.isBlank() || pushingVanEntries) return
        if (vanLogbook.pendingSyncCount == 0) {
            afterDone?.invoke()
            return
        }
        pushingVanEntries = true
        scope.launch {
            val sent = vanLogbook
            val payload = VanLoggerCodec.encodePendingSyncPayload(sent)
            val res = withContext(Dispatchers.IO) { runCatching { CabinRemoteClient.pushGoodmilesEntries(urlInput, payload) }.getOrNull() }
            pushingVanEntries = false
            if (res?.ok == true) {
                val marked = VanLoggerCodec.applyReceipt(vanLogbook, sent, res.message)
                if (marked == null) {
                    toast("No item confirmation. Update Goodmiles and retry. Records remain queued.")
                } else {
                    val confirmed = vanLogbook.pendingSyncCount - marked.pendingSyncCount
                    vanLogbook = marked
                    store.saveVanLogbook(marked)
                    toast("$confirmed confirmed · ${marked.pendingSyncCount} still queued")
                }
            } else {
                toast(res?.message ?: "Could not push records — update Goodmiles & Cabin on the head unit")
            }
            afterDone?.invoke()
        }
    }

    fun triggerUpdateCheck(manual: Boolean) {
        if (updateChecking || updateDownloading) return
        updateChecking = true
        if (manual) updateStatus = "Checking GitHub Releases…"
        scope.launch {
            val result = withContext(Dispatchers.IO) { AppUpdater.checkForUpdate() }
            updateChecking = false
            when (result) {
                is UpdateCheckResult.Available -> {
                    availableUpdate = result.manifest
                    updateStatus = "Update ${result.manifest.tag} available (${result.manifest.size / (1024 * 1024)} MB)"
                    if (manual && tab == Tab.VAN) dashboardScroll.animateScrollTo(0)
                }
                UpdateCheckResult.UpToDate -> {
                    availableUpdate = null
                    updateStatus = "Up to date (v${BuildConfig.VERSION_NAME})"
                    if (manual) toast("You are already on the latest version (v${BuildConfig.VERSION_NAME})")
                }
                is UpdateCheckResult.Failed -> {
                    if (manual) {
                        updateStatus = "Check failed: ${result.reason}"
                        toast("Update check failed: ${result.reason}")
                    }
                }
            }
        }
    }

    fun startUpdateDownloadAndInstall(manifest: CompanionUpdateManifest) {
        val ready = downloadedApk
        if (ready != null && ready.exists()) {
            when (val res = AppUpdater.launchInstaller(context, ready)) {
                InstallLaunchResult.Launched -> toast("Installer opened for ${manifest.tag}")
                InstallLaunchResult.NeedsPermission -> toast("Allow 'Install unknown apps', then tap Install again")
                is InstallLaunchResult.Failed -> toast(res.reason)
            }
            return
        }
        if (updateDownloading) return
        updateDownloading = true
        updateProgress = 0f
        updateStatus = "Downloading ${manifest.tag}…"
        scope.launch {
            val file =
                withContext(Dispatchers.IO) {
                    runCatching {
                        AppUpdater.downloadAndVerify(context, manifest) { p ->
                            updateProgress = p
                        }
                    }
                }
            updateDownloading = false
            file.onSuccess { apk ->
                downloadedApk = apk
                updateStatus = "Verified SHA-256 · Ready to install ${manifest.tag}"
                when (val res = AppUpdater.launchInstaller(context, apk)) {
                    InstallLaunchResult.Launched -> toast("Installer opened for ${manifest.tag}")
                    InstallLaunchResult.NeedsPermission -> toast("Allow 'Install unknown apps', then tap Install again")
                    is InstallLaunchResult.Failed -> toast(res.reason)
                }
            }.onFailure { err ->
                updateStatus = "Download failed: ${err.message}"
                toast("Update failed: ${err.message}")
            }
        }
    }

    // Silent background check once on startup
    LaunchedEffect(Unit) {
        triggerUpdateCheck(manual = false)
    }

    var hasNotificationPermission by remember {
        mutableStateOf(
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    val notificationPermissionLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            hasNotificationPermission = granted
            toast(if (granted) "Cabin warning alerts enabled" else "Alerts remain off until enabled in Android Settings")
        }

    fun requestAlerts() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    val cameraPermissionLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) showQrScanner = true else toast("Camera permission needed to scan QR codes")
        }

    val blePermissionLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            hasBlePermissions = bleMonitor.hasBlePermissions()
            toast(if (hasBlePermissions) "Bluetooth access granted" else "Bluetooth permission is needed for direct BLE camp monitoring")
        }

    LaunchedEffect(bleWatchEnabled, connected, savedBleDevices, hasBlePermissions, bluetoothAvailable, night == null) {
        campWatch.syncFromScreen(
            enabled = bleWatchEnabled,
            cabinWifiConnected = connected,
            devices = savedBleDevices,
        )
    }

    fun applyCabinUrl(raw: String, feedback: String? = null) {
        val cleaned = CabinRemoteClient.normalizeBaseUrl(raw) ?: raw.trim()
        urlInput = cleaned
        store.cabinUrl = cleaned
        showConnectionEditor = false
        if (feedback != null) toast(feedback)
    }

    fun openQrScanner() {
        val granted =
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        if (granted) {
            showQrScanner = true
        } else {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    val discovered by remember(context) { discoverCabinFlow(context) }.collectAsStateWithLifecycle(emptyList())

    LaunchedEffect(sharedCabinUrl) {
        if (sharedCabinUrl != null) {
            applyCabinUrl(sharedCabinUrl, "Connecting to shared Cabin URL…")
            tab = Tab.CABIN
            onConsumeCabinUrl()
        }
    }

    // Serialize writes so a slow older request cannot replace a newer plan on Cabin.
    val tripWrites = remember { Mutex() }
    suspend fun pushCurrentPlan(sent: TripPlanModel, target: String): RemoteResult? =
        tripWrites.withLock {
            if (sent != tripPlan || target != urlInput) return@withLock null
            withContext(Dispatchers.IO) { runCatching { CabinRemoteClient.pushTripPlan(target, sent) }.getOrNull() }
        }

    fun updateTripPlan(
        next: TripPlanModel,
        pushIfConnected: Boolean = true,
        feedback: String? = null,
    ) {
        tripPlan = next
        store.saveTripPlan(next, dirty = true)
        tripDirty = true
        if (pushIfConnected && connected && urlInput.isNotBlank()) {
            val target = urlInput
            scope.launch {
                val res = pushCurrentPlan(next, target)
                if (tripPlan != next || target != urlInput) return@launch
                val dirty = res?.ok != true
                tripDirty = dirty
                store.tripPlanDirty = dirty
                if (feedback != null) {
                    toast(if (!dirty) "$feedback · Synced to Cabin" else "$feedback · Saved on phone")
                }
            }
        } else {
            if (feedback != null) toast(feedback)
        }
    }

    LaunchedEffect(sharedItem) {
        if (sharedItem != null) {
            val updated =
                tripPlan.addStop(
                    name = sharedItem.name,
                    coordsOrUrl = sharedItem.url,
                    explicitLat = sharedItem.latitude,
                    explicitLon = sharedItem.longitude,
                )
            updateTripPlan(updated, pushIfConnected = true, feedback = "Added \"${sharedItem.name}\" to Trip Plan")
            tab = Tab.TRIP
            onConsumeShare()
        }
    }

    // Auto-pick discovered van when URL is empty
    LaunchedEffect(discovered) {
        if (urlInput.isBlank() && discovered.isNotEmpty()) {
            applyCabinUrl(discovered.first().url, "Found ${discovered.first().name} on Wi-Fi")
        }
    }

    LaunchedEffect(urlInput, pollTrigger) {
        val base = CabinRemoteClient.normalizeBaseUrl(urlInput)
        if (base == null) {
            connected = false
            return@LaunchedEffect
        }
        PhoneDiagnostics.tracker.connecting(SystemClock.elapsedRealtime())
        while (true) {
            val health = PhoneDiagnostics.counts(vanLogbook.pendingSyncCount + queue.size + (if (tripDirty) 1 else 0), failedWrites.size)
            val started = SystemClock.elapsedRealtime()
            val fetched = withContext(Dispatchers.IO) { runCatching { CabinRemoteClient.fetchStatusWithRaw(base, health) }.getOrNull() }
            PhoneDiagnostics.tracker.statusResult(fetched != null, started, SystemClock.elapsedRealtime())
            statusClockMs = System.currentTimeMillis()
            if (fetched != null) {
                val (raw, parsed) = fetched
                status = parsed
                if (!connected) {
                    store.recordRecentUrl(base)
                    recentUrls = store.loadRecentUrls()
                }
                connected = true
                store.saveLastStatusJson(raw)
                lastCabinContactMs = statusClockMs
                campWatch.onCabinDevices(parsed.devices)
                mergeImportedBleDevices(
                    parsed.devices.mapNotNull { d ->
                        val addr = d.address.trim().uppercase().takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                        val kind = BleCampKind.fromWire(d.kind) ?: return@mapNotNull null
                        SavedBleDevice(address = addr, name = d.name.ifBlank { kind.label }, kind = kind)
                    },
                )
                parsed.parked?.let { p ->
                    if (lastParked != p) {
                        lastParked = p
                        store.saveParked(p)
                    }
                }
                parsed.trip?.let { remoteTrip ->
                    val merged = TripPlanCodec.mergeLiveCabinPlan(tripPlan, remoteTrip, tripDirty)
                    if (merged != tripPlan) {
                        tripPlan = merged
                        store.saveTripPlan(merged)
                    }
                }
            } else {
                connected = false
            }
            delay(if (tab == Tab.LEVELER) 400L else 1500L)
        }
    }

    val cabinDevices = if (connected) status?.devices.orEmpty() else emptyList()
    val directReadings = if (hasBlePermissions && bluetoothAvailable) liveBleReadings else emptyMap()
    val reportingDevices = (cabinDevices + directReadings.values)
        .filter(DeviceRemote::isFreshReading)
        .distinctBy { it.address.uppercase() }
    val expectedAddresses = (savedBleDevices.map { it.address } + cabinDevices.map { it.address }).map { it.uppercase() }.toSet()
    val reportingAddresses = reportingDevices.map { it.address.uppercase() }.toSet()
    val watchStatus = bluetoothWatchStatus(
        connected, bleWatchEnabled, hasBlePermissions, bluetoothAvailable,
        expectedAddresses.size, reportingDevices.isNotEmpty(), night != null,
        missingReadings = !reportingAddresses.containsAll(expectedAddresses),
    )
    val deviceWarnings = reportingDevices.count { it.warning != null }
    val liveVehicle = status?.goodmiles?.takeIf { connected }
    val activeWarningsCount = deviceWarnings +
        (if (!liveVehicle?.dtcCodes.isNullOrEmpty()) 1 else 0) +
        (if (liveVehicle?.breakDue == true) 1 else 0)

    val updatePanel: @Composable () -> Unit = {
        SectionCard("App Updates", badge = "v${BuildConfig.VERSION_NAME}") {
            Text(updateStatus, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (updateDownloading) {
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(progress = { updateProgress }, modifier = Modifier.fillMaxWidth())
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val release = availableUpdate
                if (release != null) {
                    Button(
                        onClick = { startUpdateDownloadAndInstall(release) },
                        enabled = !updateDownloading,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(
                            when {
                                updateDownloading -> "${(updateProgress * 100).roundToInt()}%"
                                downloadedApk != null -> "Install ${release.tag}"
                                else -> "Download ${release.tag}"
                            },
                        )
                    }
                } else {
                    Button(
                        onClick = { triggerUpdateCheck(manual = true) },
                        enabled = !updateChecking && !updateDownloading,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(if (updateChecking) "Checking…" else "Check for updates")
                    }
                }
                OutlinedButton(
                    onClick = {
                        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(AppUpdater.RELEASES_PAGE_URL))
                        runCatching { context.startActivity(intent) }
                    },
                ) {
                    Text("Releases")
                }
            }
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                Tab.entries.forEach { t ->
                    NavigationBarItem(
                        selected = tab == t,
                        onClick = { tab = t },
                        icon = {
                            val badgeCount =
                                when (t) {
                                    Tab.CABIN -> activeWarningsCount
                                    Tab.TRIP -> queue.size + (if (tripDirty) 1 else 0)
                                    Tab.VAN -> vanLogbook.pendingSyncCount
                                    else -> 0
                                }
                            BadgedBox(
                                badge = {
                                    if (badgeCount > 0) {
                                        Badge(
                                            containerColor = if (t == Tab.CABIN) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                                        ) {
                                            Text(badgeCount.toString(), fontSize = 10.sp)
                                        }
                                    }
                                },
                            ) {
                                when (t) {
                                    Tab.CABIN -> CabinTabIcon()
                                    Tab.LEVELER -> LevelerTabIcon()
                                    Tab.TRIP -> TripTabIcon()
                                    Tab.VAN -> VanTabIcon()
                                }
                            }
                        },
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
                    .padding(horizontal = 16.dp, vertical = 10.dp)
                    .verticalScroll(dashboardScroll),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Compact brand header with live status pill
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Goodmiles Companion", fontSize = 22.sp, fontWeight = FontWeight.ExtraBold)
                    val sub =
                        when {
                            connected -> listOfNotNull(
                                status?.mode?.let { "Cabin " + it.lowercase().replaceFirstChar(Char::uppercase) },
                                if (night != null) watchStatus.label else "Live Wi-Fi",
                                CompanionHelpers.shortHostLabel(urlInput),
                            ).joinToString(" · ")
                            night != null || (bleWatchEnabled && savedBleDevices.isNotEmpty()) -> watchStatus.label
                            status != null -> "Offline · Cached ${CompanionHelpers.relativeTimeLabel(status!!.timestampMs)}"
                            urlInput.isNotBlank() -> "Cabin offline"
                            else -> "Phone only"
                        }
                    Text(sub, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Row(
                    modifier =
                        Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(if (connected) OkGreen.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surfaceVariant)
                            .border(
                                1.dp,
                                if (connected) OkGreen.copy(alpha = 0.6f) else MaterialTheme.colorScheme.outlineVariant,
                                RoundedCornerShape(999.dp),
                            ).clickable {
                                tab = Tab.CABIN
                                showConnectionEditor = !showConnectionEditor
                            }.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(if (connected) OkGreen else MaterialTheme.colorScheme.onSurfaceVariant))
                    Text(
                        if (connected) "Connected" else if (urlInput.isBlank()) "Pair Cabin" else "Offline",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (connected) OkGreen else MaterialTheme.colorScheme.onSurface,
                    )
                }
            }

            if (failedWrites.isNotEmpty()) {
                SectionCard("Changes need saving") {
                    Text("Phone storage could not be updated. Keep the app open until saving succeeds.", color = WarnAmber, fontSize = 13.sp)
                    Text(countLabel(failedWrites.size, "document") + " waiting to save", fontSize = 12.sp)
                    OutlinedButton(onClick = {
                        scope.launch {
                            val saved = withContext(Dispatchers.IO) { store.retryFailedWrites() }
                            toast(if (saved) "Changes saved on this phone" else "Still unable to save. Free some phone storage and retry.")
                        }
                    }) { Text("Retry saving") }
                    if (documentRecoveries.isEmpty()) {
                        TextButton(onClick = { showPhoneStatus = true }) { Text("View app status") }
                    }
                }
            }

            if (documentRecoveries.isNotEmpty()) {
                SectionCard("Saved data needs attention") {
                    Text(
                        if (documentRecoveries.all { it.usedPrevious }) "A previous saved copy was opened. Recent edits may be missing."
                        else "Some saved data could not be read. This screen may be incomplete.",
                        color = WarnAmber, fontSize = 13.sp,
                    )
                    Text("Original files are kept on this phone. App status lists the affected documents.", fontSize = 12.sp)
                    TextButton(onClick = { showPhoneStatus = true }) { Text("View app status") }
                }
            }

            if (tab == Tab.CABIN && (urlInput.isNotBlank() || savedBleDevices.isNotEmpty() || vanLogbook.pendingSyncCount > 0 || tripDirty || queue.isNotEmpty())) {
                SectionCard("Today") {
                    if (urlInput.isNotBlank()) {
                        Text(cabinContactSummary(connected, status != null, lastCabinContactMs, statusClockMs), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    val sensorLine = if (reportingDevices.isEmpty()) {
                        if (expectedAddresses.isEmpty()) "No sensors configured" else watchStatus.label
                    } else {
                        "${reportingDevices.size} of ${expectedAddresses.size} sensors reporting"
                    }
                    val alerts = if (activeWarningsCount > 0) " · " + countLabel(activeWarningsCount, "active alert") else ""
                    val caution = activeWarningsCount > 0 || watchStatus.tone == StatusTone.CAUTION
                    Text(sensorLine + alerts, fontSize = 13.sp, color = if (caution) WarnAmber else MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(pendingSummary(vanLogbook.pendingSyncCount, queue.size, tripDirty), fontSize = 13.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { tab = Tab.VAN }) { Text("Log fuel") }
                        OutlinedButton(onClick = { tab = Tab.TRIP }) { Text("Open trip") }
                    }
                }
            }

            if (tab == Tab.CABIN && failedWrites.isEmpty() && documentRecoveries.isEmpty()) {
                TextButton(onClick = { showPhoneStatus = true }) { Text("App status") }
            }

            if (showPhoneStatus) {
                val report = phoneSupportSummary(
                    BuildConfig.VERSION_NAME, Build.VERSION.SDK_INT,
                    if (urlInput.isBlank()) "Cabin not paired" else cabinContactSummary(connected, status != null, lastCabinContactMs, statusClockMs),
                    if (expectedAddresses.isEmpty()) "No sensors configured" else watchStatus.label,
                    pendingSummary(vanLogbook.pendingSyncCount, queue.size, tripDirty),
                    failedWrites, documentRecoveries,
                ) + "\n\n" + (pilotSnapshot?.report() ?: "Measuring phone health…") +
                    "\nSync health: " + vanSyncStatus(connected, urlInput.isNotBlank(), vanLogbook.pendingSyncCount + queue.size + (if (tripDirty) 1 else 0), syncingQueue || syncingGoodmiles || pushingVanEntries).label +
                    "\nPending counts: ${vanLogbook.pendingSyncCount} records · ${queue.size} stops · ${if (tripDirty) 1 else 0} trip plan · ${failedWrites.size} save failures"
                AlertDialog(
                    onDismissRequest = { showPhoneStatus = false },
                    title = { Text("App status") },
                    text = { Text(report, modifier = Modifier.verticalScroll(rememberScrollState()), fontSize = 13.sp) },
                    confirmButton = {
                        Row {
                            TextButton(enabled = pilotSnapshot != null, onClick = {
                                context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_SUBJECT, "Goodmiles Companion health report")
                                    putExtra(Intent.EXTRA_TEXT, report)
                                }, "Share app status"))
                            }) { Text("Share report") }
                            TextButton(enabled = pilotSnapshot != null, onClick = {
                                context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Goodmiles app status", report))
                                toast("App status copied")
                            }) { Text("Copy status") }
                        }
                    },
                    dismissButton = { TextButton(onClick = { showPhoneStatus = false }) { Text("Done") } },
                )
            }

            if (tab == Tab.CABIN && urlInput.isBlank() && savedBleDevices.isEmpty()) {
                PhoneBackupPanel(allowExport = false, onFeedback = ::toast)
            }
            if (availableUpdate != null && (tab != Tab.CABIN || urlInput.isNotBlank())) updatePanel()

            when (tab) {
                Tab.CABIN ->
                    CabinTab(
                        urlInput = urlInput,
                        onUrlChange = { applyCabinUrl(it) },
                        onScanQr = ::openQrScanner,
                        onFeedback = ::toast,
                        discovered = discovered,
                        recentUrls = recentUrls,
                        connected = connected,
                        showEditor = !connected || showConnectionEditor,
                        onToggleEditor = { showConnectionEditor = !showConnectionEditor },
                        onRetryNow = {
                            pollTrigger++
                            toast("Retrying head-unit connection…")
                        },
                        status = status,
                        tripPlan = tripPlan,
                        onOpenTripTab = { tab = Tab.TRIP },
                        parked = status?.parked ?: lastParked,
                        hasNotificationPermission = hasNotificationPermission,
                        onRequestNotifications = ::requestAlerts,
                        onInspectDtc = { code ->
                            dtcQuery = code
                            tab = Tab.VAN
                        },
                        onToggleChecklist = { item ->
                            scope.launch {
                                val res = withContext(Dispatchers.IO) { runCatching { CabinRemoteClient.toggleChecklist(urlInput, item) }.getOrNull() }
                                if (res?.ok == true) {
                                    val refreshed = withContext(Dispatchers.IO) { runCatching { CabinRemoteClient.fetchStatusWithRaw(urlInput, PhoneDiagnostics.counts(vanLogbook.pendingSyncCount + queue.size + (if (tripDirty) 1 else 0), failedWrites.size)) }.getOrNull() }
                                    if (refreshed != null) {
                                        status = refreshed.second
                                        store.saveLastStatusJson(refreshed.first)
                                    }
                                } else {
                                    toast("Connect to Goodmiles Cabin to update checklist")
                                }
                            }
                        },
                        bleSection = {
                            DirectBleCampCard(
                                cabinReadings = cabinDevices,
                                cabinConnected = connected,
                                watchStatus = watchStatus,
                                bleWatchEnabled = bleWatchEnabled,
                                hasBlePermissions = hasBlePermissions,
                                savedDevices = savedBleDevices,
                                liveReadings = directReadings,
                                discoveredCandidates = discoveredBle,
                                scanning = scanningBle,
                                night = night,
                                onToggleNight = { on ->
                                    when {
                                        !on -> NightWatchService.stop(context)
                                        !hasBlePermissions -> blePermissionLauncher.launch(bleMonitor.requiredPermissions())
                                        !hasNotificationPermission -> requestAlerts()
                                        !connected && !bleMonitor.bluetoothOn() -> toast("Turn on Bluetooth first")
                                        else -> {
                                            // Devices imported from a camp backup may not be in the saved list the service reads.
                                            if (store.saveBleDevices(savedBleDevices)) NightWatchService.start(context)
                                            else toast("Save your sensors before starting tonight’s watch.")
                                        }
                                    }
                                },
                                onTestAlarm = {
                                    if (hasNotificationPermission) campWatch.testAlarm() else requestAlerts()
                                },
                                onToggleWatch = { on ->
                                    bleWatchEnabled = on
                                    store.bleWatchEnabled = on
                                },
                                onRequestPermissions = { blePermissionLauncher.launch(bleMonitor.requiredPermissions()) },
                                onStartScan = {
                                    bleMonitor.startDiscoveryScan(savedBleDevices.map { it.address.uppercase() }.toSet())
                                },
                                onStopScan = bleMonitor::stopDiscoveryScan,
                                onSaveDevice = { dev ->
                                    savedBleDevices = savedBleDevices.filterNot { it.address.equals(dev.address, ignoreCase = true) } + dev
                                    store.saveBleDevices(savedBleDevices)
                                    toast("Saved ${dev.name} for Ignition-Off BLE Watch")
                                },
                                onDeleteDevice = { addr ->
                                    savedBleDevices = savedBleDevices.filterNot { it.address.equals(addr, ignoreCase = true) }
                                    store.saveBleDevices(savedBleDevices)
                                },
                            )
                        },
                    )
                Tab.LEVELER -> LevelerTab(remoteLevel = status?.level, connected = connected)
                Tab.TRIP ->
                    TripSyncTab(
                        connected = connected,
                        urlInput = urlInput,
                        tripPlan = tripPlan,
                        tripDirty = tripDirty,
                        onUpdateTripPlan = { next, msg -> updateTripPlan(next, pushIfConnected = true, feedback = msg) },
                        onPushTripPlan = {
                            val sent = tripPlan
                            val target = urlInput
                            scope.launch {
                                val res = pushCurrentPlan(sent, target)
                                if (tripPlan != sent || target != urlInput) return@launch
                                if (res?.ok == true) {
                                    tripDirty = false
                                    store.tripPlanDirty = false
                                    toast(res.message)
                                } else {
                                    toast("Could not sync Trip Plan — check Cabin Wi-Fi connection")
                                }
                            }
                        },
                        onPullTripPlan = {
                            if (tripDirty) toast("Sync your phone trip changes before pulling from Cabin.")
                            else scope.launch {
                                val before = tripPlan
                                val target = urlInput
                                val fetched = withContext(Dispatchers.IO) { runCatching { CabinRemoteClient.fetchTripPlan(target) }.getOrNull() }
                                if (before != tripPlan || target != urlInput) return@launch
                                if (fetched != null && fetched.stops.isNotEmpty()) {
                                    tripPlan = fetched
                                    tripDirty = false
                                    store.saveTripPlan(fetched)
                                    store.tripPlanDirty = false
                                    toast("Pulled \"${fetched.title}\" (${fetched.visitedStops.size}/${fetched.stops.size} visited)")
                                } else {
                                    toast("No active Trip Plan on Cabin yet")
                                }
                            }
                        },
                        queue = queue,
                        hasCampBackup = hasCampBackup,
                        onAddQueue = { item ->
                            queue = queue + item
                            store.saveQueue(queue)
                            toast("Added \"${item.name}\" to queue")
                        },
                        onRemoveQueue = { id ->
                            queue = queue.filterNot { it.id == id }
                            store.saveQueue(queue)
                        },
                        onSyncQueue = {
                            if (!syncingQueue && connected) scope.launch {
                                syncingQueue = true
                                val submitted = queue.toList()
                                val target = urlInput
                                val confirmed = mutableSetOf<QueuedTripItem>()
                                try {
                                    for (item in submitted) {
                                        val result = withContext(Dispatchers.IO) {
                                            runCatching {
                                                when {
                                                    item.url != null -> CabinRemoteClient.sendLink(target, item.name, item.url)
                                                    item.latitude != null && item.longitude != null -> CabinRemoteClient.sendSpot(target, item.name, item.latitude, item.longitude)
                                                    else -> RemoteResult(false, "Invalid item")
                                                }
                                            }.getOrNull()
                                        }
                                        if (result?.ok == true) confirmed.add(item)
                                    }
                                    queue = removeConfirmedQueueItems(queue, confirmed)
                                    store.saveQueue(queue)
                                    toast("Synced ${confirmed.size} item(s) to Cabin")
                                } finally {
                                    syncingQueue = false
                                }
                            }
                        },
                        onPullBackup = {
                            scope.launch {
                                val json = withContext(Dispatchers.IO) { runCatching { CabinRemoteClient.fetchBackup(urlInput) }.getOrNull() }
                                if (json != null) {
                                    store.saveCampBackup(json)
                                    hasCampBackup = true
                                    mergeImportedBleDevices(DirectBleProtocols.importDevicesFromCampBackup(json))
                                    toast("Saved latest Camp backup & BLE devices on phone")
                                } else {
                                    toast("Could not download Camp backup")
                                }
                            }
                        },
                        onRestoreBackup = {
                            scope.launch {
                                val saved = store.loadCampBackup()
                                if (saved == null) {
                                    toast("No Camp backup saved on phone yet")
                                    return@launch
                                }
                                val res = withContext(Dispatchers.IO) { runCatching { CabinRemoteClient.uploadBackup(urlInput, saved) }.getOrNull() }
                                toast(res?.message ?: "Restore failed")
                            }
                        },
                        onUploadPlaces = { bytes ->
                            scope.launch {
                                val res = withContext(Dispatchers.IO) { runCatching { CabinRemoteClient.uploadPlaces(urlInput, bytes) }.getOrNull() }
                                toast(res?.message ?: "Upload failed")
                            }
                        },
                        onRateVisitedStop = { stop ->
                            val visitDate = java.time.Instant.ofEpochMilli(stop.visitedAtMs ?: System.currentTimeMillis())
                                .atZone(java.time.ZoneId.systemDefault()).toLocalDate().toString()
                            val existing = campsiteDiary.firstOrNull { it.linkedStopId == stop.id && it.date == visitDate }
                            editingDiaryEntry =
                                existing
                                    ?: CampsiteDiaryEntry(
                                        id = System.currentTimeMillis(),
                                        name = stop.name,
                                        date = visitDate,
                                        rating = 5,
                                        latitude = stop.latitude,
                                        longitude = stop.longitude,
                                        linkedStopId = stop.id,
                                    )
                        },
                        forecastSection = {
                            TripPreparationCard(
                                tripPlan, status?.parked ?: lastParked, effectiveVehicleSummary,
                                if (connected) status?.goodmiles else null, packingChecklist, tripDirty, dieselPriceThb,
                            )
                            TripForecastAndDieselCard(
                                tripPlan = tripPlan,
                                parkedPin = status?.parked ?: lastParked,
                                vehicleSummary = effectiveVehicleSummary,
                                dieselPriceThb = dieselPriceThb,
                                onDieselPriceChange = { p ->
                                    dieselPriceThb = p
                                    store.dieselPriceThb = p
                                },
                                forecasts = stopForecasts,
                                loadingForecasts = loadingForecasts,
                                onFetchForecasts = {
                                    if (loadingForecasts) return@TripForecastAndDieselCard
                                    val targets = tripPlan.stops.filter { !it.skipped && it.hasCoordinates }.take(10)
                                    if (targets.isEmpty()) return@TripForecastAndDieselCard
                                    loadingForecasts = true
                                    scope.launch {
                                        val loaded =
                                            withContext(Dispatchers.IO) {
                                                targets.mapNotNull { s -> TripForecaster.fetchStopForecast(s)?.let { s.id to it } }.toMap()
                                            }
                                        loadingForecasts = false
                                        if (loaded.isNotEmpty()) {
                                            stopForecasts = stopForecasts + loaded
                                            toast("Updated overnight weather & PM2.5 for ${loaded.size} stop(s)")
                                        } else {
                                            toast("Could not fetch forecast — check mobile internet")
                                        }
                                    }
                                },
                            )
                        },
                        notebookSection = {
                            HomePackingChecklistCard(
                                packing = packingChecklist,
                                onUpdate = { next ->
                                    packingChecklist = next
                                    store.savePackingChecklist(next)
                                },
                            )
                            CampsiteDiaryCard(
                                entries = campsiteDiary,
                                onAddBlank = {
                                    editingDiaryEntry =
                                        CampsiteDiaryEntry(
                                            id = System.currentTimeMillis(),
                                            name = "",
                                            date = java.time.LocalDate.now().toString(),
                                            rating = 5,
                                        )
                                },
                                onEditEntry = { editingDiaryEntry = it },
                                onDeleteEntry = { id ->
                                    campsiteDiary = campsiteDiary.filterNot { it.id == id }
                                    store.saveCampsiteDiary(campsiteDiary)
                                },
                            )
                        },
                    )
                Tab.VAN ->
                    VanDtcTab(
                        summary = effectiveVehicleSummary,
                        connected = connected,
                        syncingFromCabin = syncingGoodmiles,
                        onSyncFromCabin = {
                            if (syncingGoodmiles) return@VanDtcTab
                            fun pullFreshBackup() {
                                syncingGoodmiles = true
                                scope.launch {
                                    val raw =
                                        withContext(Dispatchers.IO) {
                                            runCatching { CabinRemoteClient.fetchGoodmilesBackup(urlInput) }
                                        }
                                    syncingGoodmiles = false
                                    raw.onSuccess { text ->
                                        val parsed = runCatching { GoodmilesBackupParser.parse(text) }.getOrNull()
                                        if (parsed != null) {
                                            store.saveGoodmilesBackup(text)
                                            goodmilesSummary = parsed
                                            toast("Synced ${parsed.name} with Goodmiles Cabin")
                                        } else {
                                            toast("Received invalid Goodmiles backup data")
                                        }
                                    }.onFailure {
                                        toast("Open Goodmiles once on the head unit, then tap Sync again")
                                    }
                                }
                            }
                            if (vanLogbook.pendingSyncCount > 0) {
                                pushPendingVanEntries(afterDone = ::pullFreshBackup)
                            } else {
                                pullFreshBackup()
                            }
                        },
                        loggerSection = {
                            VanLoggerAndExpensesSection(
                                summary = effectiveVehicleSummary,
                                logbook = vanLogbook,
                                dieselPriceThb = dieselPriceThb,
                                connected = connected,
                                pushingEntries = pushingVanEntries,
                                paired = urlInput.isNotBlank(),
                                onAddFillUp = { entry, alsoExpense ->
                                    val nextExpenses =
                                        if (alsoExpense && entry.costThb != null) {
                                            vanLogbook.expenses +
                                                TripExpenseEntry(
                                                    id = entry.id + 1L,
                                                    date = entry.date,
                                                    category = ExpenseCategory.DIESEL,
                                                    title = "Diesel (${"%.1f".format(entry.litres)} L @ %,d km)".format(entry.odometerKm),
                                                    amountThb = entry.costThb,
                                                )
                                        } else {
                                            vanLogbook.expenses
                                        }
                                    vanLogbook = vanLogbook.copy(fillUps = vanLogbook.fillUps + entry, expenses = nextExpenses)
                                    store.saveVanLogbook(vanLogbook)
                                    toast("Logged ${"%.1f".format(entry.litres)} L fill-up")
                                },
                                onAddService = { entry, alsoExpense ->
                                    val nextExpenses =
                                        if (alsoExpense && entry.costThb != null) {
                                            vanLogbook.expenses +
                                                TripExpenseEntry(
                                                    id = entry.id + 1L,
                                                    date = entry.date,
                                                    category = ExpenseCategory.SERVICE,
                                                    title = "${entry.itemName} (@ %,d km)".format(entry.odometerKm),
                                                    amountThb = entry.costThb,
                                                )
                                        } else {
                                            vanLogbook.expenses
                                        }
                                    vanLogbook = vanLogbook.copy(services = vanLogbook.services + entry, expenses = nextExpenses)
                                    store.saveVanLogbook(vanLogbook)
                                    toast("Logged ${entry.itemName} service")
                                },
                                onAddExpense = { exp ->
                                    vanLogbook = vanLogbook.copy(expenses = vanLogbook.expenses + exp)
                                    store.saveVanLogbook(vanLogbook)
                                    toast("Added ฿${exp.amountThb} to trip expenses")
                                },
                                onRemoveExpense = { id ->
                                    vanLogbook = vanLogbook.copy(expenses = vanLogbook.expenses.filterNot { it.id == id })
                                    store.saveVanLogbook(vanLogbook)
                                },
                                onTripDistanceChange = { km ->
                                    vanLogbook = vanLogbook.copy(tripDistanceKm = km)
                                    store.saveVanLogbook(vanLogbook)
                                },
                                onClearExpenses = {
                                    vanLogbook = vanLogbook.copy(expenses = emptyList(), tripDistanceKm = null)
                                    store.saveVanLogbook(vanLogbook)
                                    toast("Cleared trip expenses")
                                },
                                onPushPendingToVan = { pushPendingVanEntries() },
                            )
                        },
                        query = dtcQuery,
                        onQueryChange = { dtcQuery = it },
                        onImportGoodmilesBackup = { text ->
                            val parsed = runCatching { GoodmilesBackupParser.parse(text) }.getOrNull()
                            if (parsed != null) {
                                store.saveGoodmilesBackup(text)
                                goodmilesSummary = parsed
                                toast("Loaded Goodmiles backup for ${parsed.name}")
                            } else {
                                toast("Could not read Goodmiles backup JSON")
                            }
                        },
                    )
            }
            if (tab == Tab.VAN && availableUpdate == null) updatePanel()
            if (tab == Tab.VAN) PhoneBackupPanel(allowExport = true, onFeedback = ::toast)
            Spacer(Modifier.height(12.dp))
        }
    }

    if (showQrScanner) {
        QrScannerDialog(
            onScanned = { scanned ->
                showQrScanner = false
                val extracted = CompanionHelpers.extractLocalCabinUrl(scanned) ?: CabinRemoteClient.normalizeBaseUrl(scanned)
                if (extracted != null) {
                    applyCabinUrl(extracted, "QR scanned — connecting to ${CompanionHelpers.shortHostLabel(extracted)}")
                } else {
                    toast("QR code didn't contain a valid Cabin URL")
                }
            },
            onDismiss = { showQrScanner = false },
        )
    }

    editingDiaryEntry?.let { entry ->
        CampsiteDiaryEditorDialog(
            initial = entry,
            onSave = { saved ->
                campsiteDiary = campsiteDiary.filterNot { it.id == saved.id } + saved
                store.saveCampsiteDiary(campsiteDiary)
                editingDiaryEntry = null
                toast("Saved \"${saved.name}\" in Campsite Diary")
            },
            onDismiss = { editingDiaryEntry = null },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CabinTab(
    urlInput: String,
    onUrlChange: (String) -> Unit,
    onScanQr: () -> Unit,
    onFeedback: (String) -> Unit,
    discovered: List<DiscoveredCabin>,
    recentUrls: List<String>,
    connected: Boolean,
    showEditor: Boolean,
    onToggleEditor: () -> Unit,
    onRetryNow: () -> Unit,
    status: CabinStatus?,
    tripPlan: TripPlanModel,
    onOpenTripTab: () -> Unit,
    parked: ParkedRemote?,
    hasNotificationPermission: Boolean,
    onRequestNotifications: () -> Unit,
    onInspectDtc: (String) -> Unit,
    onToggleChecklist: (String) -> Unit,
    bleSection: @Composable () -> Unit,
) {
    val context = LocalContext.current
    var draftUrl by remember(urlInput) { mutableStateOf(urlInput) }

    fun readClipboardUrl(): String? {
        val cm = context.getSystemService(ClipboardManager::class.java) ?: return null
        val clip = cm.primaryClip ?: return null
        if (clip.itemCount == 0) return null
        val text = clip.getItemAt(0).coerceToText(context)?.toString()
        return CompanionHelpers.extractLocalCabinUrl(text) ?: CabinRemoteClient.normalizeBaseUrl(text.orEmpty())
    }

    if (showEditor) {
        val clipboardUrl = remember(showEditor, connected) { readClipboardUrl() }
        val hasLocalNetwork = remember(showEditor, connected, urlInput) { CompanionHelpers.hasSiteLocalWifiOrHotspotIp() }
        SectionCard(if (connected) "Cabin connection" else "Pair with Cabin") {
            val firstPair = !connected && urlInput.isBlank()
            if (firstPair) {
                Text("1. In Cabin, open Camp → Phone Remote.\n2. Connect this phone to the same Wi-Fi or hotspot.\n3. Scan Cabin’s pairing QR code.", fontSize = 13.sp)
                Spacer(Modifier.height(8.dp))
                Text("Fuel, expenses and trip planning work on this phone before pairing.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
            }
            if (!firstPair || !hasLocalNetwork || discovered.isNotEmpty()) Text(
                if (connected) {
                    "Connected to ${status?.app} ${status?.version} · Auto-reconnects on future trips"
                } else {
                    CompanionHelpers.connectionDiagnostic(
                        hasLocalNetwork = hasLocalNetwork,
                        hasUrl = urlInput.isNotBlank(),
                        discoveredCount = discovered.size,
                        hasCachedStatus = status != null,
                    )
                },
                color =
                    when {
                        connected -> OkGreen
                        !hasLocalNetwork -> WarnAmber
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                fontSize = 13.sp,
            )
            Spacer(Modifier.height(10.dp))

            // Primary 1-tap pairing actions: Scan QR + Paste URL (+ Retry Now when saved URL is offline)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = onScanQr,
                    modifier = Modifier.weight(1f),
                ) {
                    QrScanIcon(size = 18.dp, tint = Color.White)
                    Spacer(Modifier.width(8.dp))
                    Text("Scan QR")
                }
                OutlinedButton(
                    onClick = {
                        val pasted = readClipboardUrl()
                        if (pasted != null) {
                            draftUrl = pasted
                            onUrlChange(pasted)
                            onFeedback("Pasted & connecting to ${CompanionHelpers.shortHostLabel(pasted)}")
                        } else {
                            onFeedback("No Cabin URL found on clipboard")
                        }
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    Text("Paste URL")
                }
                if (!connected && urlInput.isNotBlank()) {
                    OutlinedButton(onClick = onRetryNow) {
                        Text("Retry")
                    }
                }
            }

            if (clipboardUrl != null && clipboardUrl != urlInput && CompanionHelpers.isLikelyLocalCabinUrl(clipboardUrl)) {
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = {
                        draftUrl = clipboardUrl
                        onUrlChange(clipboardUrl)
                        onFeedback("Connecting to clipboard URL…")
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Use copied: ${CompanionHelpers.shortHostLabel(clipboardUrl)}", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }

            if (discovered.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                discovered.forEach { van ->
                    Button(
                        onClick = {
                            draftUrl = van.url
                            onUrlChange(van.url)
                            onFeedback("Connecting to ${van.name}…")
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Tap to Connect: ${van.name} (${CompanionHelpers.shortHostLabel(van.url)})")
                    }
                }
            }

            if (recentUrls.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text("Recent vans", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(4.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    recentUrls.forEach { recent ->
                        Text(
                            text = CompanionHelpers.shortHostLabel(recent),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier =
                                Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant)
                                    .clickable {
                                        draftUrl = recent
                                        onUrlChange(recent)
                                    }.padding(horizontal = 10.dp, vertical = 6.dp),
                        )
                    }
                }
            }

            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = draftUrl,
                onValueChange = { draftUrl = it },
                label = { Text("Cabin address (IP:port/token)") },
                singleLine = true,
                trailingIcon = {
                    if (draftUrl.isNotEmpty()) {
                        TextButton(onClick = {
                            draftUrl = ""
                            onUrlChange("")
                        }) { Text("Clear", fontSize = 12.sp) }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )
            if (draftUrl.trim() != urlInput.trim() && draftUrl.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                Button(
                    onClick = { onUrlChange(draftUrl) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Connect")
                }
            }
            if (connected) {
                TextButton(onClick = onToggleEditor, modifier = Modifier.align(Alignment.End)) {
                    Text("Hide connection panel")
                }
            }
        }
    }

    if (!hasNotificationPermission && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        SectionCard("Phone alerts") {
            Text(
                "Allow notifications so Companion alerts you if your house battery runs low or the fridge warms up.",
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = onRequestNotifications, modifier = Modifier.fillMaxWidth()) {
                Text("Allow notifications")
            }
        }
    }

    bleSection()

    status?.goodmiles?.let { gm ->
        SectionCard(gm.carName ?: "Goodmiles OBD", badge = if (connected) "LIVE" else "CACHED") {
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
                    gm.rangeKm?.let { MetricBox("At logged km", "~%,d km".format(it)) }
                    gm.atfC?.let { MetricBox("ATF", "$it °C") }
                }
            }
            gm.nextService?.let { svc ->
                Spacer(Modifier.height(6.dp))
                Text(
                    "Service: $svc",
                    fontSize = 13.sp,
                    color = if (gm.nextServiceOverdue) WarnAmber else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            gm.expiringPaper?.let { paper ->
                Spacer(Modifier.height(4.dp))
                Text("Paper: $paper", fontSize = 13.sp, color = WarnAmber, fontWeight = FontWeight.SemiBold)
            }
            if (gm.breakDue) {
                val mins = gm.continuousDriveMin ?: 120
                Spacer(Modifier.height(4.dp))
                Text(
                    "Coffee break due · ${mins / 60}h ${mins % 60}m continuous driving",
                    fontSize = 13.sp,
                    color = WarnAmber,
                    fontWeight = FontWeight.Bold,
                )
            }
            if (gm.dtcCodes.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text("Active fault codes (tap to explain):", fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                Spacer(Modifier.height(4.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    gm.dtcCodes.forEach { code ->
                        Text(
                            text = "$code →",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            modifier =
                                Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(MaterialTheme.colorScheme.error)
                                    .clickable { onInspectDtc(code) }
                                    .padding(horizontal = 10.dp, vertical = 5.dp),
                        )
                    }
                }
            }
        }
    }

    if (tripPlan.stops.isNotEmpty()) {
        val visitedCount = tripPlan.visitedStops.size
        val totalCount = tripPlan.stops.size
        val next = tripPlan.nextStop
        SectionCard(
            title = "Trip Progress · ${tripPlan.title}",
            badge = "$visitedCount / $totalCount VISITED",
        ) {
            LinearProgressIndicator(
                progress = { visitedCount.toFloat() / totalCount.toFloat() },
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            if (next != null) {
                val idx = tripPlan.stops.indexOfFirst { it.id == next.id } + 1
                Text("Next (#$idx): ${next.name}", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                val meta = listOfNotNull(next.dayLabel, next.note).joinToString(" · ")
                if (meta.isNotEmpty()) {
                    Text(meta, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else {
                Text("All planned stops visited!", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = OkGreen)
            }
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = onOpenTripTab, modifier = Modifier.fillMaxWidth()) {
                Text("View Visited & Upcoming Stops")
            }
        }
    }

    parked?.let { pin ->
        SectionCard("Where I Parked", badge = CompanionHelpers.relativeTimeLabel(pin.savedAtMs)) {
            Text(
                pin.label ?: "${"%.5f".format(pin.latitude)}, ${"%.5f".format(pin.longitude)}",
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                "Saved on your phone — works offline even away from van Wi-Fi.",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        val uri = Uri.parse("geo:${pin.latitude},${pin.longitude}?q=${pin.latitude},${pin.longitude}(Parked+Van)")
                        val opened = runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, uri)) }.isSuccess
                        if (!opened) {
                            val web = Uri.parse("https://maps.google.com/?q=${pin.latitude},${pin.longitude}")
                            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, web)) }
                        }
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    Text("Walk Back to Van")
                }
                OutlinedButton(
                    onClick = {
                        val send =
                            Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_TEXT, CompanionHelpers.parkedShareText(pin))
                            }
                        runCatching { context.startActivity(Intent.createChooser(send, "Share parked van pin")) }
                    },
                ) {
                    Text("Share Pin")
                }
            }
        }
    }

    status?.tonight?.let { t ->
        SectionCard("Tonight · ${t.spotName}", badge = if (connected) "LIVE" else "CACHED") {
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
        SectionCard("Camp Devices", badge = if (connected) "LIVE" else "CACHED") {
            status.devices.forEach { reading ->
                val dev = if (reading.isFreshReading()) reading else reading.copy(
                    detail = "No recent reading", headline = null, warning = null, sunriseChargePercent = null,
                )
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
                    modifier = Modifier.fillMaxWidth().clickable(enabled = connected) { onToggleChecklist(item.item) }.padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = item.ticked, enabled = connected, onCheckedChange = { onToggleChecklist(item.item) })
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
    val haptic = LocalHapticFeedback.current
    var localPitch by remember { mutableDoubleStateOf(0.0) }
    var localRoll by remember { mutableDoubleStateOf(0.0) }
    var zeroPitch by remember { mutableDoubleStateOf(0.0) }
    var zeroRoll by remember { mutableDoubleStateOf(0.0) }
    var hasLocal by remember { mutableStateOf(false) }

    // Keep phone screen awake while outside placing wheel leveling blocks
    DisposableEffect(context) {
        val window = (context as? Activity)?.window
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }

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
    val guidance = CompanionHelpers.levelerAdvice(pitch, roll)

    // Haptic buzz the moment the van hits Level!
    var wasLevel by remember { mutableStateOf(false) }
    LaunchedEffect(guidance.isLevel) {
        if (guidance.isLevel && !wasLevel) {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        }
        wasLevel = guidance.isLevel
    }

    SectionCard(
        title = if (usingVan) "Live Van Leveler (Head Unit)" else "Phone Tilt Sensor (Offline)",
        badge = "SCREEN AWAKE",
    ) {
        // Plain-English outdoor wheel-block guidance banner
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (guidance.isLevel) OkGreen.copy(alpha = 0.16f) else WarnAmber.copy(alpha = 0.16f))
                    .border(
                        1.dp,
                        if (guidance.isLevel) OkGreen else WarnAmber,
                        RoundedCornerShape(12.dp),
                    ).padding(horizontal = 14.dp, vertical = 10.dp),
        ) {
            Text(
                guidance.headline,
                fontSize = 20.sp,
                fontWeight = FontWeight.ExtraBold,
                color = if (guidance.isLevel) OkGreen else WarnAmber,
            )
            Text(guidance.detail, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface)
        }

        Spacer(Modifier.height(14.dp))
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("FRONT", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("L", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Canvas(Modifier.size(216.dp)) {
                    val r = size.minDimension / 2f - 8f
                    val c = Offset(size.width / 2f, size.height / 2f)
                    // Subtle campervan top-down outline
                    val vanW = r * 0.72f
                    val vanH = r * 1.32f
                    drawRoundRect(
                        color = Color(0xFF1D2B47),
                        topLeft = Offset(c.x - vanW / 2f, c.y - vanH / 2f),
                        size = Size(vanW, vanH),
                        cornerRadius = CornerRadius(24f, 24f),
                    )
                    drawCircle(Color(0xFF31466D), radius = r, center = c, style = Stroke(4f))
                    drawCircle(Color(0xFF31466D), radius = r * 0.22f, center = c, style = Stroke(3f))
                    drawLine(Color(0xFF243454), Offset(c.x - r, c.y), Offset(c.x + r, c.y), 2f)
                    drawLine(Color(0xFF243454), Offset(c.x, c.y - r), Offset(c.x, c.y + r), 2f)
                    val dx = (roll / 10.0).coerceIn(-1.0, 1.0).toFloat() * (r - 22f)
                    val dy = (pitch / 10.0).coerceIn(-1.0, 1.0).toFloat() * (r - 22f)
                    drawCircle(
                        color = if (guidance.isLevel) OkGreen else WarnAmber,
                        radius = 20f,
                        center = Offset(c.x + dx, c.y + dy),
                    )
                }
                Text("R", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text("REAR", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        Spacer(Modifier.height(14.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            MetricBox("Pitch", "${"%.1f".format(pitch)}°")
            MetricBox("Roll", "${"%.1f".format(roll)}°")
            MetricBox("Status", if (guidance.isLevel) "Level" else "Adjust", warn = !guidance.isLevel)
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
    tripPlan: TripPlanModel,
    tripDirty: Boolean,
    onUpdateTripPlan: (TripPlanModel, String?) -> Unit,
    onPushTripPlan: () -> Unit,
    onPullTripPlan: () -> Unit,
    queue: List<QueuedTripItem>,
    hasCampBackup: Boolean,
    onAddQueue: (QueuedTripItem) -> Unit,
    onRemoveQueue: (Long) -> Unit,
    onSyncQueue: () -> Unit,
    onPullBackup: () -> Unit,
    onRestoreBackup: () -> Unit,
    onUploadPlaces: (ByteArray) -> Unit,
    onRateVisitedStop: (TripStopModel) -> Unit,
    forecastSection: @Composable () -> Unit,
    notebookSection: @Composable () -> Unit,
) {
    val context = LocalContext.current
    var draftTitle by remember(tripPlan.title) { mutableStateOf(tripPlan.title) }
    var stopName by remember { mutableStateOf("") }
    var stopDay by remember { mutableStateOf("") }
    var stopNote by remember { mutableStateOf("") }
    var stopLocation by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var confirmRestore by remember { mutableStateOf(false) }

    val detectedCoords = remember(stopLocation) { TripPlanCodec.extractCoordinates(stopLocation) }
    val indexById = remember(tripPlan.stops) { tripPlan.stops.mapIndexed { i, s -> s.id to (i + 1) }.toMap() }

    fun openStopInMaps(stop: TripStopModel) {
        val uri =
            when {
                stop.hasCoordinates ->
                    Uri.parse("geo:${stop.latitude},${stop.longitude}?q=${stop.latitude},${stop.longitude}(${Uri.encode(stop.name)})")
                !stop.url.isNullOrBlank() -> Uri.parse(stop.url)
                else -> Uri.parse("geo:0,0?q=${Uri.encode(stop.name)}")
            }
        val opened = runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, uri)) }.isSuccess
        if (!opened && stop.hasCoordinates) {
            runCatching {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://maps.google.com/?q=${stop.latitude},${stop.longitude}")))
            }
        }
    }

    val pickTripGpx =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri == null) return@rememberLauncherForActivityResult
            val xml = runCatching { context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } }.getOrNull()
            val imported = xml?.let { TripPlanCodec.parseWaypointsFromGpxOrKml(it) }.orEmpty()
            if (imported.isNotEmpty()) {
                val next =
                    tripPlan.copy(
                        updatedAtMs = System.currentTimeMillis(),
                        stops = tripPlan.stops + imported,
                    )
                onUpdateTripPlan(next, "Imported ${imported.size} stop(s) into Trip Plan")
            }
        }

    val pickGpx =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri == null) return@rememberLauncherForActivityResult
            val bytes = runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()
            if (bytes != null) onUploadPlaces(bytes)
        }

    val totalStops = tripPlan.stops.size
    val visitedCount = tripPlan.visitedStops.size
    val progressPct = if (totalStops > 0) ((visitedCount * 100f) / totalStops).roundToInt() else 0

    SectionCard(
        title = "Road-Trip Plan & Live GPS Progress",
        badge = if (connected && !tripDirty) "LIVE" else if (tripDirty) "NEEDS SYNC" else "OFFLINE",
    ) {
        Text(
            "Plan ordered stops here or share pins from Google Maps. Goodmiles Cabin auto-marks GPS stops as Visited when your van arrives.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 13.sp,
        )
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = draftTitle,
                onValueChange = { draftTitle = it },
                label = { Text("Trip name") },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            if (draftTitle.trim() != tripPlan.title && draftTitle.isNotBlank()) {
                Button(onClick = { onUpdateTripPlan(tripPlan.withTitle(draftTitle.trim()), "Renamed trip") }) {
                    Text("Save")
                }
            }
        }

        if (totalStops > 0) {
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("$visitedCount of $totalStops visited ($progressPct%)", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                if (tripPlan.skippedStops.isNotEmpty()) {
                    Text("${tripPlan.skippedStops.size} skipped", fontSize = 12.sp, color = WarnAmber)
                }
            }
            Spacer(Modifier.height(6.dp))
            LinearProgressIndicator(
                progress = { visitedCount.toFloat() / totalStops.toFloat() },
                modifier = Modifier.fillMaxWidth(),
            )
        }

        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = onPushTripPlan,
                enabled = connected && totalStops > 0,
                modifier = Modifier.weight(1f),
            ) {
                Text(if (tripDirty) "Sync Plan to Cabin *" else "Sync to Cabin")
            }
            OutlinedButton(
                onClick = onPullTripPlan,
                enabled = connected,
            ) {
                Text("Pull Cabin")
            }
        }

        val nextStop = tripPlan.nextStop
        if (nextStop != null) {
            val stopNum = indexById[nextStop.id] ?: 1
            Spacer(Modifier.height(12.dp))
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.16f))
                        .border(1.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(12.dp))
                        .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("NEXT STOP · #$stopNum", fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, color = MaterialTheme.colorScheme.primary)
                    Text(
                        if (nextStop.hasCoordinates) "GPS Auto-Arrive" else "Manual check",
                        fontSize = 11.sp,
                        color = if (nextStop.hasCoordinates) OkGreen else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(nextStop.name, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                val meta = listOfNotNull(nextStop.dayLabel, nextStop.note).joinToString(" · ")
                if (meta.isNotEmpty()) {
                    Text(meta, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Button(onClick = { openStopInMaps(nextStop) }, modifier = Modifier.weight(1f)) {
                        Text("Maps")
                    }
                    OutlinedButton(
                        onClick = { onUpdateTripPlan(tripPlan.updateStopStatus(nextStop.id, visited = true), "Marked ${nextStop.name} visited") },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("Visited")
                    }
                    if (tripPlan.upcomingAfterNext.isNotEmpty()) {
                        TextButton(onClick = { onUpdateTripPlan(tripPlan.updateStopStatus(nextStop.id, skipped = true), "Skipped ${nextStop.name}") }) {
                            Text("Skip")
                        }
                    }
                }
            }
        } else if (totalStops > 0) {
            Spacer(Modifier.height(10.dp))
            Text("All planned stops visited!", color = OkGreen, fontWeight = FontWeight.Bold, fontSize = 15.sp)
        }

        if (tripPlan.upcomingAfterNext.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            Text("UPCOMING STOPS (${tripPlan.upcomingAfterNext.size})", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(4.dp))
            tripPlan.upcomingAfterNext.forEach { stop ->
                val stopNum = indexById[stop.id] ?: 1
                Column(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                            .padding(10.dp),
                ) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("#$stopNum ${stop.name}", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                            val meta =
                                listOfNotNull(
                                    stop.dayLabel,
                                    stop.note,
                                    if (stop.hasCoordinates) "GPS" else null,
                                ).joinToString(" · ")
                            if (meta.isNotEmpty()) {
                                Text(meta, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                            TextButton(onClick = { onUpdateTripPlan(tripPlan.moveStop(stop.id, -1), null) }) { Text("↑") }
                            TextButton(onClick = { onUpdateTripPlan(tripPlan.moveStop(stop.id, +1), null) }) { Text("↓") }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { openStopInMaps(stop) }) { Text("Maps") }
                        TextButton(onClick = { onUpdateTripPlan(tripPlan.updateStopStatus(stop.id, visited = true), "Marked ${stop.name} visited") }) {
                            Text("Mark visited")
                        }
                        TextButton(onClick = { onUpdateTripPlan(tripPlan.removeStop(stop.id), "Removed ${stop.name}") }) {
                            Text("Remove", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }

        if (tripPlan.visitedStops.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            Text("ALREADY VISITED (${tripPlan.visitedStops.size})", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = OkGreen)
            Spacer(Modifier.height(4.dp))
            tripPlan.visitedStops.forEach { stop ->
                val stopNum = indexById[stop.id] ?: 1
                val whenVisited = stop.visitedAtMs?.let(TripPlanCodec::formatVisitedTimestamp) ?: "Visited"
                val source = if (stop.visitedByGps) "Auto GPS" else "Checked"
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("✓ #$stopNum ${stop.name}", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = OkGreen)
                        val meta = listOfNotNull(stop.dayLabel, whenVisited, source).joinToString(" · ")
                        Text(meta, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton(onClick = { onRateVisitedStop(stop) }) {
                        Text("Diary ★", fontSize = 12.sp, color = WarnAmber)
                    }
                    TextButton(onClick = { onUpdateTripPlan(tripPlan.updateStopStatus(stop.id, visited = false), null) }) {
                        Text("Undo", fontSize = 12.sp)
                    }
                }
            }
        }

        if (visitedCount > 0 || tripPlan.skippedStops.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            OutlinedButton(
                onClick = { onUpdateTripPlan(tripPlan.resetProgress(), "Reset trip progress") },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Reset Visited Progress")
            }
        }
    }

    forecastSection()

    SectionCard("Add Stop to Trip Plan") {
        OutlinedTextField(
            value = stopName,
            onValueChange = { stopName = it },
            label = { Text("Place / campsite name (e.g. Doi Inthanon)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = stopDay,
                onValueChange = { stopDay = it },
                label = { Text("Day (e.g. Day 2)") },
                singleLine = true,
                modifier = Modifier.weight(0.45f),
            )
            OutlinedTextField(
                value = stopNote,
                onValueChange = { stopNote = it },
                label = { Text("Note (camp, fuel…)") },
                singleLine = true,
                modifier = Modifier.weight(0.55f),
            )
        }
        Spacer(Modifier.height(6.dp))
        OutlinedTextField(
            value = stopLocation,
            onValueChange = { stopLocation = it },
            label = { Text("lat, lon or Google Maps link (optional)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        if (detectedCoords != null) {
            Spacer(Modifier.height(4.dp))
            Text(
                "✓ GPS coordinates (${"%.4f".format(detectedCoords.first)}, ${"%.4f".format(detectedCoords.second)}) — Cabin will auto-mark visited on arrival",
                fontSize = 12.sp,
                color = OkGreen,
            )
        }
        Spacer(Modifier.height(8.dp))
        Button(
            onClick = {
                val updated =
                    tripPlan.addStop(
                        name = stopName,
                        dayLabel = stopDay,
                        note = stopNote,
                        coordsOrUrl = stopLocation,
                    )
                onUpdateTripPlan(updated, "Added stop to Trip Plan")
                stopName = ""
                stopDay = ""
                stopNote = ""
                stopLocation = ""
            },
            enabled = stopName.isNotBlank() || detectedCoords != null,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("Add Stop (#${totalStops + 1})")
        }
        Spacer(Modifier.height(6.dp))
        OutlinedButton(
            onClick = { pickTripGpx.launch(arrayOf("*/*")) },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("Import GPX / KML Waypoints as Trip Stops")
        }
    }

    notebookSection()

    SectionCard("Camp Map Links (Couch Queue)") {
        Text("Share any Google Maps pin to Goodmiles Companion or add a link below, then push to your van in one tap.", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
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
            enabled = url.trim().startsWith("https://"),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("Add to Couch Queue")
        }
    }

    if (queue.isNotEmpty()) {
        SectionCard("Waiting to Push to Van (${queue.size})") {
            queue.forEach { item ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(item.name, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                        val detail = item.url ?: "${item.latitude}, ${item.longitude}"
                        Text(detail, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    OutlinedButton(onClick = { onRemoveQueue(item.id) }) {
                        Text("Remove")
                    }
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
            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = { confirmRestore = true },
                enabled = connected,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Restore saved backup to Van")
            }
            Spacer(Modifier.height(6.dp))
            Text("An off-unit copy of your Camp backup is saved safely on this phone.", color = OkGreen, fontSize = 12.sp)
        }
    }

    if (confirmRestore) {
        AlertDialog(
            onDismissRequest = { confirmRestore = false },
            title = { Text("Restore Camp backup to Van?") },
            text = { Text("This pushes your phone's saved Camp links, checklist, devices, level zero, and spots to Goodmiles Cabin.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmRestore = false
                    onRestoreBackup()
                }) { Text("Restore") }
            },
            dismissButton = {
                TextButton(onClick = { confirmRestore = false }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun VanDtcTab(
    summary: GoodmilesVehicleSummary?,
    connected: Boolean,
    syncingFromCabin: Boolean,
    onSyncFromCabin: () -> Unit,
    loggerSection: @Composable () -> Unit,
    query: String,
    onQueryChange: (String) -> Unit,
    onImportGoodmilesBackup: (String) -> Unit,
) {
    val context = LocalContext.current
    var shownCount by remember { mutableIntStateOf(6) }
    val results = remember(query) { DtcLookup.search(query) }

    val pickGoodmiles =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri == null) return@rememberLauncherForActivityResult
            val text = runCatching { context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } }.getOrNull()
            if (text != null) onImportGoodmilesBackup(text)
        }

    SectionCard("Vehicle records") {
        if (summary == null) {
            Text("Sync with Cabin or import a Goodmiles backup to see range, maintenance and document renewals.", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
        } else {
            Text(summary.name, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                summary.odometerKm?.let { MetricBox("Odometer", "%,d km".format(it)) }
                summary.avgKmPerLitre?.let { MetricBox("Economy", "${"%.1f".format(it)} km/L") }
                summary.estimatedRangeKm?.let { MetricBox("At logged km · ${summary.tankLitres} L", "~%,d km".format(it)) }
            }
            if (summary.services.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                Text("Upcoming service", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                summary.services.take(5).forEach { svc ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(svc.name, fontSize = 14.sp)
                        val left = svc.kmLeft?.let { if (it <= 0) "Due now" else "%,d km left".format(it) } ?: "Set schedule"
                        Text(left, fontSize = 14.sp, color = if ((svc.kmLeft ?: 1) <= 1000) WarnAmber else MaterialTheme.colorScheme.onSurfaceVariant)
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
                                paper.isExpiringSoon -> WarnAmber
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        Text(statusText, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = color)
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Button(
            onClick = onSyncFromCabin,
            enabled = connected && !syncingFromCabin,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                when {
                    syncingFromCabin -> "Syncing from Goodmiles Cabin…"
                    connected -> "Sync from Cabin"
                    else -> "Connect to Cabin to sync"
                },
            )
        }
        Spacer(Modifier.height(6.dp))
        OutlinedButton(onClick = { pickGoodmiles.launch(arrayOf("application/json", "*/*")) }, modifier = Modifier.fillMaxWidth()) {
            Text("Import Goodmiles backup")
        }
    }

    loggerSection()

    SectionCard("Offline OBD2 & Diesel Fault Code Guide") {
        OutlinedTextField(
            value = query,
            onValueChange = {
                onQueryChange(it)
                shownCount = 10
            },
            label = { Text("Search code or symptom (e.g. P0299, P1186, turbo)") },
            trailingIcon = {
                if (query.isNotEmpty()) {
                    TextButton(onClick = { onQueryChange("") }) { Text("Clear", fontSize = 12.sp) }
                }
            },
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
                    Text(dtc.code, fontWeight = FontWeight.ExtraBold, color = if (dtc.urgent) WarnAmber else MaterialTheme.colorScheme.primary)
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
    badge: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) = Card(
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
            Text(title, Modifier.weight(1f), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
            if (badge != null) {
                Text(
                    badge,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (badge == "LIVE") OkGreen else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier =
                        Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                            .padding(horizontal = 7.dp, vertical = 2.dp),
                )
            }
        }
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
    Text(value, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = if (warn) WarnAmber else MaterialTheme.colorScheme.onSurface)
    Text(label, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun PhoneBackupPanel(allowExport: Boolean, onFeedback: (String) -> Unit) {
    val context = LocalContext.current
    val records = remember(context) { PhoneBackupStore(context) }
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) scope.launch {
            busy = true
            val saved = withContext(Dispatchers.IO) {
                runCatching {
                    val data = records.export()
                    requireNotNull(context.contentResolver.openOutputStream(uri, "wt")).use { it.write(data) }
                }.isSuccess
            }
            busy = false
            onFeedback(if (saved) "Phone backup saved" else "No records or backup failed. Keep the original app.")
        }
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            busy = true
            val restored = withContext(Dispatchers.IO) {
                runCatching {
                    val backup = requireNotNull(context.contentResolver.openInputStream(uri)).use { PhoneBackup.read(it) }
                    records.restore(backup)
                }.isSuccess
            }
            busy = false
            if (restored) {
                android.widget.Toast.makeText(context, "Restored. Verify your records and pair Cabin again.", android.widget.Toast.LENGTH_LONG).show()
                (context as Activity).recreate()
            } else {
                onFeedback("Restore failed. Use a valid phone backup on an empty installation.")
            }
        }
    }
    val empty = remember(records, allowExport) { records.isEmpty() }
    if (empty && !allowExport) {
        TextButton(onClick = { open.launch(arrayOf("application/json", "application/octet-stream")) }, enabled = !busy) {
            Text("Restore phone backup before pairing")
        }
    } else if (allowExport) {
        SectionCard("Phone records") {
            Text("Includes personal trips, locations and sensor details. Keep the file private. Pair Cabin again after restoring.", fontSize = 13.sp)
            if (empty) {
                OutlinedButton(onClick = { open.launch(arrayOf("application/json", "application/octet-stream")) }, enabled = !busy) {
                    Text("Restore phone backup")
                }
            } else {
                OutlinedButton(onClick = { create.launch("goodmiles-phone.json") }, enabled = !busy) {
                    Text("Save phone backup")
                }
            }
        }
    }
}
