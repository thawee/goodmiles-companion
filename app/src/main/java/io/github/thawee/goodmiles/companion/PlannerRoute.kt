package io.github.thawee.goodmiles.companion

import android.content.Intent
import androidx.core.net.toUri
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlin.math.*

internal fun routePoints(stops: List<TripStopModel>): List<Offset> {
    if (stops.isEmpty()) return emptyList()
    val origin = stops.first().longitude!!
    val scale = cos(Math.toRadians(stops.map { it.latitude!! }.average()))
    val x = stops.map { ((it.longitude!! - origin + 540) % 360 - 180) * scale }
    val y = stops.map { -it.latitude!! }
    val cx = (x.max() + x.min()) / 2
    val cy = (y.max() + y.min()) / 2
    val extent = maxOf(x.max() - x.min(), (y.max() - y.min()) * 1.6, 0.0001)
    return x.indices.map { Offset((.5 + (x[it] - cx) / extent).toFloat(), (.5 + (y[it] - cy) * 1.6 / extent).toFloat()) }
}

@Composable
private fun RouteMap(plan: TripPlanModel, selected: Long?, select: (Long) -> Unit, maps: (TripStopModel) -> Unit) {
    val context = LocalContext.current
    val pins = plan.stops.filter { it.hasCoordinates && !it.skipped }
    if (pins.isEmpty()) return
    val points = remember(pins) { routePoints(pins) }
    val color = MaterialTheme.colorScheme.primary
    val ink = MaterialTheme.colorScheme.onSurface
    val accent = MaterialTheme.colorScheme.tertiary
    SectionCard("Route overview", "${pins.size} GPS") {
        Text("North up · tap a pin · straight lines between known stops", style = MaterialTheme.typography.bodySmall)
        BoxWithConstraints(Modifier.fillMaxWidth().aspectRatio(1.6f)) {
            val width = constraints.maxWidth.toFloat()
            val height = constraints.maxHeight.toFloat()
            val padding = with(LocalDensity.current) { 22.dp.toPx() }
            val positions = points.map { Offset(padding + it.x * (width - 2*padding), padding + it.y * (height - 2*padding)) }
            Canvas(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.shapes.medium)
                .pointerInput(positions, pins) {
                    detectTapGestures { tap ->
                        val index = positions.indices.minBy { (positions[it] - tap).getDistance() }
                        select(pins[index].id)
                    }
                }) {
                for (i in 1..7) drawLine(ink.copy(alpha = .07f), Offset(i*width/8, 0f), Offset(i*width/8, height))
                for (i in 1..4) drawLine(ink.copy(alpha = .07f), Offset(0f, i*height/5), Offset(width, i*height/5))
                positions.zipWithNext { a,b -> drawLine(color, a, b, 3.dp.toPx(), StrokeCap.Round) }
                positions.forEachIndexed { i, pos ->
                    if (pins[i].id == selected) drawCircle(accent.copy(alpha = .25f), 21.dp.toPx(), pos)
                    drawCircle(if (pins[i].id == selected) accent else color, 11.dp.toPx(), pos)
                }
            }
            positions.forEachIndexed { i, pos ->
                Box(Modifier.offset(with(LocalDensity.current) { pos.x.toDp() } - 11.dp, with(LocalDensity.current) { pos.y.toDp() } - 11.dp).size(22.dp), contentAlignment = Alignment.Center) {
                    Text((plan.stops.indexOf(pins[i])+1).toString(), color = if (pins[i].id == selected) MaterialTheme.colorScheme.onTertiary else MaterialTheme.colorScheme.onPrimary, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
        val pin = pins.find { it.id == selected } ?: pins.first()
        Text(pin.name, fontWeight = FontWeight.Bold)
        Row {
            TextButton({ maps(pin) }) { Text("Open pin") }
            if (pins.size in 2..10) TextButton({
                val uri = "https://www.google.com/maps/dir/" + pins.joinToString("/") { "${it.latitude},${it.longitude}" }
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, uri.toUri())) }.onFailure { maps(pin) }
            }) { Text("Route in Maps") }
        }
    }
}

