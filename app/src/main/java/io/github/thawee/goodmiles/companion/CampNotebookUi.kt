package io.github.thawee.goodmiles.companion

import android.content.Intent
import android.net.Uri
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
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

private val NoteOkGreen = Color(0xFF22C55E)
private val NoteWarnAmber = Color(0xFFF59E0B)

@Composable
fun TripForecastAndDieselCard(
    tripPlan: TripPlanModel,
    estimate: RouteDieselEstimate?,
    dieselPriceThb: Double,
    onDieselPriceChange: (Double) -> Unit,
    forecasts: Map<Long, StopForecast>,
    loadingForecasts: Boolean,
    onFetchForecasts: () -> Unit,
    startDate: String = "",
) {
    var priceText by remember(dieselPriceThb) { mutableStateOf(String.format(Locale.US, "%.1f", dieselPriceThb)) }
    val gpsStops = remember(tripPlan.stops) { tripPlan.stops.filter { !it.skipped && it.hasCoordinates } }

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
                    "ARRIVAL WEATHER, PM2.5 & DIESEL",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    if (estimate?.fromMeasuredEconomy == true) "VAN KM/L" else "H-1 PRESET",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (estimate?.fromMeasuredEconomy == true) NoteOkGreen else NoteWarnAmber,
                    modifier =
                        Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                            .padding(horizontal = 7.dp, vertical = 2.dp),
                )
            }
            Spacer(Modifier.height(8.dp))

            if (estimate != null) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Column {
                        Text("~%,d km".format(Locale.US, estimate.roadDistanceKm), fontSize = 19.sp, fontWeight = FontWeight.Bold)
                        Text(if (estimate.fromRoadRoute) "OSRM" else "Offline est.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Column {
                        Text("${String.format(Locale.US, "%.1f", estimate.litresNeeded)} L", fontSize = 19.sp, fontWeight = FontWeight.Bold)
                        Text("@ ${String.format(Locale.US, "%.1f", estimate.kmPerLitreUsed)} km/L", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Column {
                        Text("฿%,d".format(Locale.US, estimate.estimatedCostThb), fontSize = 19.sp, fontWeight = FontWeight.Bold, color = NoteOkGreen)
                        Text("Diesel est.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Column {
                        Text(
                            if (estimate.refuelStopsNeeded == 0) "1 full tank" else "${estimate.refuelStopsNeeded} stop(s)",
                            fontSize = 19.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (estimate.refuelStopsNeeded > 0) NoteWarnAmber else NoteOkGreen,
                        )
                        Text("${estimate.tankLitresUsed}L tank", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = priceText,
                        onValueChange = { raw ->
                            priceText = raw.filter { it.isDigit() || it == '.' }
                            priceText.toDoubleOrNull()?.takeIf { it in 10.0..150.0 }?.let(onDieselPriceChange)
                        },
                        label = { Text("Diesel THB/L") },
                        singleLine = true,
                        modifier = Modifier.weight(0.45f),
                    )
                    Text(
                        if (estimate.refuelStopsNeeded == 0) {
                            "Fits inside one full ${estimate.tankLitresUsed} L tank with 15% safety reserve."
                        } else {
                            "Plan at least ${estimate.refuelStopsNeeded} refuel stop(s) along the route (15% tank reserve)."
                        },
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(0.55f),
                    )
                }
            } else {
                Text(
                    "Add 2+ trip stops with GPS coordinates (or 1 stop + your parked van pin) to estimate road distance, diesel litres, Baht budget, and refuel stops.",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (gpsStops.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                OutlinedButton(
                    onClick = onFetchForecasts,
                    enabled = !loadingForecasts,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        if (loadingForecasts) {
                            "Fetching Current & Arrival Weather…"
                        } else if (forecasts.isEmpty()) {
                            "Check Current & Arrival Weather (${gpsStops.size} GPS stop(s))"
                        } else {
                            "Refresh Stop Weather & PM2.5"
                        },
                    )
                }
                if (forecasts.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    gpsStops.forEach { stop ->
                        val fc = forecasts[stop.id] ?: return@forEach
                        Column(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 3.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant)
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(stop.name, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                                Text(
                                    "${fc.lowC.roundToInt()}° / ${fc.highC.roundToInt()}°C",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 16.sp,
                                )
                            }
                            val rainText = "Reported rain ${fc.rainMm24h} mm"
                            val windText = fc.maxWindMs?.let { "Peak wind ${it.roundToInt()} m/s" } ?: "Wind unavailable"
                            val pmText = fc.pm25UgM3?.let { "Current PM2.5 ${it.roundToInt()} µg/m³" } ?: "Current PM2.5 unavailable"
                            Text(
                                "Current forecast · next 24h · $rainText · $windText\n$pmText",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            val timeFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm XXX '['VV']'")
                            val plannedAt = TripForecaster.resolveArrival(stop, startDate).plannedAt
                            Text(
                                plannedAt?.let { "Planned arrival ${it.format(timeFormat)} (phone time zone)" } ?: "Planned arrival",
                                modifier = Modifier.padding(top = 6.dp),
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 12.sp,
                            )
                            val arrival = fc.arrival
                            if (arrival != null) {
                                Text(
                                    "MET near arrival: ${arrival.temperatureC.roundToInt()}°C · " +
                                        (arrival.windMs?.let { "wind ${it.roundToInt()} m/s" } ?: "wind unavailable"),
                                    fontSize = 13.sp,
                                )
                                Text(
                                    listOfNotNull(
                                        arrival.humidityPercent?.let { "Humidity ${it.roundToInt()}%" },
                                        arrival.cloudPercent?.let { "Cloud ${it.roundToInt()}%" },
                                        arrival.rainMm?.let { "Rain $it mm / next ${arrival.rainHours}h" } ?: "Rain unavailable",
                                    ).joinToString(" · ") + "\nForecast point ${arrival.forecastAt.format(timeFormat)}",
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            } else {
                                Text(fc.arrivalMessage, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Text(
                                "Camp suitability factors",
                                modifier = Modifier.padding(top = 6.dp),
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 12.sp,
                            )
                            Text(
                                TripForecaster.campSuitabilityFactors(fc).joinToString("\n") { "• $it" },
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                "Fetched ${fc.fetchedAt.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))} · MET Norway / Open-Meteo air quality",
                                modifier = Modifier.padding(top = 4.dp),
                                fontSize = 10.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun HomePackingChecklistCard(
    packing: PackingChecklistModel,
    onUpdate: (PackingChecklistModel) -> Unit,
) {
    var editing by remember { mutableStateOf(false) }
    var newItem by remember { mutableStateOf("") }
    val total = packing.items.size
    val done = packing.packedCount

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
                    "HOME PRE-TRIP PACKING LIST",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    "$done / $total PACKED",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (total > 0 && done == total) NoteOkGreen else MaterialTheme.colorScheme.primary,
                    modifier =
                        Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                            .padding(horizontal = 7.dp, vertical = 2.dp),
                )
            }
            if (total > 0) {
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(
                    progress = { done.toFloat() / total.toFloat() },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Spacer(Modifier.height(6.dp))
            packing.items.forEach { item ->
                val checked = item in packing.packed
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .clickable { onUpdate(packing.toggle(item)) }
                            .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = checked, onCheckedChange = { onUpdate(packing.toggle(item)) })
                    Text(
                        item,
                        fontSize = 14.sp,
                        color = if (checked) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    if (editing) {
                        TextButton(onClick = { onUpdate(packing.removeItem(item)) }) {
                            Text("×", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
            if (editing) {
                Spacer(Modifier.height(6.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = newItem,
                        onValueChange = { newItem = it },
                        label = { Text("Add packing item") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    Button(
                        onClick = {
                            onUpdate(packing.addItem(newItem))
                            newItem = ""
                        },
                        enabled = newItem.isNotBlank(),
                    ) { Text("Add") }
                }
            }
            Spacer(Modifier.height(4.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = { editing = !editing }) {
                    Text(if (editing) "Done Editing" else "Customize List", fontSize = 12.sp)
                }
                if (done > 0) {
                    TextButton(onClick = { onUpdate(packing.resetPacked()) }) {
                        Text("Reset for New Trip", fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CampsiteDiaryCard(
    entries: List<CampsiteDiaryEntry>,
    onAddBlank: () -> Unit,
    onEditEntry: (CampsiteDiaryEntry) -> Unit,
    onDeleteEntry: (Long) -> Unit,
) {
    val context = LocalContext.current
    var search by remember { mutableStateOf("") }
    val history = remember(entries) { entries.groupBy { it.visitKey() } }
    val filtered = remember(entries, search) {
        val q = search.trim().lowercase()
        if (q.isEmpty()) {
            entries
        } else {
            entries.filter { e ->
                e.name.lowercase().contains(q) ||
                    e.notes.lowercase().contains(q) ||
                    e.tags.any { it.label.lowercase().contains(q) }
            }
        }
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
                    "PERSONAL CAMPSITE DIARY & RATINGS",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    "${entries.size} SAVED",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    color = NoteOkGreen,
                    modifier =
                        Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                            .padding(horizontal = 7.dp, vertical = 2.dp),
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                "Build your own offline Thailand campervan guidebook — rate visited stops for quietness, shade, 4G signal, shore power, and nightly fees.",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (entries.size >= 3) {
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    label = { Text("Search your campsite notes or tags…") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (filtered.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                filtered.sortedWith(compareByDescending<CampsiteDiaryEntry> { it.date }.thenByDescending { it.id }).forEach { entry ->
                    Column(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                .clickable { onEditEntry(entry) }
                                .padding(10.dp),
                    ) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(entry.name, fontWeight = FontWeight.Bold, fontSize = 15.sp, modifier = Modifier.weight(1f))
                            Text("★".repeat(entry.rating) + "☆".repeat(5 - entry.rating), color = NoteWarnAmber, fontSize = 14.sp)
                        }
                        val visits = history.getValue(entry.visitKey())
                        if (visits.size > 1) {
                            Text("%d visits · %.1f/5 average".format(Locale.US, visits.size, visits.map { it.rating }.average()), fontSize = 12.sp)
                        }
                        val sub =
                            listOfNotNull(
                                entry.date,
                                entry.pricePerNightThb?.let { if (it == 0) "Free" else "฿$it/night" },
                            ).joinToString(" · ")
                        Text(sub, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (entry.tags.isNotEmpty()) {
                            Spacer(Modifier.height(4.dp))
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                entry.tags.forEach { tag ->
                                    Text(
                                        tag.label,
                                        fontSize = 11.sp,
                                        color = NoteOkGreen,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            }
                        }
                        if (entry.notes.isNotBlank()) {
                            Spacer(Modifier.height(4.dp))
                            Text(entry.notes, fontSize = 13.sp)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (entry.latitude != null && entry.longitude != null) {
                                TextButton(
                                    onClick = {
                                        val uri = Uri.parse("geo:${entry.latitude},${entry.longitude}?q=${entry.latitude},${entry.longitude}(${Uri.encode(entry.name)})")
                                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, uri)) }
                                    },
                                ) { Text("Maps", fontSize = 12.sp) }
                            }
                            TextButton(onClick = {
                                onEditEntry(entry.copy(id = System.currentTimeMillis(), date = LocalDate.now().toString(),
                                    notes = "", linkedStopId = null))
                            }) { Text("Revisit", fontSize = 12.sp) }
                            TextButton(onClick = { onDeleteEntry(entry.id) }) {
                                Text("Delete", fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = onAddBlank, modifier = Modifier.fillMaxWidth()) {
                Text("Add Campsite Note / Rating")
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CampsiteDiaryEditorDialog(
    initial: CampsiteDiaryEntry,
    onSave: (CampsiteDiaryEntry) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember(initial.id) { mutableStateOf(initial.name) }
    var rating by remember(initial.id) { mutableIntStateOf(initial.rating) }
    var priceText by remember(initial.id) { mutableStateOf(initial.pricePerNightThb?.toString().orEmpty()) }
    var tags by remember(initial.id) { mutableStateOf(initial.tags) }
    var notes by remember(initial.id) { mutableStateOf(initial.notes) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Campsite Diary") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Campsite name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Rating:", fontSize = 13.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        (1..5).forEach { star ->
                            Text(
                                text = if (star <= rating) "★" else "☆",
                                fontSize = 26.sp,
                                color = NoteWarnAmber,
                                modifier = Modifier.clickable { rating = star }.padding(horizontal = 2.dp),
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = priceText,
                    onValueChange = { priceText = it.filter(Char::isDigit) },
                    label = { Text("Fee per night in THB (0 = free)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    CampsiteTag.entries.forEach { tag ->
                        val sel = tag in tags
                        Text(
                            text = tag.label,
                            fontSize = 12.sp,
                            fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal,
                            color = if (sel) Color.White else MaterialTheme.colorScheme.onSurface,
                            modifier =
                                Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (sel) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.surfaceVariant)
                                    .clickable { tags = if (sel) tags - tag else tags + tag }
                                    .padding(horizontal = 10.dp, vertical = 5.dp),
                        )
                    }
                }
                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    label = { Text("Notes (best pitch, water tap, gate hours…)") },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSave(
                        initial.copy(
                            name = name.trim().ifEmpty { "Campsite" },
                            date = initial.date.ifBlank { LocalDate.now().toString() },
                            rating = rating,
                            pricePerNightThb = priceText.toIntOrNull(),
                            tags = tags,
                            notes = notes.trim(),
                        ),
                    )
                },
                enabled = name.isNotBlank(),
            ) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}
