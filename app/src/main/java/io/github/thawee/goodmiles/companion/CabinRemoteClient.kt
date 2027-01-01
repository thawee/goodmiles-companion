package io.github.thawee.goodmiles.companion

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI

data class CabinStatus(
    val app: String,
    val version: String,
    val timestampMs: Long,
    val goodmiles: GoodmilesRemote? = null,
    val tonight: TonightRemote? = null,
    val level: LevelRemote? = null,
    val devices: List<DeviceRemote> = emptyList(),
    val checklist: List<ChecklistRemote> = emptyList(),
    val spotsCount: Int = 0,
    val parked: ParkedRemote? = null,
    val trip: TripPlanModel? = null,
    val mode: String? = null,
)

data class GoodmilesRemote(
    val connection: String,
    val coolantC: Int? = null,
    val atfC: Int? = null,
    val rpm: Int? = null,
    val batteryV: Double? = null,
    val boostKpa: Int? = null,
    val rangeKm: Int? = null,
    val nextService: String? = null,
    val nextServiceOverdue: Boolean = false,
    val carName: String? = null,
    val dtcCodes: List<String> = emptyList(),
    val expiringPaper: String? = null,
    val continuousDriveMin: Int? = null,
    val breakDue: Boolean = false,
)

data class ParkedRemote(
    val latitude: Double,
    val longitude: Double,
    val savedAtMs: Long,
    val label: String? = null,
)

data class TonightRemote(
    val spotName: String,
    val lowC: Double,
    val rainMm: Double,
    val rainFrom: String? = null,
    val windMs: Double? = null,
    val sunrise: String? = null,
    val sunset: String? = null,
    val pm25UgM3: Double? = null,
)

data class LevelRemote(
    val pitchDeg: Double,
    val rollDeg: Double,
    val isLevel: Boolean,
)

data class DeviceRemote(
    val address: String,
    val name: String,
    val kind: String,
    val headline: String? = null,
    val detail: String? = null,
    val warning: String? = null,
    val sunriseChargePercent: Int? = null,
    val fresh: Boolean? = null,
    val litresLeft: Double? = null,
)

data class ChecklistRemote(
    val item: String,
    val ticked: Boolean,
)

data class QueuedTripItem(
    val id: Long,
    val name: String,
    val url: String? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
)

data class RemoteResult(
    val ok: Boolean,
    val message: String,
)

