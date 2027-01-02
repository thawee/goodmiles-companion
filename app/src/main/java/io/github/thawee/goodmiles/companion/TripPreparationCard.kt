package io.github.thawee.goodmiles.companion

import android.util.AtomicFile
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun TripPreparationCard(
    plan: TripPlanModel,
    pin: ParkedRemote?,
    vehicle: GoodmilesVehicleSummary?,
    live: GoodmilesRemote?,
    packing: PackingChecklistModel,
    dirty: Boolean,
    price: Double,
    forecasts: Map<Long, StopForecast>,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val file = remember(plan.tripId) {
        val key = java.util.UUID.nameUUIDFromBytes(plan.tripId.toByteArray())
        AtomicFile(File(context.filesDir, "offline-trip-$key.txt"))
    }
    var saved by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(true) }
    var expanded by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    LaunchedEffect(file) {
        saved = withContext(Dispatchers.IO) {
            try { file.readFully().decodeToString() } catch (_: IOException) { null }
        }
        busy = false
    }
    val route = remember(plan, pin, vehicle, price) { TripForecaster.estimateRouteDiesel(plan, pin, vehicle, price) }
    val remaining = remember(plan, pin, route) {
        val lastVisit = plan.visitedStops.maxByOrNull { it.visitedAtMs!! }
        when {
            lastVisit == null -> route?.roadDistanceKm
            plan.pendingStops.isEmpty() -> 0
            !lastVisit.hasCoordinates -> null
            else -> TripForecaster.estimateRouteDiesel(
                plan.copy(stops = listOf(lastVisit) + plan.pendingStops), null, vehicle, price,
            )?.roadDistanceKm
        }
    }
    val checks = tripChecks(vehicle, live, remaining, plan, packing, dirty)
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Before departure", style = MaterialTheme.typography.titleMedium)
            Text("Review the latest logged mileage and download maps in your navigation app.")
            Text(if (forecasts.isEmpty()) "Refresh Weather before saving to include forecasts." else "Downloaded forecasts will be included in the saved sheet.")
            checks.forEach { Text("• $it", style = MaterialTheme.typography.bodyMedium) }
            OutlinedButton(
                enabled = !busy && plan.stops.any { !it.skipped },
                onClick = {
                    val sheet = offlineTripSheet(plan, route, checks, packing, forecasts = forecasts)
                    busy = true
                    scope.launch {
                        error = !withContext(Dispatchers.IO) {
                            try {
                                val out = file.startWrite()
                                try {
                                    out.write(sheet.encodeToByteArray())
                                    file.finishWrite(out)
                                } catch (e: IOException) {
                                    file.failWrite(out)
                                    throw e
                                }
                                file.readFully().decodeToString() == sheet
                            } catch (_: IOException) { false }
                        }
                        if (!error) {
                            saved = sheet
                            expanded = true
                        }
                        busy = false
                    }
                },
            ) { Text(if (saved == null) "Save offline trip sheet" else "Replace offline trip sheet") }
            if (error) Text("Could not save this trip. Check phone storage.", color = MaterialTheme.colorScheme.error)
            saved?.let { sheet ->
                TextButton(onClick = { expanded = !expanded }) {
                    Text(if (expanded) "Hide saved sheet" else "Open saved sheet · ${sheet.substringBefore('\n')}")
                }
                if (expanded) SelectionContainer { Text(sheet) }
            }
        }
    }
}
