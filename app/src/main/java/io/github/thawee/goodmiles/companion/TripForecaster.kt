package io.github.thawee.goodmiles.companion

import java.net.HttpURLConnection
import java.net.URI
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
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
    val fromRoadRoute: Boolean = false,
    val includesParkedPin: Boolean = false,
)

data class StopForecast(
    val stopId: Long,
    val lowC: Double,
    val highC: Double,
    val rainMm24h: Double,
    val maxWindMs: Double?,
    val pm25UgM3: Double?,
    val fetchedAt: java.time.LocalDateTime = java.time.LocalDateTime.now(),
    val arrival: ArrivalForecast? = null,
    val arrivalMessage: String = "Add a stop date and arrival time to see arrival weather.",
)

data class ArrivalForecast(
    val plannedAt: ZonedDateTime,
    val forecastAt: ZonedDateTime,
    val temperatureC: Double,
    val windMs: Double?,
    val humidityPercent: Double?,
    val cloudPercent: Double?,
    val rainMm: Double?,
    val rainHours: Int?,
)

data class ArrivalTiming(val plannedAt: ZonedDateTime? = null, val message: String = "")

data class ArrivalForecastResult(val forecast: ArrivalForecast? = null, val message: String = "")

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
        routedKm: Double? = null,
    ): RouteDieselEstimate? {
        val activeStops = plan.stops.filterNot { it.skipped }
        if (activeStops.any { !it.hasCoordinates }) return null
        val usePin = routedKm == null && startPin != null && plan.visitedStops.isEmpty()
        if (activeStops.size < (if (usePin) 1 else 2)) return null
        val roadKm = if (routedKm != null) {
            if (!routedKm.isFinite() || routedKm < 0) return null
            routedKm
        } else {
            val points = buildList {
                if (usePin) add(startPin.latitude to startPin.longitude)
                activeStops.forEach { add(it.latitude!! to it.longitude!!) }
            }
            points.zipWithNext { a, b -> haversineKm(a.first, a.second, b.first, b.second) }.sum() * ROAD_WINDING_FACTOR
        }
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
            roadDistanceKm = roadKm.roundToInt(),
            kmPerLitreUsed = kml,
            tankLitresUsed = tank,
            dieselPriceThb = price,
            litresNeeded = (litres * 10.0).roundToInt() / 10.0,
            estimatedCostThb = costThb,
            refuelStopsNeeded = refuelStops,
            fromMeasuredEconomy = measuredKml != null,
            fromRoadRoute = routedKm != null,
            includesParkedPin = usePin,
        )
    }

    @Suppress("UNCHECKED_CAST")
    fun fetchStopForecast(stop: TripStopModel, startDate: String = ""): StopForecast? {
        if (!stop.hasCoordinates) return null
        val lat = String.format(Locale.US, "%.4f", stop.latitude!!)
        val lon = String.format(Locale.US, "%.4f", stop.longitude!!)

        val metRaw =
            runCatching {
                httpGet(
                    url = "https://api.met.no/weatherapi/locationforecast/2.0/compact?lat=$lat&lon=$lon",
                    userAgent = "GoodmilesRoam/${BuildConfig.VERSION_NAME} (github.com/thawee/goodmiles-roam)",
                )
            }.getOrNull() ?: return null

        val parsedWeather = parseMetCompact24h(stop.id, metRaw) ?: return null

        val pm25 =
            runCatching {
                val aqRaw =
                    httpGet(
                        url = "https://air-quality-api.open-meteo.com/v1/air-quality?latitude=$lat&longitude=$lon&current=pm2_5",
                        userAgent = "GoodmilesRoam/${BuildConfig.VERSION_NAME}",
                    )
                SimpleJson.parseObject(aqRaw).obj("current")?.doubleVal("pm2_5")
            }.getOrNull()

        val arrival = parseMetArrival(stop, startDate, metRaw)
        return parsedWeather.copy(pm25UgM3 = pm25, arrival = arrival.forecast, arrivalMessage = arrival.message)
    }

    fun resolveArrival(
        stop: TripStopModel,
        startDate: String = "",
        zone: ZoneId = ZoneId.systemDefault(),
    ): ArrivalTiming {
        val label = stop.dayLabel?.trim().orEmpty()
        val dayNumber = Regex("Day\\s+([1-9][0-9]*)", RegexOption.IGNORE_CASE).matchEntire(label)?.groupValues?.get(1)?.toLongOrNull()
        val date = runCatching {
            when {
                Regex("\\d{4}-\\d{2}-\\d{2}").matches(label) -> LocalDate.parse(label)
                dayNumber != null && Regex("\\d{4}-\\d{2}-\\d{2}").matches(startDate.trim()) ->
                    LocalDate.parse(startDate.trim()).plusDays(dayNumber - 1)
                else -> null
            }
        }.getOrNull() ?: return ArrivalTiming(message = "Arrival weather needs an ISO stop date (YYYY-MM-DD), or Day N and an ISO trip start date.")
        val rawTime = stop.arrival?.trim().orEmpty()
        val time = runCatching {
            if (Regex("[0-2][0-9]:[0-5][0-9]").matches(rawTime)) LocalTime.parse(rawTime) else null
        }.getOrNull() ?: return ArrivalTiming(message = "Arrival weather needs a valid arrival time (HH:mm, 24-hour).")
        val local = date.atTime(time)
        if (zone.rules.getValidOffsets(local).isEmpty()) {
            return ArrivalTiming(message = "Arrival time does not exist in the phone time zone due to a clock change. Choose another time.")
        }
        return ArrivalTiming(local.atZone(zone))
    }

    @Suppress("UNCHECKED_CAST")
    fun parseMetArrival(
        stop: TripStopModel,
        startDate: String,
        metJson: String,
        zone: ZoneId = ZoneId.systemDefault(),
    ): ArrivalForecastResult {
        val timing = resolveArrival(stop, startDate, zone)
        val planned = timing.plannedAt ?: return ArrivalForecastResult(message = timing.message)
        return runCatching {
            val series = SimpleJson.parseObject(metJson).obj("properties")?.arr("timeseries").orEmpty()
                .mapNotNull { raw ->
                    val entry = raw as? Map<String, Any?> ?: return@mapNotNull null
                    val instant = runCatching { Instant.parse(entry.str("time")) }.getOrNull() ?: return@mapNotNull null
                    instant to entry
                }.sortedBy { it.first }
            val requested = planned.toInstant()
            if (series.isEmpty()) return ArrivalForecastResult(message = "Arrival weather unavailable: MET returned no timestamped forecast.")
            if (requested < series.first().first || requested > series.last().first) {
                return ArrivalForecastResult(message = "Planned arrival is outside the available MET forecast horizon. Refresh closer to arrival.")
            }
            val nearest = series.minByOrNull { Duration.between(requested, it.first).abs().seconds }!!
            if (Duration.between(requested, nearest.first).abs() > Duration.ofHours(3)) {
                return ArrivalForecastResult(message = "Arrival weather unavailable: no MET forecast point within 3 hours.")
            }
            val data = nearest.second.obj("data").orEmpty()
            val details = data.obj("instant")?.obj("details").orEmpty()
            val temp = details.doubleVal("air_temperature")?.takeIf { it.isFinite() }
                ?: return ArrivalForecastResult(message = "Arrival temperature unavailable in this MET forecast.")
            val rain = listOf(1, 6, 12).firstNotNullOfOrNull { hours ->
                data.obj("next_${hours}_hours")?.obj("details")?.doubleVal("precipitation_amount")
                    ?.takeIf { it.isFinite() && it >= 0.0 }?.let { hours to it }
            }
            ArrivalForecastResult(
                forecast = ArrivalForecast(
                    plannedAt = planned,
                    forecastAt = nearest.first.atZone(zone),
                    temperatureC = temp,
                    windMs = details.doubleVal("wind_speed")?.takeIf { it.isFinite() && it >= 0.0 },
                    humidityPercent = details.doubleVal("relative_humidity")?.takeIf { it.isFinite() && it in 0.0..100.0 },
                    cloudPercent = details.doubleVal("cloud_area_fraction")?.takeIf { it.isFinite() && it in 0.0..100.0 },
                    rainMm = rain?.second,
                    rainHours = rain?.first,
                ),
            )
        }.getOrElse { ArrivalForecastResult(message = "Arrival weather unavailable: could not read MET forecast.") }
    }

    fun campSuitabilityFactors(forecast: StopForecast): List<String> = buildList {
        val arrival = forecast.arrival
        if (arrival == null) {
            add("Arrival conditions unknown; current weather cannot establish conditions for your planned night.")
        } else {
            when {
                arrival.temperatureC >= 30.0 -> add("Warm arrival: plan shade and ventilation.")
                arrival.temperatureC <= 10.0 -> add("Cool arrival: prepare bedding and warm clothing.")
                else -> add("Arrival temperature ${arrival.temperatureC.roundToInt()}°C; comfort depends on your setup.")
            }
            when {
                arrival.rainMm == null -> add("Arrival rain amount unavailable; check drainage and local warnings.")
                arrival.rainMm > 0.0 -> add("Rain forecast near arrival: check drainage, ground firmness and local flood warnings.")
                else -> add("No rain reported for this arrival interval; verify ground conditions and local warnings.")
            }
            if (arrival.windMs == null) add("Arrival wind unavailable.")
            else if (arrival.windMs >= 8.0) add("Wind near arrival may affect awnings; check shelter and equipment limits.")
        }
        if (forecast.pm25UgM3 == null) add("Current PM2.5 unavailable; arrival air quality is unknown.")
        else add("Current PM2.5 ${forecast.pm25UgM3.roundToInt()} µg/m³; this is not an arrival air-quality forecast.")
        add("Verify overnight permission, access, level parking, water and toilets with the site. Weather alone does not establish campsite safety.")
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