/** HTTP client speaking Goodmiles Cabin's local Phone Remote API (`CampRemoteServer`). */
object CabinRemoteClient {
    fun normalizeBaseUrl(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        val withScheme = if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) trimmed else "http://$trimmed"
        val uri = runCatching { URI(withScheme) }.getOrNull() ?: return null
        if (uri.host.isNullOrBlank()) return null
        return if (withScheme.endsWith("/")) withScheme else "$withScheme/"
    }

    fun fetchStatus(baseUrl: String): CabinStatus = fetchStatusWithRaw(baseUrl).second

    fun fetchStatusWithRaw(baseUrl: String): Pair<String, CabinStatus> = fetchStatusWithRaw(baseUrl, null)

    internal fun fetchStatusWithRaw(baseUrl: String, health: PhoneHealthCounts?): Pair<String, CabinStatus> {
        val base = normalizeBaseUrl(baseUrl) ?: throw IOException("Invalid URL")
        val raw = getText("${base}api/status", statusHealthHeaders(base, health), followRedirects = false)
        return raw to parseStatus(raw)
    }

    fun fetchBackup(baseUrl: String): String {
        val base = normalizeBaseUrl(baseUrl) ?: throw IOException("Invalid URL")
        return getText("${base}api/backup")
    }

    fun fetchGoodmilesBackup(baseUrl: String): String {
        val base = normalizeBaseUrl(baseUrl) ?: throw IOException("Invalid URL")
        return getText("${base}api/goodmiles-backup")
    }

    fun pushGoodmilesEntries(baseUrl: String, entriesJson: String): RemoteResult {
        val base = normalizeBaseUrl(baseUrl) ?: throw IOException("Invalid URL")
        return postAction("${base}api/goodmiles-entries", entriesJson.toByteArray(Charsets.UTF_8))
    }

    fun fetchTripPlan(baseUrl: String): TripPlanModel {
        val base = normalizeBaseUrl(baseUrl) ?: throw IOException("Invalid URL")
        return TripPlanCodec.decode(getText("${base}api/trip"))
    }

    fun pushTripPlan(baseUrl: String, plan: TripPlanModel): RemoteResult {
        val base = normalizeBaseUrl(baseUrl) ?: throw IOException("Invalid URL")
        return postAction("${base}api/trip", TripPlanCodec.encode(plan).toByteArray())
    }

    fun updateTripStop(
        baseUrl: String,
        stopId: Long,
        visited: Boolean? = null,
        skipped: Boolean? = null,
    ): RemoteResult {
        val base = normalizeBaseUrl(baseUrl) ?: throw IOException("Invalid URL")
        val payload =
            buildMap<String, Any?> {
                put("id", stopId)
                visited?.let { put("visited", it) }
                skipped?.let { put("skipped", it) }
            }
        return postAction("${base}api/trip/stop", SimpleJson.encode(payload).toByteArray())
    }

    fun toggleChecklist(baseUrl: String, item: String): RemoteResult {
        val base = normalizeBaseUrl(baseUrl) ?: throw IOException("Invalid URL")
        val payload = SimpleJson.encode(mapOf("item" to item))
        return postAction("${base}api/checklist", payload.toByteArray())
    }

    fun sendLink(baseUrl: String, name: String, url: String): RemoteResult {
        val base = normalizeBaseUrl(baseUrl) ?: throw IOException("Invalid URL")
        val payload = SimpleJson.encode(mapOf("name" to name, "url" to url))
        return postAction("${base}api/link", payload.toByteArray())
    }

    fun sendSpot(baseUrl: String, name: String, latitude: Double, longitude: Double): RemoteResult {
        val base = normalizeBaseUrl(baseUrl) ?: throw IOException("Invalid URL")
        val payload = SimpleJson.encode(mapOf("name" to name, "latitude" to latitude, "longitude" to longitude))
        return postAction("${base}api/spot", payload.toByteArray())
    }

    fun uploadPlaces(baseUrl: String, bytes: ByteArray): RemoteResult {
        val base = normalizeBaseUrl(baseUrl) ?: throw IOException("Invalid URL")
        return postAction("${base}api/places", bytes)
    }

    fun uploadBackup(baseUrl: String, json: String): RemoteResult {
        val base = normalizeBaseUrl(baseUrl) ?: throw IOException("Invalid URL")
        return postAction("${base}api/backup", json.toByteArray())
    }

    fun parseStatus(text: String): CabinStatus {
        val obj = SimpleJson.parseObject(text)
        val gm = obj.obj("goodmiles")?.let {
            GoodmilesRemote(
                connection = it.str("connection") ?: "inactive",
                coolantC = it.intVal("coolantC"),
                atfC = it.intVal("atfC"),
                rpm = it.intVal("rpm"),
                batteryV = it.doubleVal("batteryV"),
                boostKpa = it.intVal("boostKpa"),
                rangeKm = it.intVal("rangeKm"),
                nextService = it.str("nextService"),
                nextServiceOverdue = it.boolVal("nextServiceOverdue"),
                carName = it.str("carName"),
                dtcCodes = it.arr("dtcCodes").mapNotNull { c -> c as? String }.filter { c -> c.isNotBlank() },
                expiringPaper = it.str("expiringPaper"),
                continuousDriveMin = it.intVal("continuousDriveMin"),
                breakDue = it.boolVal("breakDue"),
            )
        }
        val parked = obj.obj("parked")?.let { p ->
            val lat = p.doubleVal("latitude")
            val lon = p.doubleVal("longitude")
            if (lat != null && lon != null) {
                ParkedRemote(
                    latitude = lat,
                    longitude = lon,
                    savedAtMs = p.longVal("savedAtMs") ?: 0L,
                    label = p.str("label"),
                )
            } else {
                null
            }
        }
        val tonight = obj.obj("tonight")?.let {
            TonightRemote(
                spotName = it.str("spotName") ?: "Here",
                lowC = it.doubleVal("lowC") ?: 0.0,
                rainMm = it.doubleVal("rainMm") ?: 0.0,
                rainFrom = it.str("rainFrom"),
                windMs = it.doubleVal("windMs"),
                sunrise = it.str("sunrise"),
                sunset = it.str("sunset"),
                pm25UgM3 = it.doubleVal("pm25UgM3"),
            )
        }
        val level = obj.obj("level")?.let {
            LevelRemote(
                pitchDeg = it.doubleVal("pitchDeg") ?: 0.0,
                rollDeg = it.doubleVal("rollDeg") ?: 0.0,
                isLevel = it.boolVal("isLevel"),
            )
        }
        @Suppress("UNCHECKED_CAST")
        val devices = obj.arr("devices").mapNotNull { it as? Map<String, Any?> }.map { d ->
            DeviceRemote(
                address = d.str("address") ?: "",
                name = d.str("name") ?: "",
                kind = d.str("kind") ?: "",
                headline = d.str("headline"),
                detail = d.str("detail"),
                warning = d.str("warning"),
                sunriseChargePercent = d.intVal("sunriseChargePercent"),
                fresh = d["fresh"] as? Boolean,
                litresLeft = d.doubleVal("litresLeft"),
            )
        }
        @Suppress("UNCHECKED_CAST")
        val checklist = obj.arr("checklist").mapNotNull { it as? Map<String, Any?> }.map { c ->
            ChecklistRemote(item = c.str("item") ?: "", ticked = c.boolVal("ticked"))
        }
        val trip = obj.obj("trip")?.let(TripPlanCodec::fromMap)?.takeIf { it.stops.isNotEmpty() }
        return CabinStatus(
            mode = obj.str("mode")?.takeIf { it in setOf("DRIVE", "CAMP", "SLEEP") },
            app = obj.str("app") ?: "Goodmiles Cabin",
            version = obj.str("version") ?: "",
            timestampMs = obj.longVal("timestampMs") ?: 0L,
            goodmiles = gm,
            tonight = tonight,
            level = level,
            devices = devices,
            checklist = checklist,
            spotsCount = obj.intVal("spotsCount") ?: 0,
            parked = parked,
            trip = trip,
        )
    }

    /** Cabin pairing authenticates using one path token. Never attach health to an unpaired URL. */
    internal fun statusHealthHeaders(baseUrl: String, health: PhoneHealthCounts?): Map<String, String> {
        val uri = runCatching { URI(baseUrl) }.getOrNull() ?: return emptyMap()
        if (uri.scheme !in listOf("http", "https") || uri.host.isNullOrBlank() ||
            uri.userInfo != null || uri.query != null || uri.fragment != null ||
            !Regex("/[A-Za-z0-9_-]+/").matches(uri.rawPath.orEmpty())) return emptyMap()
        return health?.headers().orEmpty()
    }

    private fun getText(url: String, headers: Map<String, String> = emptyMap(), followRedirects: Boolean = true): String {
        val conn = (URI(url).toURL().openConnection() as HttpURLConnection)
        conn.connectTimeout = 3_000
        conn.readTimeout = 4_000
        conn.instanceFollowRedirects = followRedirects
        headers.forEach { (name, value) -> conn.setRequestProperty(name, value) }
        try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader()?.readText().orEmpty()
            if (code !in 200..299) throw IOException("HTTP $code: $body")
            return body
        } finally {
            conn.disconnect()
        }
    }

    private fun postAction(url: String, body: ByteArray): RemoteResult {
        val conn = (URI(url).toURL().openConnection() as HttpURLConnection)
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.connectTimeout = 3_000
        conn.readTimeout = 5_000
        conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
        try {
            conn.outputStream.use { it.write(body) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.readText().orEmpty()
            val parsed = runCatching { SimpleJson.parseObject(text) }.getOrNull()
            return RemoteResult(
                ok = code in 200..299 && (parsed?.boolVal("ok", true) ?: true),
                message = parsed?.str("message") ?: if (code in 200..299) "Done" else "HTTP $code",
            )
        } finally {
            conn.disconnect()
        }
    }
}
