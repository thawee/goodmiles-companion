package io.github.thawee.goodmiles.companion

import kotlin.math.roundToInt

internal fun TripPlanModel.dropStop(id: Long, delta: Int): TripPlanModel {
    val from = stops.indexOfFirst { it.id == id }
    if (from < 0) return this
    val target = stops.getOrNull(from + delta) ?: return this
    val moved = moveStop(id, delta)
    return moved.copy(stops = moved.stops.map { if (it.id == id) it.copy(dayLabel = target.dayLabel) else it })
}

internal fun TripPlanModel.schedule(id: Long, day: String?): TripPlanModel {
    val stop = stops.find { it.id == id } ?: return this
    if (stop.dayLabel == day) return this
    val rest = stops.filterNot { it.id == id }.toMutableList()
    val last = rest.indexOfLast { it.dayLabel == day }
    rest.add(if (last < 0) rest.size else last + 1, stop.copy(dayLabel = day))
    return copy(stops = rest, updatedAtMs = System.currentTimeMillis())
}

internal data class RoutePoint(val lat: Double, val lon: Double) {
    init { require(lat in -90.0..90.0 && lon in -180.0..180.0) }
    fun km(to: RoutePoint) = TripForecaster.haversineKm(lat, lon, to.lat, to.lon)
    fun toward(to: RoutePoint, fraction: Double): RoutePoint {
        val delta = (to.lon - lon + 540) % 360 - 180
        return RoutePoint(lat + (to.lat - lat) * fraction, (lon + delta * fraction + 540) % 360 - 180)
    }
}

internal fun TripStopModel.point() = if (hasCoordinates) RoutePoint(latitude!!, longitude!!) else null

internal data class DriveLeg(val km: Double, val hours: Double, val path: List<RoutePoint>) {
    fun along(fraction: Double): RoutePoint {
        val lengths = path.zipWithNext { a, b -> a.km(b) }
        var remaining = lengths.sum() * fraction.coerceIn(0.0, 1.0)
        lengths.forEachIndexed { i, length ->
            if (remaining <= length && length > 0) return path[i].toward(path[i+1], remaining / length)
            remaining -= length
        }
        return path.last()
    }
}

internal data class DriveDay(val label: String?, val stops: List<TripStopModel>, val km: Double, val hours: Double,
    val incomplete: Boolean, val overnight: Pair<Long, Double>?)

internal fun estimatedLegs(stops: List<TripStopModel>, speed: Double): Map<Long, DriveLeg> {
    require(speed.isFinite() && speed > 0)
    return buildMap {
        stops.zipWithNext().forEach { (from, to) ->
            val a = from.point() ?: return@forEach
            val b = to.point() ?: return@forEach
            val km = a.km(b) * 1.25
            put(to.id, DriveLeg(km, km / speed, listOf(a, b)))
        }
    }
}

// Attribute each leg to the destination day, including the morning departure from the previous camp.
internal fun drivingDays(stops: List<TripStopModel>, legs: Map<Long, DriveLeg>, limit: Double): List<DriveDay> {
    return stops.groupBy { it.dayLabel }.map { (label, group) ->
        var km = 0.0
        var hours = 0.0
        var missing = false
        var overnight: Pair<Long, Double>? = null
        group.forEach { stop ->
            val leg = legs[stop.id]
            if (leg == null) {
                if (stop != stops.first() || !stop.hasCoordinates) missing = true
            } else {
                if (!missing && overnight == null && hours + leg.hours > limit) {
                    overnight = stop.id to ((limit - hours) / leg.hours).coerceIn(0.0, 1.0)
                }
                km += leg.km
                hours += leg.hours
            }
        }
        DriveDay(label, group, km, hours, missing, overnight)
    }
}

internal fun driveTime(hours: Double): String {
    val minutes = (hours * 60).roundToInt()
    return "${minutes / 60}h ${minutes % 60}m"
}
