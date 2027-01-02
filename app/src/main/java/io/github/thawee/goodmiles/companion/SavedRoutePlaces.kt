package io.github.thawee.goodmiles.companion

import kotlin.math.*

internal data class SavedRoutePlace(val place: PlacesProfile, val beforeStopId: Long, val distanceKm: Double, val alreadyInTrip: Boolean)

/** Distance from local places to the available route geometry, not a road detour estimate. */
internal fun savedPlacesAlongRoute(places: List<PlacesProfile>, stops: List<TripStopModel>, legs: Map<Long, DriveLeg>, radiusKm: Double = 10.0): List<SavedRoutePlace> {
    require(radiusKm.isFinite() && radiusKm >= 0)
    val active = stops.filterNot { it.skipped }
    val paths = active.drop(1).mapNotNull { stop -> legs[stop.id]?.path?.takeIf { it.size >= 2 }?.let { stop.id to it } }
    return places.distinctBy { it.id }.mapNotNull { place ->
        val lat = place.latitude?.takeIf { it.isFinite() && it in -90.0..90.0 } ?: return@mapNotNull null
        val lon = place.longitude?.takeIf { it.isFinite() && it in -180.0..180.0 } ?: return@mapNotNull null
        val point = RoutePoint(lat, lon)
        val nearest = paths.map { (id, path) -> id to (1 until path.size).minOf { routeSegmentDistanceKm(point, path[it - 1], path[it]) } }
            .minByOrNull { it.second } ?: return@mapNotNull null
        if (nearest.second > radiusKm) return@mapNotNull null
        val exists = active.any { it.name.equals(place.name, ignoreCase = true) && it.point()?.km(point)?.let { distance -> distance <= 0.05 } == true }
        SavedRoutePlace(place, nearest.first, nearest.second, exists)
    }.sortedWith(compareBy<SavedRoutePlace> { active.indexOfFirst { stop -> stop.id == it.beforeStopId } }.thenBy { it.distanceKm }.thenBy { it.place.name })
}

/** Shortest spherical distance to a segment, including endpoint and date-line cases. */
internal fun routeSegmentDistanceKm(point: RoutePoint, from: RoutePoint, to: RoutePoint): Double {
    val earthKm = 6371.0
    val segment = from.km(to) / earthKm
    if (segment < 1e-12) return point.km(from)
    fun bearing(a: RoutePoint, b: RoutePoint): Double {
        val latA = Math.toRadians(a.lat)
        val latB = Math.toRadians(b.lat)
        val lon = Math.toRadians(b.lon - a.lon)
        return atan2(sin(lon) * cos(latB), cos(latA) * sin(latB) - sin(latA) * cos(latB) * cos(lon))
    }
    val distance = from.km(point) / earthKm
    val angle = bearing(from, point) - bearing(from, to)
    val along = atan2(sin(distance) * cos(angle), cos(distance))
    return when {
        along <= 0 -> point.km(from)
        along >= segment -> point.km(to)
        else -> abs(asin((sin(distance) * sin(angle)).coerceIn(-1.0, 1.0))) * earthKm
    }
}
