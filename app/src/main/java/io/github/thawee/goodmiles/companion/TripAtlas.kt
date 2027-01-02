package io.github.thawee.goodmiles.companion

import android.content.Intent
import androidx.core.net.toUri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlin.math.ceil
import kotlin.math.roundToInt

/** Geographic trip map. The archive is copied into app storage, so it remains available without a network. */
@Composable
fun TripAtlas(stops: List<TripStopModel>, onClose: () -> Unit, onSelect: (TripStopModel) -> Unit) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val tilePixels = with(density) { 256.dp.toPx().toDouble() }
    val repository = remember(context) { TripAtlasTiles(context.applicationContext) }
    val scope = rememberCoroutineScope()
    val pins = remember(stops) { stops.mapIndexedNotNull { index, stop -> if (stop.hasCoordinates) (index + 1) to stop else null } }
    val points = remember(pins) { pins.map { TripAtlasGeometry.project(it.second.latitude!!, it.second.longitude!!) } }
    var size by remember { mutableStateOf(IntSize.Zero) }
    var viewport by remember { mutableStateOf(AtlasViewport(TripAtlasGeometry.project(13.75, 100.5), 5.0)) }
    var selection by remember { mutableStateOf(pins.firstOrNull()?.second?.id) }
    var offline by remember { mutableStateOf<AtlasOfflineMap?>(null) }
    var offlineMode by remember { mutableStateOf(false) }
    var archiveVersion by remember { mutableStateOf(0) }
    var importing by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var sourceReady by remember { mutableStateOf(false) }

    fun fit() {
        viewport = TripAtlasGeometry.fit(points, size.width, size.height, tilePixels, with(density) { 56.dp.toPx().toDouble() })
        if (offlineMode) offline?.let { viewport = viewport.copy(zoom = viewport.zoom.coerceIn(it.minZoom.toDouble(), it.maxZoom.toDouble())) }
    }
    fun zoom(factor: Double, x: Double = size.width / 2.0, y: Double = size.height / 2.0, dx: Double = 0.0, dy: Double = 0.0) {
        viewport = TripAtlasGeometry.transform(viewport, size.width, size.height, tilePixels, x, y, dx, dy, factor)
        if (offlineMode) offline?.let { viewport = viewport.copy(zoom = viewport.zoom.coerceIn(it.minZoom.toDouble(), it.maxZoom.toDouble())) }
    }

    LaunchedEffect(repository) {
        offline = withContext(Dispatchers.IO) { repository.trimCache(); repository.offlineMap() }
        offlineMode = offline != null
        sourceReady = true
    }
    LaunchedEffect(points, size, sourceReady) { if (size != IntSize.Zero) fit() }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            importing = true
            message = null
            try {
                offline = withContext(Dispatchers.IO) { repository.import(uri) }
                archiveVersion++
                offlineMode = true
                fit()
                message = "Offline map saved on this phone."
            } catch (error: Exception) {
                message = error.message?.take(180) ?: "Could not import this map. Choose raster MBTiles."
            } finally {
                importing = false
            }
        }
    }
    val placements = remember(viewport, size, tilePixels) { TripAtlasGeometry.tiles(viewport, size.width, size.height, tilePixels) }
    val keys = placements.map { it.tile }.toSet()
    var images by remember(offlineMode, offline, archiveVersion) { mutableStateOf<Map<AtlasTile, ImageBitmap>>(emptyMap()) }
    var loading by remember { mutableStateOf(false) }
    LaunchedEffect(keys, offlineMode, offline, archiveVersion, sourceReady, importing) {
        if (!sourceReady || importing) return@LaunchedEffect
        images = images.filterKeys { it in keys }
        loading = true
        val gate = Semaphore(2)
        try {
            kotlinx.coroutines.coroutineScope {
                keys.filter { it !in images }.forEach { tile ->
                    launch {
                        gate.withPermit {
                            val bitmap = withContext(Dispatchers.IO) { repository.load(tile, if (offlineMode) offline else null) }
                            ensureActive()
                            if (bitmap != null) images = images + (tile to bitmap.asImageBitmap())
                        }
                    }
                }
            }
        } finally { loading = false }
    }
    val selected = pins.firstOrNull { it.second.id == selection } ?: pins.firstOrNull()
    val colors = MaterialTheme.colorScheme
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Trip map", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        Text("${pins.size} of ${stops.size} stops · north up", style = MaterialTheme.typography.labelSmall)
                    }
                    TextButton(onClick = { fit() }) { Text("Fit") }
                    TextButton(onClick = onClose) { Text("Close") }
                }
                Box(Modifier.weight(1f).fillMaxWidth().clipToBounds().background(colors.surfaceVariant)
                    .onSizeChanged { size = it }) {
                    Canvas(Modifier.fillMaxSize()
                        .semantics { contentDescription = "Geographic trip map. Drag to pan, pinch or use zoom buttons. Numbered stops are selectable." }
                        .pointerInput(points, size, tilePixels) {
                            detectTransformGestures { focus, pan, scale, _ -> zoom(scale.toDouble(), focus.x.toDouble(), focus.y.toDouble(), pan.x.toDouble(), pan.y.toDouble()) }
                        }
                        .pointerInput(size, tilePixels) { detectTapGestures(onDoubleTap = { zoom(2.0, it.x.toDouble(), it.y.toDouble()) }) }) {
                        placements.forEach { placement ->
                            val offset = Offset(placement.left, placement.top)
                            images[placement.tile]?.let { bitmap ->
                                drawImage(bitmap, dstOffset = IntOffset(placement.left.roundToInt(), placement.top.roundToInt()),
                                    dstSize = IntSize(ceil(placement.size).toInt(), ceil(placement.size).toInt()))
                            } ?: run {
                                drawRect(colors.outline.copy(alpha = .12f), offset, androidx.compose.ui.geometry.Size(placement.size, placement.size), style = androidx.compose.ui.graphics.drawscope.Stroke(1f))
                            }
                        }
                        val positions = points.map { TripAtlasGeometry.screen(it, viewport, size.width, size.height, tilePixels) }
                        positions.zipWithNext { a, b ->
                            if (kotlin.math.abs(a.x - b.x) < TripAtlasGeometry.worldSize(viewport, tilePixels) / 2) {
                                drawLine(colors.surface, Offset(a.x.toFloat(), a.y.toFloat()), Offset(b.x.toFloat(), b.y.toFloat()), 6.dp.toPx(), StrokeCap.Round)
                                drawLine(colors.primary, Offset(a.x.toFloat(), a.y.toFloat()), Offset(b.x.toFloat(), b.y.toFloat()), 3.dp.toPx(), StrokeCap.Round)
                            }
                        }
                    }
                    pins.forEachIndexed { index, (number, stop) ->
                        val point = TripAtlasGeometry.screen(points[index], viewport, size.width, size.height, tilePixels)
                        val selectedPin = stop.id == selected?.second?.id
                        val radius = with(density) { 24.dp.toPx() }
                        if (point.x.toFloat() in -radius..(size.width + radius) && point.y.toFloat() in -radius..(size.height + radius)) {
                            Box(Modifier.offset { IntOffset((point.x - radius).roundToInt(), (point.y - radius).roundToInt()) }.size(48.dp)
                                .semantics { contentDescription = "Stop $number, ${stop.name}${if (stop.skipped) ", skipped" else if (stop.isVisited) ", visited" else ""}" }
                                .clickable { selection = stop.id }, contentAlignment = Alignment.Center) {
                                Surface(Modifier.size(if (selectedPin) 38.dp else 32.dp), shape = CircleShape,
                                    color = if (selectedPin) colors.tertiary else colors.primary,
                                    contentColor = if (selectedPin) colors.onTertiary else colors.onPrimary,
                                    shadowElevation = 3.dp) {
                                    Box(contentAlignment = Alignment.Center) { Text(number.toString(), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge) }
                                }
                            }
                        }
                    }
                    Column(Modifier.align(Alignment.TopEnd).padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilledTonalButton(onClick = { zoom(2.0) }, modifier = Modifier.semantics { contentDescription = "Zoom in" }) { Text("+") }
                        FilledTonalButton(onClick = { zoom(.5) }, modifier = Modifier.semantics { contentDescription = "Zoom out" }) { Text("−") }
                    }
                    Surface(Modifier.align(Alignment.BottomStart).padding(8.dp), color = colors.surface.copy(alpha = .95f), shape = MaterialTheme.shapes.small) {
                        Text(when {
                            importing -> "Importing offline map…"
                            loading -> "Loading map…"
                            images.isEmpty() && offlineMode -> "No offline tiles here · pan, zoom or switch Online"
                            images.isEmpty() -> "Basemap unavailable · trip coordinates remain visible"
                            offlineMode -> offline?.name ?: "Offline map"
                            else -> "Online map · straight lines between stops"
                        }, Modifier.padding(8.dp), style = MaterialTheme.typography.labelSmall)
                    }
                }
                Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
                    selected?.let { (number, stop) ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("$number · ${stop.name}", maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Bold)
                                Text(listOfNotNull(stop.dayLabel, if (stop.skipped) "Skipped" else if (stop.isVisited) "Visited" else null).joinToString(" · "), style = MaterialTheme.typography.labelSmall)
                            }
                            TextButton(onClick = { onSelect(stop) }) { Text("View stop") }
                        }
                    } ?: Text("Add coordinates to a stop to place it on the map.", style = MaterialTheme.typography.bodySmall)
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { offlineMode = false }, enabled = offlineMode && !importing) { Text("Online") }
                        TextButton(onClick = { offlineMode = true; fit() }, enabled = offline != null && !offlineMode && !importing) { Text("Offline") }
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = { picker.launch(arrayOf("*/*")) }, enabled = !importing) { Text("Import MBTiles") }
                    }
                    message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    Text("Offline: import a raster MBTiles file from a provider that allows offline use.", style = MaterialTheme.typography.labelSmall)
                    if (offlineMode) {
                        Text(offline?.attribution.orEmpty(), style = MaterialTheme.typography.labelSmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    } else {
                        Text("© OpenStreetMap contributors", style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.clickable { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, "https://www.openstreetmap.org/copyright".toUri())) } }.padding(vertical = 6.dp))
                    }
                }
            }
        }
    }
}
