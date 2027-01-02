package io.github.thawee.goodmiles.companion

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

@Composable
private fun rememberDriveSetting(key: String, fallback: String = ""): MutableState<String> {
    val prefs = PhoneBackupStore(LocalContext.current).phone
    val state = remember { mutableStateOf(prefs.getString(key, fallback).orEmpty()) }
    LaunchedEffect(state.value) { prefs.edit { putString(key, state.value) } }
    return state
}

private fun Context.openPlannerLink(url: String) {
    runCatching { startActivity(Intent(Intent.ACTION_VIEW, url.toUri())) }
        .onFailure { Toast.makeText(this, "No app could open this link.", Toast.LENGTH_SHORT).show() }
}

// Keep results while the user compares Days with Budget or Weather. A new geometry
// gets its own state, so an earlier request cannot overwrite the updated route.
internal class DriveSession {
    var roads by mutableStateOf<Map<Long, DriveLeg>?>(null)
    var selected by mutableStateOf<Long?>(null)
    var fraction by mutableFloatStateOf(0.5f)
    var category by mutableStateOf("Camp")
    var imported by mutableStateOf<List<RouteFeature>>(emptyList())
}

@Composable
internal fun DrivePlanner(plan: TripPlanModel, diesel: RouteDieselEstimate?, session: DriveSession, savedPlaces: List<PlacesProfile> = emptyList(), update: (TripPlanModel, String?) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val stops = plan.stops.filterNot { it.skipped }
    var roads by session::roads
    var loading by remember(session) { mutableStateOf(false) }
    var failed by remember(session) { mutableStateOf(false) }
    var speed by rememberDriveSetting("drive_kmh", "60")
    var limit by rememberDriveSetting("drive_limit", "5")
    val kmh = speed.toDoubleOrNull()?.takeIf { it in 1.0..130.0 }
    val hours = limit.toDoubleOrNull()?.takeIf { it in 0.25..24.0 }
    val legs = roads ?: estimatedLegs(stops, kmh ?: 60.0)
    val days = drivingDays(stops, legs, hours ?: 5.0)
    var moving by remember(plan) { mutableStateOf<TripStopModel?>(null) }
    var selected by session::selected
    var fraction by session::fraction
    var category by session::category
    SectionCard("Driving plan") {
        if (stops.isEmpty()) Text("Add your starting point and destination in Route.")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(1f)) { PlanField(speed, "Average km/h") { speed = it } }
            Box(Modifier.weight(1f)) { PlanField(limit, "Hours per day") { limit = it } }
        }
        if (kmh == null || hours == null) Text("Use 1–130 km/h and 0.25–24 hours. Invalid values use 60 km/h or 5 hours.")
        Text(if (roads == null) "Offline estimate · straight distance × 1.25 at ${kmh ?: 60.0} km/h" else "OSRM · car routing without live traffic or van restrictions")
        Text("From the first stop. Each leg counts toward its arrival day. Breaks excluded.")
        if (stops.size >= 2) {
            if (stops.size <= 25 && stops.all { it.hasCoordinates }) {
                Text("Road estimates send stop coordinates to FOSSGIS, which logs requests.", style = MaterialTheme.typography.bodySmall)
                OutlinedButton({
                    loading = true
                    failed = false
                    scope.launch {
                        val result = withContext(Dispatchers.IO) { runCatching { RouteServices.route(stops) }.getOrNull() }
                        roads = result
                        failed = result == null
                        loading = false
                    }
                }, enabled = !loading) { Text(if (loading) "Calculating…" else "Calculate by road") }
                if (failed) Text("Road service unavailable or route too large. Showing offline estimates.")
                TextButton({ context.openPlannerLink("https://www.openstreetmap.org/fixthemap") }) {
                    Text("© OpenStreetMap contributors · Fix the map")
                }
            } else Text("Road routing needs 2–25 stops with GPS. Split long routes into trips.")
        }
    }
    days.forEach { day ->
        SectionCard(day.label ?: "Unscheduled", "${day.km.roundToInt()} km · ${driveTime(day.hours)}") {
            if (day.incomplete) Text("Partial total · missing GPS on a leg")
            diesel?.let {
                val cost = day.km / it.kmPerLitreUsed * it.dieselPriceThb
                Text("Diesel ≈ ฿${cost.roundToInt()} at %.1f km/L".format(it.kmPerLitreUsed))
            }
            val fees = day.stops.mapNotNull { it.feeBaht }
            if (fees.isNotEmpty()) Text("Recorded fees · ฿${fees.sum().roundToInt()}")
            day.stops.forEach { stop ->
                val leg = legs[stop.id]
                Row {
                    Column(Modifier.weight(1f)) {
                        Text(stop.name, style = MaterialTheme.typography.titleMedium)
                        if (leg != null) Text("${leg.km.roundToInt()} km · ${driveTime(leg.hours)}")
                        stop.arrival?.let { Text("Arrival · $it") }
                    }
                    TextButton({ moving = stop }) { Text("Move") }
                }
            }
            day.overnight?.let { (id, part) ->
                val stop = stops.first { it.id == id }
                Text("Over your daily limit. Look for an overnight stop before ${stop.name}.")
                OutlinedButton({ selected = id; fraction = part.toFloat(); category = "Camp" }) { Text("Find a camp near ${driveTime(hours ?: 5.0)}") }
                if (selected == id && category == "Camp") Text("Camp search set below · ${(part * 100).roundToInt()}% along this leg")
            }
        }
    }
    moving?.let { stop ->
        var day by remember(stop) { mutableStateOf(stop.dayLabel.orEmpty()) }
        AlertDialog(onDismissRequest = { moving = null }, title = { Text("Move ${stop.name}") }, text = {
            Column {
                PlannerChips(days.mapNotNull { it.label }, day) { day = it }
                PlanField(day, "Day 2, date or blank for unscheduled") { day = it }
                Text("Moves to the end of that day. A new day goes at the end of the route.")
            }
        }, confirmButton = { TextButton({ update(plan.schedule(stop.id, day.trim().ifBlank { null }), null); moving = null }) { Text("Move") } },
            dismissButton = { TextButton({ moving = null }) { Text("Cancel") } })
    }
    SectionCard("Your places along the route") {
        val nearby by produceState<List<SavedRoutePlace>?>(null, savedPlaces, stops, legs) {
            value = null
            value = withContext(Dispatchers.Default) { savedPlacesAlongRoute(savedPlaces, stops, legs) }
        }
        val matches = nearby.orEmpty()
        var shown by remember(matches) { mutableIntStateOf(30) }
        Text("Saved GPS places within 10 km of ${if (roads == null) "straight lines between stops" else "the loaded car route"}. Works offline; distances are not driving detours.", style = MaterialTheme.typography.bodySmall)
        if (nearby == null) Text("Checking saved places…")
        else if (matches.isEmpty()) Text(if (legs.isEmpty()) "Add at least two stops with GPS to find places along the route." else "No saved GPS places within 10 km. Save places in Your places first.")
        else Text("${matches.size} saved places near this route")
        matches.take(shown).forEach { match ->
            val destination = stops.firstOrNull { it.id == match.beforeStopId } ?: return@forEach
            Text(match.place.name, style = MaterialTheme.typography.titleSmall)
            Text("${match.place.kind} · ${"%.1f".format(java.util.Locale.US, match.distanceKm)} km from route · before ${destination.name}", style = MaterialTheme.typography.bodySmall)
            TextButton({
                match.place.asFeature()?.let { feature ->
                    update(plan.insertStops(listOf(feature.stop(destination.dayLabel)), plan.stops.indexOf(destination)), "Added ${match.place.name} before ${destination.name}. Check access and the driving detour.")
                }
            }, enabled = !match.alreadyInTrip) { Text(if (match.alreadyInTrip) "Already in trip" else "Add to trip") }
        }
        if (matches.size > shown) TextButton({ shown += 30 }) { Text("Show more saved places") }
    }
    if (legs.isNotEmpty()) {
        val to = stops.firstOrNull { it.id == selected } ?: stops.first { it.id in legs }
        val choices = stops.mapIndexedNotNull { index, stop -> if (stop.id in legs) "${index + 1} · ${stop.name}" to stop else null }
        SectionCard("Along the route") {
            PlannerChips(choices.map { it.first }, choices.first { it.second == to }.first) { label ->
                selected = choices.first { it.first == label }.second.id
                fraction = 0.5f
            }
            Text("${stops[stops.indexOf(to)-1].name} → ${to.name}")
            Slider(fraction, { fraction = it })
            val leg = legs.getValue(to.id)
            val center = remember(leg, fraction) { leg.along(fraction.toDouble()) }
            Text("${(leg.km * fraction).roundToInt()} km along ${if (roads == null) "a straight-line approximation" else "the car route"}")
            PlannerChips(listOf("Camp", "Fuel", "Food", "Attractions", "Limits"), category) { category = it }
            NearbyPlaces(center, category, session, savedPlaces) { feature ->
                update(plan.insertStops(listOf(feature.stop(to.dayLabel)), plan.stops.indexOf(to)), "Added before ${to.name}. Review day assignments.")
            }
        }
    }
    SectionCard("Plan with passengers") {
        Text("Share stop names, coordinates, types and days. Passengers can review and add stops in Roam, then share their changes back. Skipped stops and private fields stay here.")
        val payload = remember(plan) { itineraryShare(plan) }
        val allowed = payload.length <= 250000 && stops.size <= 500
        if (!allowed) Text("Split the route into smaller trips before sharing.")
        Button({
            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, payload)
            runCatching { context.startActivity(Intent.createChooser(send, "Share itinerary")) }
                .onFailure { Toast.makeText(context, "Couldn’t open the share menu.", Toast.LENGTH_SHORT).show() }
        }, enabled = stops.isNotEmpty() && allowed) { Text("Share itinerary") }
    }
}

