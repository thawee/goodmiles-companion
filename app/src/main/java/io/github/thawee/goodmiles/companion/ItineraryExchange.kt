package io.github.thawee.goodmiles.companion

internal class ImportRequest(
    val text: String = "",
    val label: String? = null,
    val day: String? = null,
    val kind: String? = null,
    val note: String? = null,
    val saved: TripStopModel? = null,
)

private const val PREFIX = "Goodmiles Roam itinerary • 1\n"

internal fun itineraryShare(plan: TripPlanModel): String = PREFIX + SimpleJson.encode(
    mapOf("stops" to plan.stops.filterNot { it.skipped }.map {
        mapOf("name" to it.name, "day" to it.dayLabel, "kind" to it.kind,
            "lat" to it.latitude, "lon" to it.longitude)
    })
)

internal fun parseImport(request: ImportRequest): List<TripStopModel> {
    request.saved?.let { return listOf(it.copy(visitedAtMs = null, visitedByGps = false, skipped = false)) }
    require(request.text.length <= 250000)
    if (!request.text.startsWith(PREFIX)) return TripImports.parse(request.text, request.label)
    val rows = SimpleJson.parseObject(request.text.removePrefix(PREFIX)).arr("stops")
    require(rows.size <= 500)
    return rows.mapIndexed { i, item ->
        @Suppress("UNCHECKED_CAST")
        val row = item as Map<String, Any?>
        TripStopModel(i.toLong(), requireNotNull(row.str("name")).take(160),
            dayLabel = row.str("day")?.take(60), kind = row.str("kind")?.takeIf { it in PlacesKinds },
            latitude = row.doubleVal("lat"), longitude = row.doubleVal("lon")).also {
            require(it.hasCoordinates || it.latitude == null && it.longitude == null)
        }
    }
}

internal fun duplicateStops(existing: List<TripStopModel>, incoming: List<TripStopModel>): Set<Int> {
    val seen = existing.toMutableList()
    return buildSet {
        incoming.forEachIndexed { index, place ->
            if (seen.any { other ->
                when {
                    place.hasCoordinates && other.hasCoordinates ->
                        TripForecaster.haversineKm(place.latitude!!, place.longitude!!, other.latitude!!, other.longitude!!) <= 0.025
                    place.url != null && place.url == other.url -> true
                    else -> place.name.trim().equals(other.name.trim(), ignoreCase = true) && place.url == other.url
                }
            }) add(index)
            seen += place
        }
    }
}

internal fun TripPlanModel.insertStops(items: List<TripStopModel>, at: Int = stops.size, now: Long = System.currentTimeMillis()): TripPlanModel {
    val used = stops.mapTo(hashSetOf()) { it.id }
    var id = now
    val fresh = items.map { stop ->
        while (!used.add(id)) id++
        stop.copy(id = id++)
    }
    return copy(updatedAtMs = now, stops = stops.toMutableList().apply { addAll(at, fresh) })
}
