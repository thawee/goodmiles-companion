package io.github.thawee.goodmiles.companion

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder

internal data class RouteFeature(
    val point: RoutePoint, val name: String, val kind: String, val details: String,
    val limits: Map<String, String> = emptyMap(), val fee: Double? = null,
) {
    fun checks(height: Double?, width: Double?): List<String> = limits.map { (key, value) ->
        val dimension = when (key) {
            "maxheight", "maxheight:physical" -> height
            "maxwidth", "maxwidth:physical" -> width
            else -> null
        }
        val limit = value.trim().removeSuffix("m").trim().toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 }
        val warning = if (dimension != null && limit != null && dimension >= limit) " · van meets or exceeds limit" else ""
        "$key $value$warning"
    }

    fun stop(day: String?) = TripStopModel(0, name, day, latitude = point.lat, longitude = point.lon,
        kind = kind, campInfo = details.ifBlank { null }, feeBaht = fee)
}

internal fun PlacesProfile.asFeature(): RouteFeature? {
    val position = RoutePoint(latitude ?: return null, longitude ?: return null)
    return RouteFeature(position, name, kind, (facilities + access + checkIn).filter { it.isNotBlank() }.joinToString(" · "), fee = feeBaht)
}

internal object RouteServices {
    private var lastRoute: Long? = null
    private val limitTags = listOf("maxheight", "maxwidth", "maxheight:physical", "maxwidth:physical", "access", "motor_vehicle", "motorcar")

    fun route(stops: List<TripStopModel>): Map<Long, DriveLeg> {
        require(stops.size in 2..25 && stops.all { it.hasCoordinates })
        synchronized(this) {
            val now = System.nanoTime()
            require(lastRoute?.let { now - it >= 1_000_000_000L } != false)
            lastRoute = now
        }
        val coords = stops.joinToString(";") { "${it.longitude},${it.latitude}" }
        val url = "https://routing.openstreetmap.de/routed-car/route/v1/driving/$coords?steps=true&overview=false&geometries=geojson"
        return parseRoute(request(url), stops)
    }

    @Suppress("UNCHECKED_CAST")
    fun parseRoute(text: String, stops: List<TripStopModel>): Map<Long, DriveLeg> {
        val data = SimpleJson.parseObject(text)
        require(data.str("code") == "Ok")
        val route = data.arr("routes").first() as Map<String, Any?>
        val legs = route.arr("legs")
        require(legs.size == stops.size - 1)
        return legs.mapIndexed { index, raw ->
            val leg = raw as Map<String, Any?>
            val km = requireNotNull(leg.doubleVal("distance")) / 1000
            val hours = requireNotNull(leg.doubleVal("duration")) / 3600
            require(km >= 0 && hours >= 0)
            val path = leg.arr("steps").flatMap { step ->
                (step as Map<String, Any?>).obj("geometry")!!.arr("coordinates").map {
                    val pos = it as List<Number>
                    RoutePoint(pos[1].toDouble(), pos[0].toDouble())
                }
            }
            require(path.isNotEmpty())
            stops[index + 1].id to DriveLeg(km, hours, path)
        }.toMap()
    }

    fun query(center: RoutePoint, kind: String): String {
        val filter = when (kind) {
            "camp" -> """[tourism~"^(camp_site|caravan_site)$"]"""
            "food" -> """[amenity~"^(restaurant|cafe|fast_food)$"]"""
            "fuel" -> "[amenity=fuel]"
            "place" -> """[tourism~"^(attraction|viewpoint|museum)$"]"""
            "limits" -> """[~"^(maxheight|maxwidth)(:physical)?$|^(motor_vehicle|motorcar|access)$"~"."]"""
            else -> error("Unknown category")
        }
        val radius = if (kind == "limits") 750 else 5000
        return "[out:json][timeout:18];nwr(around:$radius,${center.lat},${center.lon})$filter;out center 150;"
    }

    fun search(endpoint: String, query: String): List<RouteFeature> =
        parseFeatures(request(endpoint, "data=" + URLEncoder.encode(query, "UTF-8")))

    @Suppress("UNCHECKED_CAST")
    fun parseFeatures(text: String): List<RouteFeature> {
        val result = SimpleJson.parseObject(text)
        require(result["elements"] is List<*> && result.str("remark") == null)
        return result.arr("elements").mapNotNull { raw ->
            val row = raw as? Map<String, Any?> ?: return@mapNotNull null
            val tags = row.obj("tags") ?: return@mapNotNull null
            val pos = row.obj("center") ?: row
            val point = RoutePoint(pos.doubleVal("lat") ?: return@mapNotNull null, pos.doubleVal("lon") ?: return@mapNotNull null)
            val limits = limitTags.mapNotNull { key ->
                tags.str(key)?.takeUnless { key in listOf("motor_vehicle", "motorcar", "access") && it in listOf("yes", "permissive", "designated") }?.let { key to it }
            }.toMap()
            val kind = when {
                tags.str("tourism") in listOf("camp_site", "caravan_site") -> "camp"
                tags.str("amenity") == "fuel" -> "fuel"
                tags.str("amenity") in listOf("cafe", "restaurant", "fast_food") -> "food"
                tags.str("tourism") in listOf("attraction", "viewpoint", "museum") -> "place"
                limits.isNotEmpty() -> "limits"
                else -> return@mapNotNull null
            }
            val info = listOf("caravans", "motorhome", "drinking_water", "toilets", "power_supply", "fee", "opening_hours")
                .mapNotNull { key -> tags.str(key)?.let { "${key.replace('_', ' ')} $it" } }.joinToString(" · ")
            RouteFeature(point, tags.str("name") ?: tags.str("ref") ?: tags.str("tourism") ?: tags.str("amenity") ?: "Mapped restriction", kind, info, limits)
        }
    }

    fun read(input: InputStream): String {
        val out = ByteArrayOutputStream()
        val chunk = ByteArray(8192)
        while (true) {
            val n = input.read(chunk)
            if (n < 0) break
            require(out.size() + n <= 4 * 1024 * 1024)
            out.write(chunk, 0, n)
        }
        return out.toString("UTF-8")
    }

    private fun request(url: String, post: String? = null): String {
        val uri = URI(url)
        require(uri.scheme == "https" && uri.host != null && uri.userInfo == null)
        val conn = uri.toURL().openConnection() as HttpURLConnection
        try {
            conn.instanceFollowRedirects = false
            conn.connectTimeout = 8000
            conn.readTimeout = 22000
            conn.setRequestProperty("User-Agent", "GoodmilesRoam/${BuildConfig.VERSION_NAME} (+https://github.com/thawee/goodmiles-roam)")
            if (post != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                conn.outputStream.use { it.write(post.toByteArray()) }
            }
            check(conn.responseCode == 200)
            return conn.inputStream.use(::read)
        } finally { conn.disconnect() }
    }
}
