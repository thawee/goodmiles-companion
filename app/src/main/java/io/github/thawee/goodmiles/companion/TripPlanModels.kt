package io.github.thawee.goodmiles.companion

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

data class TripStopModel(
    val id: Long,
    val name: String,
    val dayLabel: String? = null,
    val note: String? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val url: String? = null,
    val visitedAtMs: Long? = null,
    val visitedByGps: Boolean = false,
    val skipped: Boolean = false,
    val kind: String? = null,
    val campInfo: String? = null,
    val arrival: String? = null,
    val feeBaht: Double? = null,
) {
    val isVisited: Boolean get() = visitedAtMs != null
    val hasCoordinates: Boolean
        get() =
            latitude != null &&
                longitude != null &&
                latitude.isFinite() &&
                longitude.isFinite() &&
                latitude in -90.0..90.0 &&
                longitude in -180.0..180.0 &&
                (latitude != 0.0 || longitude != 0.0)
}

data class TripPlanModel(
    val title: String = "Road Trip",
    val updatedAtMs: Long = 0L,
    val stops: List<TripStopModel> = emptyList(),
    val tripId: String = "",
    val revision: Long = 0,
    val packing: List<String> = emptyList(),
    val packed: List<String> = emptyList(),
) {
    val visitedStops: List<TripStopModel> get() = stops.filter { it.isVisited }
    val pendingStops: List<TripStopModel> get() = stops.filter { !it.isVisited && !it.skipped }
    val nextStop: TripStopModel? get() = pendingStops.firstOrNull()
    val upcomingAfterNext: List<TripStopModel> get() = pendingStops.drop(1)
    val skippedStops: List<TripStopModel> get() = stops.filter { !it.isVisited && it.skipped }

    fun withTitle(newTitle: String, nowMs: Long = System.currentTimeMillis()): TripPlanModel =
        copy(title = newTitle, updatedAtMs = nowMs)

    fun addStop(
        name: String,
        dayLabel: String? = null,
        note: String? = null,
        coordsOrUrl: String? = null,
        explicitLat: Double? = null,
        explicitLon: Double? = null,
        nowMs: Long = System.currentTimeMillis(),
        kind: String? = null,
    ): TripPlanModel {
        val cleanName = name.trim().ifEmpty { "Trip stop #${stops.size + 1}" }
        val extracted = if (explicitLat != null && explicitLon != null) explicitLat to explicitLon else TripPlanCodec.extractCoordinates(coordsOrUrl)
        val rawLink = coordsOrUrl?.trim()?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
        val nextId = maxOf(nowMs, (stops.maxOfOrNull { it.id } ?: 0L) + 1L)
        val stop =
            TripStopModel(
                id = nextId,
                name = cleanName,
                dayLabel = dayLabel?.trim()?.ifEmpty { null },
                note = note?.trim()?.ifEmpty { null },
                latitude = extracted?.first,
                longitude = extracted?.second,
                url = rawLink,
                kind = kind,
            )
        return copy(updatedAtMs = nowMs, stops = stops + stop)
    }

    fun moveStop(stopId: Long, delta: Int, nowMs: Long = System.currentTimeMillis()): TripPlanModel {
        val idx = stops.indexOfFirst { it.id == stopId }
        if (idx < 0) return this
        val target = (idx + delta).coerceIn(0, stops.lastIndex)
        if (target == idx) return this
        val mutable = stops.toMutableList()
        val item = mutable.removeAt(idx)
        mutable.add(target, item)
        return copy(updatedAtMs = nowMs, stops = mutable)
    }

    fun removeStop(stopId: Long, nowMs: Long = System.currentTimeMillis()): TripPlanModel =
        copy(updatedAtMs = nowMs, stops = stops.filterNot { it.id == stopId })

    fun updateStopStatus(
        stopId: Long,
        visited: Boolean? = null,
        skipped: Boolean? = null,
        nowMs: Long = System.currentTimeMillis(),
    ): TripPlanModel =
        copy(
            updatedAtMs = nowMs,
            stops =
                stops.map { stop ->
                    if (stop.id != stopId) {
                        stop
                    } else {
                        val nextVisited =
                            when (visited) {
                                true -> stop.visitedAtMs ?: nowMs
                                false -> null
                                null -> stop.visitedAtMs
                            }
                        val nextSkipped = skipped ?: if (visited == true) false else stop.skipped
                        stop.copy(
                            visitedAtMs = nextVisited,
                            visitedByGps = if (visited != null) false else stop.visitedByGps,
                            skipped = nextSkipped,
                        )
                    }
                },
        )

    fun resetProgress(nowMs: Long = System.currentTimeMillis()): TripPlanModel =
        copy(
            updatedAtMs = nowMs,
            stops = stops.map { it.copy(visitedAtMs = null, visitedByGps = false, skipped = false) },
        )
}

