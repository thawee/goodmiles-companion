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
    private val bleDevicesFile = File(context.filesDir, "ble-devices.json")
    private val vanLogbookFile = File(context.filesDir, "phone-van-logbook.json")
    private val packingFile = File(context.filesDir, "packing-checklist.json")
    private val diaryFile = File(context.filesDir, "campsite-diary.json")

    var bleWatchEnabled: Boolean
        get() = prefs.getBoolean("ble_watch_enabled", true)
        set(value) = prefs.edit().putBoolean("ble_watch_enabled", value).apply()

    var nightWatchOn: Boolean
        get() = prefs.getBoolean("night_watch_on", false)
        set(value) = prefs.edit().putBoolean("night_watch_on", value).apply()

    var dieselPriceThb: Double
        get() = prefs.getFloat("diesel_price_thb", 33.0f).toDouble()
        set(value) = prefs.edit().putFloat("diesel_price_thb", value.toFloat()).apply()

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

    @Suppress("UNCHECKED_CAST")
    fun loadBleDevices(): List<SavedBleDevice> =
        bleDevicesFile.takeIf { it.exists() }?.let { file ->
            runCatching {
                SimpleJson.parseArray(file.readText()).mapNotNull { it as? Map<String, Any?> }.mapNotNull { o ->
                    val addr = o.str("address")?.trim()?.uppercase()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                    val kind = BleCampKind.fromWire(o.str("kind")) ?: return@mapNotNull null
                    SavedBleDevice(
                        address = addr,
                        name = o.str("name") ?: kind.label,
                        kind = kind,
                        lowPercent = o.intVal("lowPercent") ?: 20,
                        supplyTenths = o.intVal("supplyTenths") ?: 120,
                        litres = o.intVal("litres") ?: 40,
                        ampHours = o.intVal("ampHours") ?: 120,
                    )
                }
            }.getOrNull()
        } ?: emptyList()

    fun saveBleDevices(devices: List<SavedBleDevice>) {
        val payload =
            devices.map { d ->
                mapOf(
                    "address" to d.address.uppercase(),
                    "name" to d.name,
                    "kind" to d.kind.name,
                    "lowPercent" to d.lowPercent,
                    "supplyTenths" to d.supplyTenths,
                    "litres" to d.litres,
                    "ampHours" to d.ampHours,
                )
            }
        runCatching { bleDevicesFile.writeText(SimpleJson.encode(payload)) }
    }

    fun loadVanLogbook(): PhoneVanLogbook =
        vanLogbookFile.takeIf { it.exists() }?.let { VanLoggerCodec.decodeLogbook(it.readText()) } ?: PhoneVanLogbook()

    fun saveVanLogbook(log: PhoneVanLogbook) {
        runCatching { vanLogbookFile.writeText(VanLoggerCodec.encodeLogbook(log)) }
    }

    fun loadPackingChecklist(): PackingChecklistModel =
        packingFile.takeIf { it.exists() }?.let { CampNotebookCodec.decodePacking(it.readText()) } ?: PackingChecklistModel()

    fun savePackingChecklist(model: PackingChecklistModel) {
        runCatching { packingFile.writeText(CampNotebookCodec.encodePacking(model)) }
    }

    fun loadCampsiteDiary(): List<CampsiteDiaryEntry> =
        diaryFile.takeIf { it.exists() }?.let { CampNotebookCodec.decodeDiary(it.readText()) } ?: emptyList()

    fun saveCampsiteDiary(entries: List<CampsiteDiaryEntry>) {
        runCatching { diaryFile.writeText(CampNotebookCodec.encodeDiary(entries)) }
    }
}
