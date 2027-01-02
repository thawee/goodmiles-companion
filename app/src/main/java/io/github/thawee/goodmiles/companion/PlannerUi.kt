package io.github.thawee.goodmiles.companion

import android.content.Intent
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.roundToInt

@Composable
internal fun JournalTabIcon() {
    val color = LocalContentColor.current
    Canvas(Modifier.size(22.dp)) {
        drawRect(color, Offset(3.dp.toPx(), 2.dp.toPx()), androidx.compose.ui.geometry.Size(16.dp.toPx(), 18.dp.toPx()), style = Stroke(2.dp.toPx()))
        listOf(7, 11, 15).forEach { drawLine(color, Offset(7.dp.toPx(), it.dp.toPx()), Offset(15.dp.toPx(), it.dp.toPx()), 1.6.dp.toPx()) }
    }
}

@Composable
internal fun PlannerChips(options: List<String>, selected: String, select: (String) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        options.forEach { FilterChip(selected == it, { select(it) }, { Text(it.replaceFirstChar(Char::uppercase)) }) }
    }
}

@Composable
internal fun PlanField(value: String, label: String, change: (String) -> Unit) {
    OutlinedTextField(value, change, label = { Text(label) }, singleLine = true, modifier = Modifier.fillMaxWidth())
}

@Composable
internal fun PlannerToday(plan: TripPlanModel, library: PlannerLibrary, connected: Boolean, onTrips: () -> Unit, onLevel: () -> Unit) {
    val next = plan.nextStop
    val camp = plan.pendingStops.firstOrNull { it.kind == "camp" }
    SectionCard(plan.title, "${plan.visitedStops.size} / ${plan.stops.size}") {
        if (plan.stops.isNotEmpty()) LinearProgressIndicator(
            progress = { plan.visitedStops.size.toFloat() / plan.stops.size }, modifier = Modifier.fillMaxWidth())
        Text(when {
            next != null -> listOfNotNull(next.dayLabel ?: "Next", next.name, next.arrival).joinToString(" · ")
            plan.stops.isEmpty() -> "Choose your first stop in Explore or plan a route in Trips."
            else -> "No remaining stops · ${plan.skippedStops.size} skipped"
        }, style = MaterialTheme.typography.titleMedium)
        if (camp != null) Text("Next camp · ${camp.name} ${camp.arrival.orEmpty()}")
        Text("${plan.packed.size} of ${plan.packing.size} packed · " + when {
            library.review != null -> "Review Cabin changes"
            !library.saved -> "Saving…"
            connected && !library.trusted -> "Enable sync in Trips"
            !connected -> if (library.active.dirty) "Waiting for Cabin" else "Offline"
            else -> library.message
        }, style = MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onTrips) { Text(if (library.review != null) "Review trips" else "Open trip") }
            OutlinedButton(onClick = onLevel) { Text("Leveler") }
        }
    }
}

@Composable
internal fun PlannerConnection(library: PlannerLibrary, url: String, connected: Boolean) {
    val row = library.active
    if (!library.trusted && connected) {
        SectionCard("Link this Cabin?") {
            Text("Allow ${CompanionHelpers.shortHostLabel(url)} to sync the active route, booking notes, packing and arrivals while Roam is open.")
            if (pairedTripUrl(url) != null) {
                Button({ library.setTrust(url, true) }, enabled = library.saved) { Text("Send to Cabin") }
            } else Text("Pair with the QR code from Cabin’s Phone Remote.")
        }
        return
    }
    val review = library.review
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(when {
                !library.saved -> "Saving on phone…"
                !connected -> if (row.dirty) "Waiting for Cabin" else "Available offline"
                library.busy -> "Checking Cabin…"
                else -> library.message
            }, style = MaterialTheme.typography.labelLarge)
            if (row.synced > 0) Text("Last sync · " + CompanionHelpers.relativeTimeLabel(row.synced), style = MaterialTheme.typography.bodySmall)
        }
        if (library.trusted) {
            TextButton({ library.sync(url, manual = true) }, enabled = connected && library.saved && !library.busy) { Text(if (row.dirty) "Send to Cabin" else "Sync now") }
            TextButton({ library.setTrust(url, false) }, enabled = !library.busy) { Text("Pause") }
        }
    }
    if (review != null) SectionCard("Choose the itinerary to keep") {
        for ((source, plan) in listOf("Phone" to row.plan(), "Cabin" to review.remote.plan)) {
            Text("$source · ${plan.title}", fontWeight = FontWeight.Bold)
            Text("${countLabel(plan.stops.size, "stop")} · ${plan.visitedStops.size} visited · ${plan.packed.size} packed")
            val other = if (source == "Phone") review.remote.plan else row.plan()
            val byId = other.stops.associateBy { it.id }
            plan.stops.forEachIndexed { index, stop ->
                if (stop != byId[stop.id] || other.stops.getOrNull(index)?.id != stop.id) {
                    Text(listOfNotNull("${index + 1}. ${stop.name}", stop.dayLabel, stop.kind,
                        if (stop.skipped) "Skipped" else if (stop.isVisited) "Visited" else "Pending",
                        if (stop.hasCoordinates) "${stop.latitude}, ${stop.longitude}" else null,
                        stop.arrival, stop.feeBaht?.let { "฿$it" }, stop.note, stop.campInfo, stop.url
                    ).joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                }
            }
            if (plan.packing != other.packing || plan.packed != other.packed) {
                Text(plan.packing.joinToString { if (it in plan.packed) "✓ $it" else "○ $it" })
            }
        }
        Text("Use phone replaces Cabin’s trip. Use Cabin keeps a draft of your phone edits.")
        if (!review.remote.supportsRevision) Text("Older Cabin · manual sync only. New fields and packing may be unavailable.")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (phone in listOf(true, false)) OutlinedButton(
                { library.sync(url, true, review, phone) }, enabled = connected && !library.busy && library.saved,
            ) { Text(if (phone) "Use phone" else "Use Cabin") }
        }
    }
}