object TripPlanCodec {
    private val VISIT_TIME_FMT = DateTimeFormatter.ofPattern("MMM d, HH:mm")

    // Matches @18.7883,98.9853 or q=18.7883,98.9853 or ll=18.7883,98.9853 or bare "18.7883, 98.9853"
    private val PARAM_COORDS = Regex("""(?:@|[?&](?:q|ll|query|center)=|geo:)(-?\d{1,2}\.\d+)\s*,\s*(-?\d{1,3}\.\d+)""")
    private val BANG_COORDS = Regex("""!3d(-?\d{1,2}\.\d+)!4d(-?\d{1,3}\.\d+)""")
    private val BARE_COORDS = Regex("""^\s*(-?\d{1,2}\.\d+)\s*,\s*(-?\d{1,3}\.\d+)\s*$""")
    private val GPX_WPT =
        Regex(
            """<(?:wpt|rtept)\b[^>]*\blat=["'](-?\d+(?:\.\d+)?)["'][^>]*\blon=["'](-?\d+(?:\.\d+)?)["'][^>]*>(.*?)</(?:wpt|rtept)>""",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
        )
    private val GPX_WPT_LON_FIRST =
        Regex(
            """<(?:wpt|rtept)\b[^>]*\blon=["'](-?\d+(?:\.\d+)?)["'][^>]*\blat=["'](-?\d+(?:\.\d+)?)["'][^>]*>(.*?)</(?:wpt|rtept)>""",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
        )
    private val KML_PLACEMARK =
        Regex("""<Placemark\b[^>]*>(.*?)</Placemark>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val XML_NAME = Regex("""<name>(.*?)</name>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val XML_DESC = Regex("""<(?:desc|cmt)>(.*?)</(?:desc|cmt)>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val KML_COORDS =
        Regex("""<coordinates>\s*(-?\d+(?:\.\d+)?)\s*,\s*(-?\d+(?:\.\d+)?)""", RegexOption.IGNORE_CASE)

    fun encode(plan: TripPlanModel): String =
        SimpleJson.encode(
            mapOf(
                "title" to plan.title.trim().ifEmpty { "Road Trip" },
                "updatedAtMs" to plan.updatedAtMs,
                "tripId" to plan.tripId,
                "revision" to plan.revision,
                "packing" to plan.packing,
                "packed" to plan.packed,
                "stops" to
                    plan.stops.map { s ->
                        buildMap<String, Any?> {
                            put("id", s.id)
                            put("name", s.name)
                            s.kind?.let { put("kind", it) }
                            s.campInfo?.let { put("campInfo", it) }
                            s.arrival?.let { put("arrival", it) }
                            s.feeBaht?.let { put("feeBaht", it) }
                            s.dayLabel?.let { put("dayLabel", it) }
                            s.note?.let { put("note", it) }
                            s.latitude?.let { put("latitude", it) }
                            s.longitude?.let { put("longitude", it) }
                            s.url?.let { put("url", it) }
                            s.visitedAtMs?.let { put("visitedAtMs", it) }
                            if (s.visitedByGps) put("visitedByGps", true)
                            if (s.skipped) put("skipped", true)
                        }
                    },
            ),
        )

    fun decode(json: String): TripPlanModel = fromMap(SimpleJson.parseObject(json))

    @Suppress("UNCHECKED_CAST")
    fun fromMap(obj: Map<String, Any?>): TripPlanModel {
        val stops =
            obj.arr("stops").mapNotNull { it as? Map<String, Any?> }.mapIndexed { idx, s ->
                TripStopModel(
                    id = s.longVal("id") ?: (idx + 1L),
                    name = s.str("name") ?: "Stop ${idx + 1}",
                    dayLabel = s.str("dayLabel"),
                    kind = s.str("kind"),
                    arrival = s.str("arrival"),
                    campInfo = s.str("campInfo"),
                    feeBaht = s.doubleVal("feeBaht"),
                    note = s.str("note"),
                    latitude = s.doubleVal("latitude"),
                    longitude = s.doubleVal("longitude"),
                    url = s.str("url"),
                    visitedAtMs = s.longVal("visitedAtMs"),
                    visitedByGps = s.boolVal("visitedByGps"),
                    skipped = s.boolVal("skipped"),
                )
            }
        return TripPlanModel(
            title = obj.str("title") ?: "Road Trip",
            updatedAtMs = obj.longVal("updatedAtMs") ?: 0L,
            tripId = obj.str("tripId").orEmpty(),
            revision = obj.longVal("revision") ?: 0L,
            packing = obj.arr("packing").filterIsInstance<String>(),
            packed = obj.arr("packed").filterIsInstance<String>(),
            stops = stops,
        )
    }

    /** Extracts valid `(latitude, longitude)` from Google Maps URLs, `geo:` URIs, or `"lat, lon"` text. */
    fun extractCoordinates(raw: String?): Pair<Double, Double>? {
        val text = raw?.trim() ?: return null
        if (text.isEmpty()) return null
        val match =
            BANG_COORDS.find(text)
                ?: PARAM_COORDS.find(text)
                ?: BARE_COORDS.find(text)
                ?: return null
        val lat = match.groupValues[1].toDoubleOrNull() ?: return null
        val lon = match.groupValues[2].toDoubleOrNull() ?: return null
        return if (lat in -90.0..90.0 && lon in -180.0..180.0 && (lat != 0.0 || lon != 0.0)) lat to lon else null
    }

    /** Parses ordered GPX waypoints/route-points or KML Placemarks into Trip Stops with GPS coordinates. */
    fun parseWaypointsFromGpxOrKml(
        xml: String,
        baseId: Long = System.currentTimeMillis(),
    ): List<TripStopModel> {
        val out = mutableListOf<TripStopModel>()
        var seq = 0L
        fun cleanXml(s: String?): String? =
            s
                ?.replace(Regex("<!\\[CDATA\\[(.*?)]]>"), "$1")
                ?.replace("&amp;", "&")
                ?.replace("&lt;", "<")
                ?.replace("&gt;", ">")
                ?.replace("&quot;", "\"")
                ?.replace("&apos;", "'")
                ?.trim()
                ?.takeIf { it.isNotEmpty() }

        for (m in GPX_WPT.findAll(xml)) {
            val lat = m.groupValues[1].toDoubleOrNull() ?: continue
            val lon = m.groupValues[2].toDoubleOrNull() ?: continue
            if (lat !in -90.0..90.0 || lon !in -180.0..180.0) continue
            val body = m.groupValues[3]
            val name = cleanXml(XML_NAME.find(body)?.groupValues?.get(1)) ?: "Waypoint ${seq + 1}"
            val note = cleanXml(XML_DESC.find(body)?.groupValues?.get(1))
            out.add(TripStopModel(id = baseId + (seq++), name = name, note = note, latitude = lat, longitude = lon))
        }
        if (out.isEmpty()) {
            for (m in GPX_WPT_LON_FIRST.findAll(xml)) {
                val lon = m.groupValues[1].toDoubleOrNull() ?: continue
                val lat = m.groupValues[2].toDoubleOrNull() ?: continue
                if (lat !in -90.0..90.0 || lon !in -180.0..180.0) continue
                val body = m.groupValues[3]
                val name = cleanXml(XML_NAME.find(body)?.groupValues?.get(1)) ?: "Waypoint ${seq + 1}"
                val note = cleanXml(XML_DESC.find(body)?.groupValues?.get(1))
                out.add(TripStopModel(id = baseId + (seq++), name = name, note = note, latitude = lat, longitude = lon))
            }
        }
        if (out.isEmpty()) {
            for (m in KML_PLACEMARK.findAll(xml)) {
                val body = m.groupValues[1]
                val cm = KML_COORDS.find(body) ?: continue
                val lon = cm.groupValues[1].toDoubleOrNull() ?: continue
                val lat = cm.groupValues[2].toDoubleOrNull() ?: continue
                if (lat !in -90.0..90.0 || lon !in -180.0..180.0) continue
                val name = cleanXml(XML_NAME.find(body)?.groupValues?.get(1)) ?: "Stop ${seq + 1}"
                out.add(TripStopModel(id = baseId + (seq++), name = name, latitude = lat, longitude = lon))
            }
        }
        return out
    }

    /**
     * Merges live Cabin trip progress into the phone's local trip plan:
     * - If the phone has no unpushed edits (`!localDirty`) and Cabin has a newer non-empty plan, adopt Cabin's plan.
     * - If the phone has local edits waiting to push, still absorb any newly GPS-visited timestamps from Cabin!
     */
    fun mergeLiveCabinPlan(
        local: TripPlanModel,
        remote: TripPlanModel,
        localDirty: Boolean,
    ): TripPlanModel {
        if (remote.stops.isEmpty()) return local
        if (!localDirty && (local.stops.isEmpty() || remote.updatedAtMs >= local.updatedAtMs)) {
            return remote
        }
        val remoteById = remote.stops.associateBy { it.id }
        var changed = false
        val merged =
            local.stops.map { stop ->
                val r = remoteById[stop.id]
                if (stop.visitedAtMs == null && r?.visitedAtMs != null) {
                    changed = true
                    stop.copy(visitedAtMs = r.visitedAtMs, visitedByGps = r.visitedByGps)
                } else {
                    stop
                }
            }
        return if (changed) local.copy(stops = merged) else local
    }

    fun formatVisitedTimestamp(ms: Long): String =
        runCatching {
            Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(VISIT_TIME_FMT)
        }.getOrDefault("Visited")
}
