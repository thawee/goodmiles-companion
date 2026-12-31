package io.github.thawee.goodmiles.companion

import java.time.LocalDate

enum class CampsiteTag(val label: String) {
    QUIET("Quiet night"),
    SHADE("Tree shade"),
    CELL_SIGNAL("4G/5G signal"),
    SHORE_POWER("Shore power"),
    CLEAN_TOILET("Clean toilet"),
    AC_NEEDED("Used 24V A/C"),
    ;

    companion object {
        fun fromWire(raw: String?): CampsiteTag? =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) }
    }
}

data class CampsiteDiaryEntry(
    val id: Long,
    val name: String,
    val date: String,
    val rating: Int,
    val pricePerNightThb: Int? = null,
    val tags: Set<CampsiteTag> = emptySet(),
    val notes: String = "",
    val latitude: Double? = null,
    val longitude: Double? = null,
    val linkedStopId: Long? = null,
)

data class PackingChecklistModel(
    val items: List<String> = DEFAULT_ITEMS,
    val packed: Set<String> = emptySet(),
) {
    val packedCount: Int get() = items.count { it in packed }

    fun toggle(item: String): PackingChecklistModel =
        copy(packed = if (item in packed) packed - item else packed + item)

    fun addItem(raw: String): PackingChecklistModel {
        val clean = raw.trim()
        if (clean.isEmpty() || items.any { it.equals(clean, ignoreCase = true) }) return this
        return copy(items = items + clean)
    }

    fun removeItem(item: String): PackingChecklistModel =
        copy(items = items.filterNot { it == item }, packed = packed - item)

    fun resetPacked(): PackingChecklistModel = copy(packed = emptySet())

    companion object {
        val DEFAULT_ITEMS =
            listOf(
                "Bedding, pillows & warm layer",
                "Drinking water & fridge food pre-chilled",
                "Cooking gas canister & lighter",
                "Fresh water tank filled & grey tank empty",
                "Shore power cord, USB cables & headlamp",
                "Wheel leveling blocks & tire pressure checked",
                "First-aid kit, mosquito repellent & rain jacket",
                "Driver license, insurance & National Park cash",
            )
    }
}

object CampNotebookCodec {
    fun encodePacking(model: PackingChecklistModel): String =
        SimpleJson.encode(
            mapOf(
                "items" to model.items,
                "packed" to model.packed.toList(),
            ),
        )

    fun decodePacking(json: String): PackingChecklistModel =
        runCatching {
            val root = SimpleJson.parseObject(json)
            val items = root.arr("items").mapNotNull { it as? String }.map { it.trim() }.filter { it.isNotEmpty() }
            val packed = root.arr("packed").mapNotNull { it as? String }.toSet()
            PackingChecklistModel(
                items = items.ifEmpty { PackingChecklistModel.DEFAULT_ITEMS },
                packed = packed,
            )
        }.getOrDefault(PackingChecklistModel())

    fun encodeDiary(entries: List<CampsiteDiaryEntry>): String =
        SimpleJson.encode(
            entries.map { e ->
                buildMap<String, Any?> {
                    put("id", e.id)
                    put("name", e.name)
                    put("date", e.date)
                    put("rating", e.rating.coerceIn(1, 5))
                    e.pricePerNightThb?.let { put("pricePerNightThb", it) }
                    put("tags", e.tags.map { it.name })
                    put("notes", e.notes)
                    e.latitude?.let { put("latitude", it) }
                    e.longitude?.let { put("longitude", it) }
                    e.linkedStopId?.let { put("linkedStopId", it) }
                }
            },
        )

    @Suppress("UNCHECKED_CAST")
    fun decodeDiary(json: String): List<CampsiteDiaryEntry> =
        runCatching {
            SimpleJson.parseArray(json).mapNotNull { it as? Map<String, Any?> }.mapNotNull { o ->
                val id = o.longVal("id") ?: return@mapNotNull null
                val name = o.str("name")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val tags = o.arr("tags").mapNotNull { t -> CampsiteTag.fromWire(t as? String) }.toSet()
                CampsiteDiaryEntry(
                    id = id,
                    name = name,
                    date = o.str("date") ?: LocalDate.now().toString(),
                    rating = (o.intVal("rating") ?: 5).coerceIn(1, 5),
                    pricePerNightThb = o.intVal("pricePerNightThb"),
                    tags = tags,
                    notes = o.str("notes").orEmpty(),
                    latitude = o.doubleVal("latitude"),
                    longitude = o.doubleVal("longitude"),
                    linkedStopId = o.longVal("linkedStopId"),
                )
            }
        }.getOrDefault(emptyList())
}
