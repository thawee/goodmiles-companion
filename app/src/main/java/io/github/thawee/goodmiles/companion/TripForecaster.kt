package io.github.thawee.goodmiles.companion

import java.net.HttpURLConnection
import java.net.URI
import java.util.Locale
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

data class RouteDieselEstimate(
    val gpsStopCount: Int,
    val roadDistanceKm: Int,
    val kmPerLitreUsed: Double,
    val tankLitresUsed: Int,
    val dieselPriceThb: Double,
    val litresNeeded: Double,
    val estimatedCostThb: Int,
    val refuelStopsNeeded: Int,
    val fromMeasuredEconomy: Boolean,
)

data class StopForecast(
    val stopId: Long,
    val lowC: Double,
    val highC: Double,
    val rainMm24h: Double,
    val maxWindMs: Double?,
    val pm25UgM3: Double?,
    val fetchedAt: java.time.LocalDateTime = java.time.LocalDateTime.now(),
)

/**
 * Couch trip planner math & weather/PM2.5 forecaster:
 * - Estimates realistic road distance (1.25x Haversine winding-road multiplier), diesel litres, Baht budget,
 *   and refuel stops needed (with 15% tank reserve) from your van's real km/L.
 * - Fetches keyless 24h overnight low/high °C, rain (mm), wind, and PM2.5 (µg/m³) for planned GPS stops.
 */
object TripForecaster {
    private const val ROAD_WINDING_FACTOR = 1.25
    private const val DEFAULT_H1_KML = 9.5
    private const val DEFAULT_H1_TANK_L = 75
    private const val USABLE_TANK_SHARE = 0.85

