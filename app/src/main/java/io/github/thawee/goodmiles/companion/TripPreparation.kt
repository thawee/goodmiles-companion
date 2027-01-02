package io.github.thawee.goodmiles.companion

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

internal fun tripChecks(
    vehicle: GoodmilesVehicleSummary?,
    live: GoodmilesRemote?,
    routeKm: Int?,
    plan: TripPlanModel,
    packing: PackingChecklistModel,
    dirty: Boolean,
    today: LocalDate = LocalDate.now(),
): List<String> = buildList {
    if (dirty) add("Send the latest plan to Cabin.")
    val missing = plan.stops.filterNot { it.skipped || it.hasCoordinates }
    if (missing.isNotEmpty()) add("Missing GPS coordinates: " + missing.joinToString { it.name })
    if (routeKm == null) add("Route distance unavailable. Check mileage manually.")
    if (packing.packedCount < packing.items.size) add("Packing: ${packing.items.size - packing.packedCount} remaining.")
    if (live?.connection != "connected") add("No live engine data. Check Goodmiles before leaving.")
    live?.dtcCodes?.takeIf { it.isNotEmpty() }?.let { add("Engine codes: " + it.joinToString()) }
    live?.nextService?.let { add(it) }
    live?.expiringPaper?.let { add(it) }
    if (vehicle == null) add("Sync vehicle records to check service intervals and documents.")
    if (vehicle != null && vehicle.services.none { it.kmLeft != null }) add("No mileage intervals available. Check service history.")
    if (vehicle != null && vehicle.papers.isEmpty()) add("No vehicle documents on file. Check expiry dates.")
    for (service in vehicle?.services.orEmpty()) {
        val km = service.kmLeft
        val dueDate = service.everyMonths?.let { months ->
            runCatching { LocalDate.parse(service.lastDate).plusMonths(months.toLong()) }.getOrNull()
        }
        when {
            km != null && km <= 0 -> add("${service.name} is due by mileage.")
            dueDate != null && !dueDate.isAfter(today) -> add("${service.name} was due on $dueDate.")
            km != null && routeKm != null && km <= routeKm -> add("${service.name} due in $km km during the route.")
        }
    }
    for (paper in vehicle?.papers.orEmpty()) {
        val expiry = paper.expiryDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        when {
            expiry == null -> add("Check the expiry date for ${paper.title}.")
            expiry < today -> add("${paper.title} expired on $expiry.")
            expiry <= today.plusDays(paper.soonDays.toLong()) -> add("${paper.title} expires on $expiry.")
        }
    }
    if (routeKm != null) {
        val range = live?.rangeKm
        when {
            range == null -> add("Current range unavailable. Check the fuel gauge and plan fuel stops.")
            range < routeKm -> add("Plan fuel stops. Estimated range at logged mileage is $range km.")
        }
    }
}

internal fun offlineTripSheet(
    plan: TripPlanModel,
    route: RouteDieselEstimate?,
    checks: List<String>,
    packing: PackingChecklistModel,
    savedAt: LocalDateTime = LocalDateTime.now(),
    forecasts: Map<Long, StopForecast> = emptyMap(),
): String = buildString {
    appendLine(plan.title)
    appendLine("Saved " + savedAt.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")))
    route?.let { appendLine("Full itinerary estimate · ${it.roadDistanceKm} km · ฿${it.estimatedCostThb} diesel (full start)") }
    appendLine("Download the route in your map app before losing coverage.")
    plan.stops.filterNot { it.skipped }.forEachIndexed { index, stop ->
        appendLine()
        appendLine("${index + 1}. " + listOfNotNull(stop.dayLabel, stop.name).joinToString(" · "))
        appendLine(if (stop.hasCoordinates) "${stop.latitude}, ${stop.longitude}" else "GPS missing")
        listOfNotNull(stop.kind, stop.arrival, stop.feeBaht?.let { "฿$it" }, stop.note, stop.campInfo, stop.url)
            .forEach { appendLine(it) }
        forecasts[stop.id]?.let { forecast ->
            val stamp = forecast.fetchedAt.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
            appendLine("24h forecast fetched $stamp · ${forecast.lowC}–${forecast.highC} °C · ${forecast.rainMm24h} mm rain")
            forecast.maxWindMs?.let { appendLine("Wind up to $it m/s") }
            forecast.pm25UgM3?.let { appendLine("PM2.5 · $it µg/m³") }
        }
    }
    appendLine()
    appendLine("Outstanding when saved")
    checks.forEach { appendLine("• $it") }
    packing.items.filterNot { it in packing.packed }.forEach { appendLine("□ $it") }
}

internal fun CampsiteDiaryEntry.visitKey(): String =
    if (latitude != null && longitude != null) {
        "%.4f,%.4f".format(java.util.Locale.US, latitude, longitude)
    } else name.trim().lowercase()