@Composable
internal fun TripPicker(library: PlannerLibrary) {
    val row = library.current
    val plan = remember(row.json) { row.plan() }
    var dialog by remember { mutableStateOf("") }
    SectionCard(plan.title, row.state.uppercase()) {
        if (row.start.isNotBlank()) Text("${row.start}  —  ${row.end}")
        Row {
            TextButton({ dialog = "Trips" }) { Text("All (${library.rows.size})") }
            TextButton({ dialog = "New trip" }) { Text("+ New trip") }
            TextButton({ dialog = "Edit trip" }) { Text("Edit") }
        }
        if (row.state != "Active") {
            Text("Only ${library.active.plan().title} is linked to Cabin.", style = MaterialTheme.typography.bodySmall)
            Button({ dialog = "Activate" }) { Text("Make active") }
        }
    }
    when (dialog) {
        "Trips" -> AlertDialog(onDismissRequest = { dialog = "" }, title = { Text("Your trips") }, text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                library.rows.sortedBy { if (it.state == "Active") "" else it.state + it.start }.forEach {
                    val item = it.plan()
                    Column(Modifier.fillMaxWidth().clickable { library.selected = it.id; dialog = "" }.padding(vertical = 12.dp)) {
                        Text(item.title, fontWeight = FontWeight.Bold)
                        Text("${it.state} · ${countLabel(item.stops.size, "stop")}  ${it.start}")
                    }
                    HorizontalDivider()
                }
            }
        }, confirmButton = { TextButton({ dialog = "" }) { Text("Close") } })
        "Activate" -> AlertDialog(onDismissRequest = { dialog = "" }, title = { Text("Start ${plan.title}?") },
            text = { Text("Choose what to do with ${library.active.plan().title}. You can still open it later.") },
            confirmButton = { Button({ library.activate(row, true); dialog = "" }) { Text("Complete previous") } },
            dismissButton = { TextButton({ library.activate(row); dialog = "" }) { Text("Keep as draft") } })
        "New trip", "Edit trip" -> {
            val create = dialog == "New trip"
            var title by remember { mutableStateOf(if (create) "" else plan.title) }
            var start by remember { mutableStateOf(if (create) "" else row.start) }
            var end by remember { mutableStateOf(if (create) "" else row.end) }
            var state by remember { mutableStateOf(if (create) "Draft" else row.state) }
            val datesOk = start.isBlank() && end.isBlank() || runCatching { LocalDate.parse(start) <= LocalDate.parse(end) }.getOrDefault(false)
            AlertDialog(onDismissRequest = { dialog = "" }, title = { Text(dialog) }, text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    PlanField(title, "Trip name") { title = it }
                    PlanField(start, "Start · YYYY-MM-DD") { start = it }
                    PlanField(end, "End · YYYY-MM-DD") { end = it }
                    if (!datesOk) Text("Enter both dates in order or leave both blank.", color = MaterialTheme.colorScheme.error)
                    if (state != "Active") PlannerChips(listOf("Draft", "Upcoming", "Completed"), state) { state = it }
                }
            }, confirmButton = {
                Button({
                    val result = if (create) newTrip(title.trim(), state) else if (title.trim() == plan.title) row else row.edit(plan.withTitle(title.trim()))
                    val next = result.copy(start = start.trim(), end = end.trim(), state = state)
                    if (create) library.add(next) else library.update(next)
                    dialog = ""
                }, enabled = title.isNotBlank() && datesOk) { Text("Save") }
            }, dismissButton = { TextButton({ dialog = "" }) { Text("Cancel") } })
        }
    }
}

internal fun tripSpend(row: PlannerTrip, log: PhoneVanLogbook): Long? {
    if (row.start.isBlank() || row.end.isBlank()) return null
    fun inside(date: String) = date in row.start..row.end
    return log.fillUps.filter { inside(it.date) }.sumOf { it.costThb?.toLong() ?: 0L } +
        log.expenses.filter { inside(it.date) }.sumOf { it.amountThb.toLong() }
}

