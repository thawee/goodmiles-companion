package io.github.thawee.goodmiles.companion

import android.content.Context
import java.io.File

/** Lightweight local persistence for paired URL, couch-planned trip queue, and off-unit backups. */
class CompanionStore(context: Context) {
    private val prefs = context.getSharedPreferences("goodmiles_companion", Context.MODE_PRIVATE)
    private val campBackupFile = File(context.filesDir, "last-camp-backup.json")
    private val goodmilesBackupFile = File(context.filesDir, "last-goodmiles-backup.json")

    var cabinUrl: String
        get() = prefs.getString("cabin_url", "").orEmpty()
        set(value) = prefs.edit().putString("cabin_url", value.trim()).apply()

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
}
