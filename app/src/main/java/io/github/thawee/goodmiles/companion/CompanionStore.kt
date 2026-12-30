package io.github.thawee.goodmiles.companion

import android.content.Context
import java.io.File

/** Lightweight local persistence for paired URL, recent URLs, cached Cabin status, trip queue, backups, and phone papers. */
class CompanionStore(context: Context) {
    private val prefs = context.getSharedPreferences("goodmiles_companion", Context.MODE_PRIVATE)
    private val campBackupFile = File(context.filesDir, "last-camp-backup.json")
    private val goodmilesBackupFile = File(context.filesDir, "last-goodmiles-backup.json")
    private val lastStatusFile = File(context.filesDir, "last-cabin-status.json")
    private val tripPlanFile = File(context.filesDir, "trip-plan.json")

    var tripPlanDirty: Boolean
        get() = prefs.getBoolean("trip_plan_dirty", false)
        set(value) = prefs.edit().putBoolean("trip_plan_dirty", value).apply()

    var cabinUrl: String
        get() = prefs.getString("cabin_url", "").orEmpty()
        set(value) = prefs.edit().putString("cabin_url", value.trim()).apply()

    fun loadRecentUrls(): List<String> {
        val raw = prefs.getString("recent_urls", null) ?: return emptyList()
        return runCatching {
            SimpleJson.parseArray(raw).mapNotNull { it as? String }.filter { it.isNotBlank() }
        }.getOrDefault(emptyList())
    }

    fun recordRecentUrl(url: String) {
        val normalized = CabinRemoteClient.normalizeBaseUrl(url) ?: return
        val updated = (listOf(normalized) + loadRecentUrls().filterNot { it == normalized }).take(3)
        prefs.edit().putString("recent_urls", SimpleJson.encode(updated)).apply()
    }

    @Suppress("UNCHECKED_CAST")
    fun loadQueue(): List<QueuedTripItem> {
        val raw = prefs.getString("trip_queue", null) ?: return emptyList()
        return runCatching {
            SimpleJson.parseArray(raw).mapNotNull { it as? Map<String, Any?> }.mapIndexed { i, o ->
                QueuedTripItem(
                    id = o.longVal("id") ?: i.toLong(),
                    name = o.str("name") ?: "",
                    url = o.str("url"),
                    latitude = o.doubleVal("lat"),
                    longitude = o.doubleVal("lon"),
                )
            }
        }.getOrDefault(emptyList())
    }

    fun saveQueue(items: List<QueuedTripItem>) {
        val payload =
            items.map { item ->
                buildMap<String, Any?> {
                    put("id", item.id)
                    put("name", item.name)
                    item.url?.let { put("url", it) }
                    if (item.latitude != null && item.longitude != null) {
                        put("lat", item.latitude)
                        put("lon", item.longitude)
                    }
                }
            }
        prefs.edit().putString("trip_queue", SimpleJson.encode(payload)).apply()
    }

    fun saveCampBackup(json: String) = campBackupFile.writeText(json)

    fun loadCampBackup(): String? = campBackupFile.takeIf { it.exists() }?.readText()

    fun saveGoodmilesBackup(json: String) = goodmilesBackupFile.writeText(json)

    fun loadGoodmilesBackup(): String? = goodmilesBackupFile.takeIf { it.exists() }?.readText()

    fun saveLastStatusJson(json: String) {
        runCatching { lastStatusFile.writeText(json) }
    }

    fun loadLastStatus(): CabinStatus? =
        lastStatusFile.takeIf { it.exists() }?.let { file ->
            runCatching { CabinRemoteClient.parseStatus(file.readText()) }.getOrNull()
        }

    fun saveParked(parked: ParkedRemote) {
        val map =
            buildMap<String, Any?> {
                put("latitude", parked.latitude)
                put("longitude", parked.longitude)
                put("savedAtMs", parked.savedAtMs)
                parked.label?.let { put("label", it) }
            }
        prefs.edit().putString("parked_pin", SimpleJson.encode(map)).apply()
    }

    fun loadParked(): ParkedRemote? {
        val raw = prefs.getString("parked_pin", null) ?: return null
        return runCatching {
            val o = SimpleJson.parseObject(raw)
            val lat = o.doubleVal("latitude") ?: return null
            val lon = o.doubleVal("longitude") ?: return null
            ParkedRemote(lat, lon, o.longVal("savedAtMs") ?: 0L, o.str("label"))
        }.getOrNull()
    }

    fun saveTripPlan(plan: TripPlanModel) {
        runCatching { tripPlanFile.writeText(TripPlanCodec.encode(plan)) }
    }

    fun loadTripPlan(): TripPlanModel =
        tripPlanFile.takeIf { it.exists() }?.let { file ->
            runCatching { TripPlanCodec.decode(file.readText()) }.getOrNull()
        } ?: TripPlanModel()
}
