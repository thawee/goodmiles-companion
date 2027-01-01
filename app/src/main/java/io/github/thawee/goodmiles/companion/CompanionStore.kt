package io.github.thawee.goodmiles.companion

import android.content.Context
import java.io.File

/** Lightweight local persistence for paired URL, recent URLs, cached Cabin status, trip queue, backups, and phone papers. */
class CompanionStore(context: Context) {
    private val documents = LocalDocuments(validate = ::validatePhoneDocument)
    val failedWrites = documents.failedFiles
    internal val recoveries = documents.recoveries
    fun retryFailedWrites(): Boolean = documents.retry()

    private val records = PhoneBackupStore(context)
    private val queueFile = File(records.directory, "trip-queue.json")
    private val prefs = records.phone
    private val campBackupFile = File(records.directory, "last-camp-backup.json")
    private val goodmilesBackupFile = File(records.directory, "last-goodmiles-backup.json")
    private val lastStatusFile = File(records.directory, "last-cabin-status.json")
    private val tripPlanFile = File(records.directory, "trip-plan.json")
    private val bleDevicesFile = File(records.directory, "ble-devices.json")
    private val vanLogbookFile = File(records.directory, "phone-van-logbook.json")
    private val packingFile = File(records.directory, "packing-checklist.json")
    private val diaryFile = File(records.directory, "campsite-diary.json")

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
        get() = documents.read(tripPlanFile)?.let { raw ->
            runCatching { SimpleJson.parseObject(raw)["_phoneDirty"] as? Boolean }.getOrNull()
        } ?: prefs.getBoolean("trip_plan_dirty", false)
        set(value) { saveTripPlan(loadTripPlan(), dirty = value) }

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
        val raw = documents.read(queueFile) ?: prefs.getString("trip_queue", null) ?: return emptyList()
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
        documents.write(queueFile, SimpleJson.encode(payload))
    }

    fun saveCampBackup(json: String) = documents.write(campBackupFile, json)

    fun loadCampBackup(): String? = documents.read(campBackupFile)

    fun saveGoodmilesBackup(json: String) = documents.write(goodmilesBackupFile, json)

    fun loadGoodmilesBackup(): String? = documents.read(goodmilesBackupFile)

    fun saveLastStatusJson(json: String) {
        val receivedAt = System.currentTimeMillis()
        val payload = SimpleJson.parseObject(json) + ("_phoneReceivedAtMs" to receivedAt)
        documents.write(lastStatusFile, SimpleJson.encode(payload))
    }

    fun loadLastStatus(): CabinStatus? =
        documents.read(lastStatusFile)?.let { raw ->
            runCatching { CabinRemoteClient.parseStatus(raw) }.getOrNull()
        }

    fun lastCabinContactMs(): Long? = documents.read(lastStatusFile)?.let { raw ->
        runCatching { SimpleJson.parseObject(raw).longVal("_phoneReceivedAtMs") }.getOrNull()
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

    fun saveTripPlan(plan: TripPlanModel, dirty: Boolean = tripPlanDirty) {
        documents.write(tripPlanFile, encodeLocalTripPlan(plan, dirty))
    }

    fun loadTripPlan(): TripPlanModel =
        documents.read(tripPlanFile)?.let { raw ->
            runCatching { TripPlanCodec.decode(raw) }.getOrNull()
        } ?: TripPlanModel()

    @Suppress("UNCHECKED_CAST")
    fun loadBleDevices(): List<SavedBleDevice> =
        documents.read(bleDevicesFile)?.let { raw ->
            runCatching {
                SimpleJson.parseArray(raw).mapNotNull { it as? Map<String, Any?> }.mapNotNull { o ->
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

    fun saveBleDevices(devices: List<SavedBleDevice>): Boolean {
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
        return documents.write(bleDevicesFile, SimpleJson.encode(payload))
    }

    fun loadVanLogbook(): PhoneVanLogbook =
        documents.read(vanLogbookFile)?.let(VanLoggerCodec::decodeLogbook) ?: PhoneVanLogbook()

    fun saveVanLogbook(log: PhoneVanLogbook) {
        documents.write(vanLogbookFile, VanLoggerCodec.encodeLogbook(log))
    }

    fun loadPackingChecklist(): PackingChecklistModel =
        documents.read(packingFile)?.let(CampNotebookCodec::decodePacking) ?: PackingChecklistModel()

    fun savePackingChecklist(model: PackingChecklistModel) {
        documents.write(packingFile, CampNotebookCodec.encodePacking(model))
    }

    fun loadCampsiteDiary(): List<CampsiteDiaryEntry> =
        documents.read(diaryFile)?.let(CampNotebookCodec::decodeDiary) ?: emptyList()

    fun saveCampsiteDiary(entries: List<CampsiteDiaryEntry>) {
        documents.write(diaryFile, CampNotebookCodec.encodeDiary(entries))
    }
}