internal fun daysLeft(amount: Double?, daily: Double?, capacity: Double? = null): Double? {
    if (amount == null || daily == null || !daily.isFinite() || daily <= 0 || !amount.isFinite() || amount < 0) return null
    return if (capacity == null) amount / daily else if (amount <= 100) capacity * amount / 100 / daily else null
}

@Composable
internal fun TripBudget(library: PlannerLibrary, plan: TripPlanModel, log: PhoneVanLogbook, route: RouteDieselEstimate?) {
    val row = library.current
    val spend = tripSpend(row, log)
    val fees = plan.stops.filterNot { it.skipped }.sumOf { it.feeBaht ?: 0.0 }
    val labels = listOf("Budget · ฿", "12 V house · charge %", "House use · Ah/day", "24 V A/C · charge %", "A/C use · Ah/day", "Water left · L", "Water use · L/day")
    val keys = listOf("budget", "house", "houseUse", "ac", "acUse", "water", "waterUse")
    val values = remember(row.id, row.supplies, row.budget) {
        val data = SimpleJson.parseObject(row.supplies)
        keys.mapIndexed { i, key -> if (i == 0) row.budget.takeIf { it > 0 }?.toString().orEmpty() else data.str(key).orEmpty() }.toMutableStateList()
    }
    val valid = values.indices.all { i -> values[i].isBlank() || values[i].toDoubleOrNull()?.let {
        it.isFinite() && it >= 0 && (i !in listOf(1, 3) || it <= 100) && (i !in listOf(2, 4, 6) || it > 0)
    } == true }
    val days = runCatching { ChronoUnit.DAYS.between(LocalDate.parse(row.start), LocalDate.parse(row.end)) + 1 }.getOrNull()
    SectionCard("Trip budget", "THB") {
        Text("Stop fees · ฿${fees.roundToInt()}")
        Text(if (route != null) "Diesel + fees · about ฿${(fees + route.estimatedCostThb).roundToInt()}" else "Add GPS points to estimate diesel.")
        route?.let {
            val source = when {
                it.fromRoadRoute -> "OSRM from first stop"
                it.includesParkedPin -> "Offline estimate from parked van"
                else -> "Offline estimate from first stop"
            }
            Text("${it.roadDistanceKm} km · $source", style = MaterialTheme.typography.bodySmall)
        }
        if (spend != null) {
            Text("All fuel and expenses logged on these dates · ฿$spend")
            if (row.budget > 0) Text("Remaining · ฿${(row.budget - spend).roundToInt()}")
        } else Text("Set trip dates to total My Van fuel and expenses.")
        PlanField(values[0], labels[0]) { values[0] = it }
        Text("Off-grid time", style = MaterialTheme.typography.titleMedium)
        Text("Manual estimates using 120 Ah house and 312 Ah A/C. Assumes constant use, no charging and no reserve.")
        for (i in listOf(1, 3, 5)) {
            PlanField(values[i], labels[i]) { values[i] = it }
            PlanField(values[i+1], labels[i+1]) { values[i+1] = it }
            val estimate = daysLeft(values[i].toDoubleOrNull(), values[i+1].toDoubleOrNull(), when (i) { 1 -> 120.0; 3 -> 312.0; else -> null })
            if (estimate != null) {
                Text("About %.1f days to empty".format(estimate), fontWeight = FontWeight.Bold)
                if (days != null && estimate < days) Text(if (i == 5) "Plan a water refill." else "Plan a charging stop.")
            }
        }
        if (!valid) Text("Use positive daily amounts and charge from 0 to 100%.", color = MaterialTheme.colorScheme.error)
        Button({
            library.update(row.copy(budget = values[0].toDoubleOrNull() ?: 0.0, supplies = SimpleJson.encode(keys.drop(1).zip(values.drop(1)).toMap())))
        }, enabled = valid) { Text("Save budget and supplies") }
    }
}

@Composable
internal fun TripSummary(row: PlannerTrip, plan: TripPlanModel, log: PhoneVanLogbook) {
    val context = LocalContext.current
    val summary = buildString {
        appendLine(plan.title)
        if (row.start.isNotEmpty()) appendLine("${row.start} — ${row.end}")
        appendLine("${plan.visitedStops.size} visited · ${plan.skippedStops.size} skipped · ${plan.visitedStops.count { it.kind == "camp" }} camps")
        tripSpend(row, log)?.let { appendLine("Fuel and expenses logged on trip dates · ฿$it") }
        append(plan.visitedStops.joinToString(" → ") { it.name })
    }
    SectionCard("Travel summary") {
        Text(summary)
        OutlinedButton({
            val intent = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, summary)
            runCatching { context.startActivity(Intent.createChooser(intent, "Share trip summary")) }
        }) { Text("Share summary") }
    }
}