@Composable
internal fun PlannerItinerary(plan: TripPlanModel, update: (TripPlanModel, String?) -> Unit,
    maps: (TripStopModel) -> Unit, rate: (TripStopModel) -> Unit, importStops: (ImportRequest) -> Unit, places: PlacesController, add: () -> Unit) {
    var selected by remember { mutableStateOf(plan.nextStop?.id) }
    var editing by remember { mutableStateOf<TripStopModel?>(null) }
    var removing by remember { mutableStateOf<TripStopModel?>(null) }
    val dayLabels = plan.stops.map { it.dayLabel ?: "Unscheduled" }.distinct()
    var filter by remember(dayLabels) { mutableStateOf("All days") }
    val shown = if (filter == "All days") plan.stops else plan.stops.filter { (it.dayLabel ?: "Unscheduled") == filter }
    val route = plan.copy(stops = shown)
    val selectedStop = shown.find { it.id == selected } ?: route.nextStop ?: shown.firstOrNull()
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(countLabel(shown.size, "stop"), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        TextButton({ importStops(ImportRequest()) }) { Text("Import") }
        Button(add) { Text("+ Add stop") }
    }
    if (dayLabels.size > 1) PlannerChips(listOf("All days") + dayLabels, filter) { filter = it }
    var atlas by remember { mutableStateOf(false) }
    if (atlas) TripAtlas(shown, { atlas = false }, { selected = it.id; atlas = false },
        savedPlaces = places.book.places,
        onSelectPlace = { atlas = false; places.editor = it },
        onSavePin = { lat, lon -> atlas = false; places.editor = newSpot(lat, lon) })
    if (shown.any { it.hasCoordinates }) {
        OutlinedButton({ atlas = true }, Modifier.fillMaxWidth()) { Text("Full map · Offline maps") }
    }
    RouteMap(route, selectedStop?.id, { selected = it }, maps)
    SectionCard("Itinerary") {
        if (shown.isEmpty()) Text("Add a stop, import a Google Maps link or file, or choose a saved site in Explore.")
        else {
            val missing = shown.count { !it.skipped && !it.hasCoordinates }
            if (missing > 0) Text("Add GPS to ${countLabel(missing, "stop")} for distance and automatic arrival.")
            if (shown.none { it.kind == "camp" && !it.skipped }) Text("Choose a campsite in Explore for an overnight stay.")
            if (shown.size > 1 && filter == "All days") Text("Hold ≡ and drop on a stop to move it to that day.", style = MaterialTheme.typography.bodySmall)
        }
        var dragTo by remember { mutableStateOf<Long?>(null) }
        shown.forEachIndexed { index, stop ->
            key(stop.id) {
                val position = plan.stops.indexOf(stop)
                val chosen = selectedStop?.id == stop.id
                Row(Modifier.fillMaxWidth().height(68.dp).background(when {
                    dragTo == stop.id -> MaterialTheme.colorScheme.tertiaryContainer
                    chosen -> MaterialTheme.colorScheme.primaryContainer
                    else -> MaterialTheme.colorScheme.surface
                }, MaterialTheme.shapes.small).clickable { selected = stop.id }, verticalAlignment = Alignment.CenterVertically) {
                    if (filter == "All days" && shown.size > 1) Box(Modifier.size(46.dp).pointerInput(plan, index) {
                        var distance = 0f
                        var delta = 0
                        detectDragGesturesAfterLongPress(
                            onDragStart = { distance = 0f; delta = 0; selected = stop.id },
                            onDragCancel = { dragTo = null },
                            onDragEnd = {
                                dragTo = null
                                if (delta != 0) update(plan.dropStop(stop.id, delta), "Moved ${stop.name}")
                            },
                        ) { change, amount ->
                            change.consume()
                            distance += amount.y
                            delta = (distance / 68.dp.toPx()).roundToInt().coerceIn(-index, shown.lastIndex - index)
                            dragTo = shown[index + delta].id
                        }
                    }, contentAlignment = Alignment.Center) { Text("≡", style = MaterialTheme.typography.headlineSmall) }
                    Column(Modifier.weight(1f).padding(horizontal = 6.dp)) {
                        Text("${position+1}  ${stop.name}", fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(listOfNotNull(stop.dayLabel, stop.kind, stop.arrival, when {
                            stop.visitedByGps -> "GPS arrival"
                            stop.isVisited -> "Visited"
                            stop.skipped -> "Skipped"
                            stop == plan.nextStop -> "Next"
                            else -> null
                        }).joinToString(" · "), maxLines = 1, style = MaterialTheme.typography.bodySmall)
                    }
                    TextButton({ editing = stop }) { Text("Edit") }
                }
            }
        }
        selectedStop?.let { stop ->
            HorizontalDivider()
            Text(stop.name, style = MaterialTheme.typography.titleMedium)
            listOfNotNull(stop.note, stop.campInfo, stop.feeBaht?.let { "฿$it" }, stop.visitedAtMs?.let(TripPlanCodec::formatVisitedTimestamp)).forEach { Text(it) }
            Row {
                TextButton({ maps(stop) }) { Text("Maps") }
                if (stop.isVisited || stop.skipped) {
                    TextButton({ update(plan.updateStopStatus(stop.id, visited = false, skipped = false), null) }) { Text("Undo") }
                    if (stop.isVisited) TextButton({ rate(stop) }) { Text("Diary") }
                } else {
                    TextButton({ update(plan.updateStopStatus(stop.id, visited = true), "Visited ${stop.name}"); selected = null }) { Text("Visited") }
                    TextButton({ update(plan.updateStopStatus(stop.id, skipped = true), "Skipped ${stop.name}"); selected = null }) { Text("Skip") }
                }
            }
            TextButton({ importStops(ImportRequest(saved = stop)) }) { Text("Copy to trip") }
            Row {
                val index = plan.stops.indexOf(stop)
                TextButton({ update(plan.moveStop(stop.id, -1), null) }, enabled = index > 0) { Text("Earlier") }
                TextButton({ update(plan.moveStop(stop.id, 1), null) }, enabled = index < plan.stops.lastIndex) { Text("Later") }
                TextButton({ removing = stop }) { Text("Remove", color = MaterialTheme.colorScheme.error) }
            }
        }
        if (plan.visitedStops.isNotEmpty() || plan.skippedStops.isNotEmpty()) {
            TextButton({ update(plan.resetProgress(), "Progress reset") }) { Text("Reset trip progress") }
        }
    }
    removing?.let { stop ->
        AlertDialog(onDismissRequest = { removing = null }, title = { Text("Remove ${stop.name}?") },
            confirmButton = { TextButton({ update(plan.removeStop(stop.id), null); removing = null }) { Text("Remove") } },
            dismissButton = { TextButton({ removing = null }) { Text("Cancel") } })
    }
    editing?.let { stop ->
        var name by remember { mutableStateOf(stop.name) }
        var day by remember { mutableStateOf(stop.dayLabel.orEmpty()) }
        var kind by remember { mutableStateOf(stop.kind ?: "place") }
        var arrival by remember { mutableStateOf(stop.arrival.orEmpty()) }
        var note by remember { mutableStateOf(stop.note.orEmpty()) }
        var info by remember { mutableStateOf(stop.campInfo.orEmpty()) }
        var fee by remember { mutableStateOf(stop.feeBaht?.toString().orEmpty()) }
        val location = if (stop.hasCoordinates) "${stop.latitude}, ${stop.longitude}" else stop.url.orEmpty()
        var gps by remember { mutableStateOf(location) }
        val point = TripPlanCodec.extractCoordinates(gps)
        val valid = name.isNotBlank() && (fee.isBlank() || fee.toDoubleOrNull()?.let { it in 0.0..10000000.0 } == true) &&
            (gps.isBlank() || gps == location || point != null || gps.startsWith("https://"))
        AlertDialog(onDismissRequest = { editing = null }, title = { Text("Edit stop") }, text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                PlanField(name, "Place") { name = it }
                PlannerChips(PlacesKinds, kind) { kind = it }
                PlanField(day, "Day or date") { day = it }
                PlanField(gps, "Latitude, longitude or Maps link") { gps = it }
                PlanField(arrival, "Arrival · HH:mm (phone time)") { arrival = it }
                PlanField(fee, "Fee · ฿") { fee = it }
                PlanField(note, "Notes") { note = it }
                PlanField(info, "Booking, contact or access details") { info = it }
                Text("The active itinerary, including these details, syncs with paired Cabin.")
            }
        }, confirmButton = {
            Button({
                val updated = plan.stops.map { if (it.id != stop.id) it else it.copy(name = name.trim(), dayLabel = day.trim().ifBlank { null },
                    kind = kind, note = note.ifBlank { null }, arrival = arrival.ifBlank { null }, feeBaht = fee.toDoubleOrNull(),
                    campInfo = info.ifBlank { null }, latitude = if (gps == location) it.latitude else point?.first,
                    longitude = if (gps == location) it.longitude else point?.second, url = if (gps == location) it.url else gps.takeIf { it.startsWith("https://") }) }
                update(plan.copy(stops = updated, updatedAtMs = System.currentTimeMillis()), "Stop saved")
                editing = null
            }, enabled = valid && plan.stops.any { it.id == stop.id }) { Text("Save") }
        }, dismissButton = { TextButton({ editing = null }) { Text("Cancel") } })
    }
}