@Composable
private fun NearbyPlaces(center: RoutePoint, category: String, session: DriveSession, savedPlaces: List<PlacesProfile>, add: (RouteFeature) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var endpoint by rememberDriveSetting("overpass_endpoint")
    var height by rememberDriveSetting("van_height")
    var width by rememberDriveSetting("van_width")
    val kind = if (category == "Attractions") "place" else category.lowercase()
    val query = RouteServices.query(center, kind)
    var settings by remember { mutableStateOf(false) }
    var imported by session::imported
    var remote by remember(query, endpoint) { mutableStateOf<List<RouteFeature>>(emptyList()) }
    var message by remember(query, endpoint) { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    val saved = remember(savedPlaces) { savedPlaces.mapNotNull { it.asFeature() } }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            loading = true
            scope.launch {
                val result = withContext(Dispatchers.IO) {
                    runCatching { RouteServices.parseFeatures(context.contentResolver.openInputStream(uri)!!.use(RouteServices::read)) }.getOrNull()
                }
                if (result != null) imported = result
                message = if (result == null) "Couldn’t read Overpass JSON (4 MiB maximum)." else "Loaded ${result.size} features for this view."
                loading = false
            }
        }
    }
    val h = height.toDoubleOrNull()?.takeIf { it in 0.1..10.0 }
    val w = width.toDoubleOrNull()?.takeIf { it in 0.1..10.0 }
    val restrictions = kind == "limits"
    if (restrictions) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(1f)) { PlanField(height, "Height · m") { height = it } }
            Box(Modifier.weight(1f)) { PlanField(width, "Width · m") { width = it } }
        }
        if (h == null || w == null) Text("Enter loaded van dimensions in metres for comparisons.")
        if (imported.isEmpty() && remote.isEmpty()) Text("Open OpenStreetMap data below to load local restrictions.")
        Text("Nearby tags only. They may refer to another road or be incomplete. Check signs, access and clearance before driving.")
    }
    val radius = if (restrictions) 0.75 else 5.0
    val matches = (saved + imported + remote).filter { if (restrictions) it.limits.isNotEmpty() else it.kind == kind }
        .distinct().map { it to center.km(it.point) }.filter { it.second <= radius }.sortedBy { it.second }
    Text("${matches.size} within $radius km · saved places and loaded data")
    if (!restrictions) {
        val term = when (kind) { "camp" -> "campgrounds"; "fuel" -> "gas stations"; "food" -> "restaurants"; else -> "tourist attractions" }
        TextButton({
            val q = Uri.encode("$term near ${center.lat},${center.lon}")
            context.openPlannerLink("https://www.google.com/maps/search/?api=1&query=$q")
        }) { Text("Search Google Maps · share a place back") }
    }
    TextButton({ settings = !settings }) { Text("OpenStreetMap data · © OpenStreetMap contributors") }
    if (settings) {
        Text("Load Overpass JSON for this view or send the selected point and category to your own Overpass service.")
        OutlinedButton({ picker.launch(arrayOf("*/*")) }, enabled = !loading) { Text("Open Overpass JSON") }
        PlanField(endpoint, "HTTPS interpreter URL") { endpoint = it.trim() }
        OutlinedButton({
            val url = endpoint
            loading = true
            scope.launch {
                val result = withContext(Dispatchers.IO) { runCatching { RouteServices.search(url, query) }.getOrNull() }
                remote = result.orEmpty()
                message = if (result == null) "Search failed. Check your endpoint and connection." else "Search complete."
                loading = false
            }
        }, enabled = !loading && endpoint.startsWith("https://")) { Text("Search this area") }
    }
    if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (message.isNotEmpty()) Text(message)
    matches.take(12).forEach { (feature, distance) ->
        HorizontalDivider()
        Text("%s · %.1f km".format(feature.name, distance), style = MaterialTheme.typography.titleMedium)
        if (feature.details.isNotBlank()) Text(feature.details)
        feature.checks(h, w).forEach { Text(it, color = MaterialTheme.colorScheme.error) }
        if (!restrictions) OutlinedButton({ add(feature) }) { Text("Add before destination") }
    }
    if (matches.size > 12) Text("Showing the 12 closest results.")
}