    fun haversineKm(
        lat1: Double,
        lon1: Double,
        lat2: Double,
        lon2: Double,
    ): Double {
        val r = 6371.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a =
            sin(dLat / 2).pow(2.0) +
                cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2.0)
        return 2.0 * r * atan2(sqrt(a), sqrt((1.0 - a).coerceAtLeast(0.0)))
    }

    fun estimateRouteDiesel(
        plan: TripPlanModel,
        startPin: ParkedRemote?,
        vehicle: GoodmilesVehicleSummary?,
        dieselPriceThb: Double = 33.0,
    ): RouteDieselEstimate? {
        val activeStops = plan.stops.filterNot { it.skipped }
        if (activeStops.any { !it.hasCoordinates }) return null
        val points =
            buildList {
                if (startPin != null && plan.visitedStops.isEmpty()) {
                    add(startPin.latitude to startPin.longitude)
                }
                activeStops.forEach { s -> add(s.latitude!! to s.longitude!!) }
            }
        if (points.size < 2) return null

        var straightKm = 0.0
        for (i in 0 until points.lastIndex) {
            straightKm += haversineKm(points[i].first, points[i].second, points[i + 1].first, points[i + 1].second)
        }
        val roadKm = (straightKm * ROAD_WINDING_FACTOR).roundToInt().coerceAtLeast(1)
        val measuredKml = vehicle?.avgKmPerLitre?.takeIf { it in 2.0..40.0 }
        val kml = measuredKml ?: DEFAULT_H1_KML
        val tank = vehicle?.tankLitres?.takeIf { it in 20..300 } ?: DEFAULT_H1_TANK_L
        val price = dieselPriceThb.takeIf { it > 0.0 } ?: 33.0
        val litres = roadKm / kml
        val costThb = (litres * price).roundToInt()
        val usableLitresPerTank = (tank * USABLE_TANK_SHARE).coerceAtLeast(15.0)
        // Starting full: 0 stops if litres <= 1 usable tank, 1 stop if 1..2 usable tanks, etc.
        val refuelStops = ((litres - 0.01) / usableLitresPerTank).toInt().coerceAtLeast(0)

        return RouteDieselEstimate(
            gpsStopCount = activeStops.size,
            roadDistanceKm = roadKm,
            kmPerLitreUsed = kml,
            tankLitresUsed = tank,
            dieselPriceThb = price,
            litresNeeded = (litres * 10.0).roundToInt() / 10.0,
            estimatedCostThb = costThb,
            refuelStopsNeeded = refuelStops,
            fromMeasuredEconomy = measuredKml != null,
        )
    }

    @Suppress("UNCHECKED_CAST")
    fun fetchStopForecast(stop: TripStopModel): StopForecast? {
        if (!stop.hasCoordinates) return null
        val lat = String.format(Locale.US, "%.4f", stop.latitude!!)
        val lon = String.format(Locale.US, "%.4f", stop.longitude!!)

        val metRaw =
            runCatching {
                httpGet(
                    url = "https://api.met.no/weatherapi/locationforecast/2.0/compact?lat=$lat&lon=$lon",
                    userAgent = "GoodmilesCompanion/${BuildConfig.VERSION_NAME} (github.com/thawee/goodmiles-companion)",
                )
            }.getOrNull() ?: return null

        val parsedWeather = parseMetCompact24h(stop.id, metRaw) ?: return null

        val pm25 =
            runCatching {
                val aqRaw =
                    httpGet(
                        url = "https://air-quality-api.open-meteo.com/v1/air-quality?latitude=$lat&longitude=$lon&current=pm2_5",
                        userAgent = "GoodmilesCompanion/${BuildConfig.VERSION_NAME}",
                    )
                SimpleJson.parseObject(aqRaw).obj("current")?.doubleVal("pm2_5")
            }.getOrNull()

        return parsedWeather.copy(pm25UgM3 = pm25)
    }

    @Suppress("UNCHECKED_CAST")
    fun parseMetCompact24h(
        stopId: Long,
        metJson: String,
    ): StopForecast? =
        runCatching {
            val series =
                SimpleJson
                    .parseObject(metJson)
                    .obj("properties")
                    ?.arr("timeseries")
                    ?.mapNotNull { it as? Map<String, Any?> }
                    ?.take(24)
                    .orEmpty()
            if (series.isEmpty()) return null
            var minTemp = Double.POSITIVE_INFINITY
            var maxTemp = Double.NEGATIVE_INFINITY
            var totalRain = 0.0
            var peakWind = 0.0
            var hasWind = false

            for (entry in series) {
                val data = entry.obj("data") ?: continue
                val details = data.obj("instant")?.obj("details")
                val temp = details?.doubleVal("air_temperature")
                if (temp != null) {
                    if (temp < minTemp) minTemp = temp
                    if (temp > maxTemp) maxTemp = temp
                }
                val wind = details?.doubleVal("wind_speed")
                if (wind != null) {
                    hasWind = true
                    if (wind > peakWind) peakWind = wind
                }
                val rain1h = data.obj("next_1_hours")?.obj("details")?.doubleVal("precipitation_amount")
                val rain6h = data.obj("next_6_hours")?.obj("details")?.doubleVal("precipitation_amount")
                totalRain += rain1h ?: ((rain6h ?: 0.0) / 6.0)
            }
            if (!minTemp.isFinite()) return null
            StopForecast(
                stopId = stopId,
                lowC = (minTemp * 10.0).roundToInt() / 10.0,
                highC = (maxTemp * 10.0).roundToInt() / 10.0,
                rainMm24h = (totalRain * 10.0).roundToInt() / 10.0,
                maxWindMs = if (hasWind) (peakWind * 10.0).roundToInt() / 10.0 else null,
                pm25UgM3 = null,
            )
        }.getOrNull()

    private fun httpGet(
        url: String,
        userAgent: String,
    ): String {
        val conn = URI(url).toURL().openConnection() as HttpURLConnection
        conn.connectTimeout = 5_000
        conn.readTimeout = 6_000
        conn.setRequestProperty("User-Agent", userAgent)
        try {
            val code = conn.responseCode
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.readText().orEmpty()
            require(code in 200..299) { "HTTP $code" }
            return text
        } finally {
            conn.disconnect()
        }
    }
}
