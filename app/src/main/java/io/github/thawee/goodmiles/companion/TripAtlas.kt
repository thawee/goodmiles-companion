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
fun TripAtlas(stops: List<TripStopModel>, onClose: () -> Unit, onSelect: (TripStopModel) -> Unit,
              savedPlaces: List<PlacesProfile> = emptyList(), onSelectPlace: ((PlacesProfile) -> Unit)? = null,
              onSavePin: ((Double, Double) -> Unit)? = null, placesOnly: Boolean = false) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val tilePixels = with(density) { 256.dp.toPx().toDouble() }
    val repository = remember(context) { TripAtlasTiles(context.applicationContext) }
    val scope = rememberCoroutineScope()
    val pins = remember(stops) { stops.mapIndexedNotNull { index, stop -> if (stop.hasCoordinates) (index + 1) to stop else null } }
    val points = remember(pins) { pins.map { TripAtlasGeometry.project(it.second.latitude!!, it.second.longitude!!) } }
    val places = remember(savedPlaces) { savedPlaces.filter { it.latitude?.let { lat -> lat.isFinite() && lat in -90.0..90.0 } == true && it.longitude?.let { lon -> lon.isFinite() && lon in -180.0..180.0 } == true } }
    val placePoints = remember(places) { places.map { TripAtlasGeometry.project(it.latitude!!, it.longitude!!) } }
    val fitPoints = remember(points, placePoints) { points + placePoints }
    var size by remember { mutableStateOf(IntSize.Zero) }
    var viewport by remember { mutableStateOf(AtlasViewport(TripAtlasGeometry.project(13.75, 100.5), 5.0)) }
    var selection by remember { mutableStateOf(pins.firstOrNull()?.second?.id) }
    var placeSelection by remember { mutableStateOf<String?>(null) }
    var pendingPin by remember { mutableStateOf<Pair<Double, Double>?>(null) }
    var offline by remember { mutableStateOf<AtlasOfflineMap?>(null) }
    var offlineMode by remember { mutableStateOf(placesOnly) }
    var archiveVersion by remember { mutableStateOf(0) }
    var importing by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var sourceReady by remember { mutableStateOf(false) }

    fun fit() {
        viewport = TripAtlasGeometry.fit(fitPoints, size.width, size.height, tilePixels, with(density) { 56.dp.toPx().toDouble() })
        if (offlineMode) offline?.let { viewport = viewport.copy(zoom = viewport.zoom.coerceIn(if (places.isEmpty()) it.minZoom.toDouble() else 1.0, it.maxZoom.toDouble())) }
    }
    fun zoom(factor: Double, x: Double = size.width / 2.0, y: Double = size.height / 2.0, dx: Double = 0.0, dy: Double = 0.0) {
        viewport = TripAtlasGeometry.transform(viewport, size.width, size.height, tilePixels, x, y, dx, dy, factor)
        if (offlineMode) offline?.let { viewport = viewport.copy(zoom = viewport.zoom.coerceIn(if (places.isEmpty()) it.minZoom.toDouble() else 1.0, it.maxZoom.toDouble())) }
    }

    LaunchedEffect(repository) {
        offline = withContext(Dispatchers.IO) { repository.trimCache(); repository.offlineMap() }
        offlineMode = placesOnly || offline != null
        sourceReady = true
    }
    LaunchedEffect(fitPoints, size, sourceReady) { if (size != IntSize.Zero) fit() }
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
                            val bitmap = withContext(Dispatchers.IO) { repository.load(tile, if (offlineMode) offline else null, allowNetwork = !offlineMode) }
                            ensureActive()
                            if (bitmap != null) images = images + (tile to bitmap.asImageBitmap())
                        }
                    }
                }
            }
        } finally { loading = false }
    }
    val selectedPlace = places.firstOrNull { it.id == placeSelection }
    val selected = if (selectedPlace != null) null else pins.firstOrNull { it.second.id == selection } ?: pins.firstOrNull()
    val colors = MaterialTheme.colorScheme
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(if (placesOnly) "Your places map" else "Trip map", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        Text(if (placesOnly) "${countLabel(places.size, "GPS place")} · north up" else "${pins.size} of ${stops.size} stops · ${places.size} saved places", style = MaterialTheme.typography.labelSmall)
                    }
                    TextButton(onClick = { fit() }) { Text("Fit") }
                    TextButton(onClick = onClose) { Text("Close") }
                }
                Box(Modifier.weight(1f).fillMaxWidth().clipToBounds().background(colors.surfaceVariant)
                    .onSizeChanged { size = it }) {
                    Canvas(Modifier.fillMaxSize()
                        .semantics { contentDescription = "Geographic map. Drag to pan, pinch or use zoom buttons. Select a numbered stop or saved place.${if (onSavePin != null) " Long press to save a place." else ""}" }
                        .pointerInput(points, size, tilePixels) {
                            detectTransformGestures { focus, pan, scale, _ -> zoom(scale.toDouble(), focus.x.toDouble(), focus.y.toDouble(), pan.x.toDouble(), pan.y.toDouble()) }
                        }
                        .pointerInput(size, tilePixels, onSavePin) { detectTapGestures(
                            onDoubleTap = { zoom(2.0, it.x.toDouble(), it.y.toDouble()) },
                            onLongPress = { if (onSavePin != null) pendingPin = TripAtlasGeometry.coordinateAt(it.x.toDouble(), it.y.toDouble(), viewport, size.width, size.height, tilePixels) }
                        ) }) {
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
                                .clickable { selection = stop.id; placeSelection = null }, contentAlignment = Alignment.Center) {
                                Surface(Modifier.size(if (selectedPin) 38.dp else 32.dp), shape = CircleShape,
                                    color = if (selectedPin) colors.tertiary else colors.primary,
                                    contentColor = if (selectedPin) colors.onTertiary else colors.onPrimary,
                                    shadowElevation = 3.dp) {
                                    Box(contentAlignment = Alignment.Center) { Text(number.toString(), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge) }
                                }
                            }
                        }
                    }
                    places.forEachIndexed { index, place ->
                        val point = TripAtlasGeometry.screen(placePoints[index], viewport, size.width, size.height, tilePixels)
                        val radius = with(density) { 24.dp.toPx() }
                        if (point.x in -radius.toDouble()..(size.width + radius).toDouble() && point.y in -radius.toDouble()..(size.height + radius).toDouble()) {
                            Box(Modifier.offset { IntOffset((point.x - radius).roundToInt(), (point.y - radius).roundToInt()) }.size(48.dp)
                                .semantics { contentDescription = "Saved place, ${place.name}" }
                                .clickable { placeSelection = place.id }, contentAlignment = Alignment.Center) {
                                Surface(Modifier.size(if (place.id == placeSelection) 36.dp else 28.dp), shape = CircleShape,
                                    color = colors.secondaryContainer, contentColor = colors.onSecondaryContainer, shadowElevation = 3.dp) {
                                    Box(contentAlignment = Alignment.Center) { Text("P", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge) }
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
                            images.isEmpty() && offlineMode -> "No offline tiles here · tap Online to load a map"
                            images.isEmpty() -> "Basemap unavailable · coordinates remain visible"
                            offlineMode -> offline?.name ?: "Offline · cached tiles"
                            else -> "Online map · straight lines between stops"
                        }, Modifier.padding(8.dp), style = MaterialTheme.typography.labelSmall)
                    }
                }
                Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
                    selectedPlace?.let { place ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(place.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Bold)
                                Text("Saved ${place.kind} · ${"%.5f".format(java.util.Locale.US, place.latitude)}, ${"%.5f".format(java.util.Locale.US, place.longitude)}", style = MaterialTheme.typography.labelSmall)
                            }
                            onSelectPlace?.let { select -> TextButton({ select(place) }) { Text("View place") } }
                        }
                    }
                    selected?.let { (number, stop) ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("$number · ${stop.name}", maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Bold)
                                Text(listOfNotNull(stop.dayLabel, if (stop.skipped) "Skipped" else if (stop.isVisited) "Visited" else null).joinToString(" · "), style = MaterialTheme.typography.labelSmall)
                            }
                            TextButton(onClick = { onSelect(stop) }) { Text("View stop") }
                        }
                    }
                    if (selected == null && selectedPlace == null) Text("${if (places.isEmpty()) "No saved GPS places yet." else "Tap a P marker to view a saved place."}${if (onSavePin != null) " Long press the map to save a pin." else ""}", style = MaterialTheme.typography.bodySmall)
                    else if (onSavePin != null) Text("Long press the map to save a pin to Your places.", style = MaterialTheme.typography.labelSmall)
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { offlineMode = false }, enabled = offlineMode && !importing) { Text("Online") }
                        TextButton(onClick = { offlineMode = true; fit() }, enabled = !offlineMode && !importing) { Text("Offline") }
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = { picker.launch(arrayOf("*/*")) }, enabled = !importing) { Text("Import MBTiles") }
                    }
                    message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    Text("Saved pins work offline. Basemap coverage needs cached tiles or an imported raster MBTiles file. Online sends visible map tile requests to OpenStreetMap.", style = MaterialTheme.typography.labelSmall)
                    if (offlineMode) {
                        Text(offline?.attribution ?: "© OpenStreetMap contributors · cached tiles may be incomplete", style = MaterialTheme.typography.labelSmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    } else {
                        Text("© OpenStreetMap contributors", style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.clickable { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, "https://www.openstreetmap.org/copyright".toUri())) } }.padding(vertical = 6.dp))
                    }
                }
            }
        }
    }
    pendingPin?.let { (lat, lon) ->
        AlertDialog(onDismissRequest = { pendingPin = null }, title = { Text("Save map pin") }, text = {
            Text("${"%.6f".format(java.util.Locale.US, lat)}, ${"%.6f".format(java.util.Locale.US, lon)}\nReview the name and campervan details in Your places before saving. Map imagery may be incomplete or outdated.")
        }, confirmButton = { TextButton({ pendingPin = null; onSavePin?.invoke(lat, lon) }) { Text("Review place") } },
            dismissButton = { TextButton({ pendingPin = null }) { Text("Cancel") } })
    }
}
