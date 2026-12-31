package io.github.thawee.goodmiles.companion

import java.time.LocalDate
import kotlin.math.roundToInt

enum class ExpenseCategory(val label: String) {
    DIESEL("Diesel"),
    CAMPSITE("Campsite"),
    TOLL("Toll / Park"),
    SERVICE("Maintenance"),
    SUPPLIES("Food & Supplies"),
    ;

    companion object {
        fun fromWire(raw: String?): ExpenseCategory =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: SUPPLIES
    }
}

data class PhoneFillUpEntry(
    val id: Long,
    val date: String,
    val epochDay: Long,
    val odometerKm: Int,
    val litres: Double,
    val costThb: Int?,
    val fullTank: Boolean = true,
    val syncedToVan: Boolean = false,
)

data class PhoneServiceEntry(
    val id: Long,
    val date: String,
    val epochDay: Long,
    val itemName: String,
    val odometerKm: Int,
    val costThb: Int?,
    val workshop: String? = null,
    val notes: String? = null,
    val syncedToVan: Boolean = false,
)

data class TripExpenseEntry(
    val id: Long,
    val date: String,
    val category: ExpenseCategory,
    val title: String,
    val amountThb: Int,
)

data class PhoneVanLogbook(
    val fillUps: List<PhoneFillUpEntry> = emptyList(),
    val services: List<PhoneServiceEntry> = emptyList(),
    val expenses: List<TripExpenseEntry> = emptyList(),
    val tripDistanceKm: Int? = null,
) {
    val pendingFillUps: List<PhoneFillUpEntry> get() = fillUps.filter { !it.syncedToVan }
    val pendingServices: List<PhoneServiceEntry> get() = services.filter { !it.syncedToVan }
    val pendingSyncCount: Int get() = pendingFillUps.size + pendingServices.size
    val totalExpensesThb: Int get() = expenses.sumOf { it.amountThb }

    val costPerKm: Double? get() = tripDistanceKm?.takeIf { it > 0 }?.let { totalExpensesThb.toDouble() / it }

    fun expensesByCategory(): List<Pair<ExpenseCategory, Int>> =
        ExpenseCategory.entries
            .map { cat -> cat to expenses.filter { it.category == cat }.sumOf { it.amountThb } }
            .filter { it.second > 0 }
}

object VanLoggerCodec {
    /** Computes litres from baht paid and price/L, or falls back to explicit litres. */
    fun resolveLitres(
        costThbText: String,
        pricePerLitreText: String,
        explicitLitresText: String,
    ): Double? {
        val explicit = explicitLitresText.trim().toDoubleOrNull()?.takeIf { it > 0.0 }
        if (explicit != null) return (explicit * 100.0).roundToInt() / 100.0
        val cost = costThbText.trim().toDoubleOrNull()?.takeIf { it > 0.0 } ?: return null
        val price = pricePerLitreText.trim().toDoubleOrNull()?.takeIf { it > 0.0 } ?: return null
        return ((cost / price) * 100.0).roundToInt() / 100.0
    }

    fun encodeLogbook(log: PhoneVanLogbook): String =
        SimpleJson.encode(
            mapOf(
                "tripDistanceKm" to log.tripDistanceKm,
                "fillUps" to
                    log.fillUps.map { f ->
                        buildMap<String, Any?> {
                            put("id", f.id)
                            put("date", f.date)
                            put("epochDay", f.epochDay)
                            put("odometerKm", f.odometerKm)
                            put("litres", f.litres)
                            f.costThb?.let { put("costThb", it) }
                            put("fullTank", f.fullTank)
                            put("syncedToVan", f.syncedToVan)
                        }
                    },
                "services" to
                    log.services.map { s ->
                        buildMap<String, Any?> {
                            put("id", s.id)
                            put("date", s.date)
                            put("epochDay", s.epochDay)
                            put("itemName", s.itemName)
                            put("odometerKm", s.odometerKm)
                            s.costThb?.let { put("costThb", it) }
                            s.workshop?.let { put("workshop", it) }
                            s.notes?.let { put("notes", it) }
                            put("syncedToVan", s.syncedToVan)
                        }
                    },
                "expenses" to
                    log.expenses.map { e ->
                        mapOf(
                            "id" to e.id,
                            "date" to e.date,
                            "category" to e.category.name,
                            "title" to e.title,
                            "amountThb" to e.amountThb,
                        )
                    },
            ),
        )

    @Suppress("UNCHECKED_CAST")
    fun decodeLogbook(json: String): PhoneVanLogbook =
        runCatching {
            val root = SimpleJson.parseObject(json)
            val fillUps =
                root.arr("fillUps").mapNotNull { it as? Map<String, Any?> }.mapNotNull { f ->
                    val id = f.longVal("id") ?: return@mapNotNull null
                    val km = f.intVal("odometerKm") ?: return@mapNotNull null
                    val litres = f.doubleVal("litres")?.takeIf { it > 0.0 } ?: return@mapNotNull null
                    val epoch = f.longVal("epochDay") ?: LocalDate.now().toEpochDay()
                    PhoneFillUpEntry(
                        id = id,
                        date = f.str("date") ?: LocalDate.ofEpochDay(epoch).toString(),
                        epochDay = epoch,
                        odometerKm = km,
                        litres = litres,
                        costThb = f.intVal("costThb"),
                        fullTank = f.boolVal("fullTank", true),
                        syncedToVan = f.boolVal("syncedToVan", false),
                    )
                }
            val services =
                root.arr("services").mapNotNull { it as? Map<String, Any?> }.mapNotNull { s ->
                    val id = s.longVal("id") ?: return@mapNotNull null
                    val item = s.str("itemName")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                    val km = s.intVal("odometerKm") ?: return@mapNotNull null
                    val epoch = s.longVal("epochDay") ?: LocalDate.now().toEpochDay()
                    PhoneServiceEntry(
                        id = id,
                        date = s.str("date") ?: LocalDate.ofEpochDay(epoch).toString(),
                        epochDay = epoch,
                        itemName = item,
                        odometerKm = km,
                        costThb = s.intVal("costThb"),
                        workshop = s.str("workshop"),
                        notes = s.str("notes"),
                        syncedToVan = s.boolVal("syncedToVan", false),
                    )
                }
            val expenses =
                root.arr("expenses").mapNotNull { it as? Map<String, Any?> }.mapNotNull { e ->
                    val id = e.longVal("id") ?: return@mapNotNull null
                    val amount = e.intVal("amountThb")?.takeIf { it > 0 } ?: return@mapNotNull null
                    TripExpenseEntry(
                        id = id,
                        date = e.str("date") ?: LocalDate.now().toString(),
                        category = ExpenseCategory.fromWire(e.str("category")),
                        title = e.str("title") ?: "Trip expense",
                        amountThb = amount,
                    )
                }
            PhoneVanLogbook(fillUps, services, expenses, root.intVal("tripDistanceKm")?.takeIf { it > 0 })
        }.getOrDefault(PhoneVanLogbook())

    // Apply a receipt only to unchanged entries in the submitted batch. A legacy success message
    // is not a receipt, and the user can keep logging while the request is in flight.
    fun applyReceipt(current: PhoneVanLogbook, sent: PhoneVanLogbook, message: String): PhoneVanLogbook? {
        val reply = runCatching { SimpleJson.parseObject(message) }.getOrNull() ?: return null
        if (reply["acceptedFills"] !is List<*> || reply["acceptedServices"] !is List<*>) return null
        fun ids(key: String) = reply.arr(key).filterIsInstance<Long>().toSet()
        val fillIds = ids("acceptedFills")
        val serviceIds = ids("acceptedServices")
        val fills = sent.pendingFillUps.filter { it.id in fillIds }.toSet()
        val services = sent.pendingServices.filter { it.id in serviceIds }.toSet()
        return current.copy(
            fillUps = current.fillUps.map { if (it in fills) it.copy(syncedToVan = true) else it },
            services = current.services.map { if (it in services) it.copy(syncedToVan = true) else it },
        )
    }

    /** Encodes unsynced phone fill-ups and service records for `POST /<token>/api/goodmiles-entries`. */
    fun encodePendingSyncPayload(log: PhoneVanLogbook): String =
        SimpleJson.encode(
            mapOf(
                "receipts" to true,
                "fillUps" to
                    log.pendingFillUps.map { f ->
                        buildMap<String, Any?> {
                            put("id", f.id)
                            put("epochDay", f.epochDay)
                            put("km", f.odometerKm)
                            put("centilitres", (f.litres * 100.0).roundToInt().coerceAtLeast(1))
                            put("full", f.fullTank)
                            f.costThb?.let { put("costThb", it) }
                        }
                    },
                "services" to
                    log.pendingServices.map { s ->
                        buildMap<String, Any?> {
                            put("id", s.id)
                            put("itemName", s.itemName)
                            put("epochDay", s.epochDay)
                            put("km", s.odometerKm)
                            s.costThb?.let { put("costThb", it) }
                            s.workshop?.let { put("workshop", it) }
                            s.notes?.let { put("notes", it) }
                        }
                    },
            ),
        )

    /**
     * Merges imported Goodmiles backup summary (if any) with local phone-logged fill-ups and services,
     * so Companion works 100% standalone as a vehicle & fuel-economy logbook even before connecting to a van.
     */
    fun mergedVehicleSummary(
        imported: GoodmilesVehicleSummary?,
        log: PhoneVanLogbook,
    ): GoodmilesVehicleSummary? {
        if (imported == null && log.fillUps.isEmpty() && log.services.isEmpty()) return null
        val baseName = imported?.name ?: "My Campervan"
        val tankLitres = imported?.tankLitres ?: 75

        val combinedFillUps =
            buildList {
                imported?.fillUps?.forEach { add(it) }
                log.fillUps.forEach { local ->
                    val dup =
                        any { existing ->
                            existing.odometerKm == local.odometerKm &&
                                kotlin.math.abs(existing.litres - local.litres) < 0.05
                        }
                    if (!dup) {
                        add(
                            GoodmilesFillUpSummary(
                                date = local.date,
                                odometerKm = local.odometerKm,
                                litres = local.litres,
                                totalCost = local.costThb?.toDouble(),
                                fullTank = local.fullTank,
                            ),
                        )
                    }
                }
            }.sortedBy { it.odometerKm }

        val maxFillKm = combinedFillUps.maxOfOrNull { it.odometerKm }
        val maxSvcKm = log.services.maxOfOrNull { it.odometerKm }
        val odometerKm = listOfNotNull(imported?.odometerKm, maxFillKm, maxSvcKm).maxOrNull()

        val fullIndices = combinedFillUps.indices.filter { combinedFillUps[it].fullTank }
        val avgKmL =
            if (fullIndices.size >= 2) {
                val first = fullIndices.first()
                val last = fullIndices.last()
                val dist = combinedFillUps[last].odometerKm - combinedFillUps[first].odometerKm
                val litres = combinedFillUps.subList(first + 1, last + 1).sumOf { it.litres }
                if (dist > 0 && litres > 0.0) dist / litres else imported?.avgKmPerLitre
            } else {
                imported?.avgKmPerLitre
            }

        val lastFullKm = combinedFillUps.lastOrNull { it.fullTank }?.odometerKm
        val estRange =
            if (avgKmL != null && tankLitres > 0 && combinedFillUps.lastOrNull()?.fullTank == true) {
                val driven = if (odometerKm != null && lastFullKm != null) (odometerKm - lastFullKm).coerceAtLeast(0) else 0
                (avgKmL * tankLitres - driven).roundToInt().coerceAtLeast(0)
            } else {
                null
            }

        val latestLocalServiceByName =
            log.services
                .groupBy { it.itemName.lowercase() }
                .mapValues { (_, list) -> list.maxBy { it.odometerKm } }

        val mergedServices =
            buildList {
                val seenNames = mutableSetOf<String>()
                imported?.services?.forEach { svc ->
                    seenNames.add(svc.name.lowercase())
                    val localNewer = latestLocalServiceByName[svc.name.lowercase()]?.takeIf { it.odometerKm > (svc.lastKm ?: -1) }
                    if (localNewer != null) {
                        val left =
                            if (svc.everyKm != null && odometerKm != null) {
                                (localNewer.odometerKm + svc.everyKm) - odometerKm
                            } else {
                                svc.kmLeft
                            }
                        add(svc.copy(lastKm = localNewer.odometerKm, lastDate = localNewer.date, kmLeft = left))
                    } else {
                        val left =
                            if (svc.everyKm != null && svc.lastKm != null && odometerKm != null) {
                                (svc.lastKm + svc.everyKm) - odometerKm
                            } else {
                                svc.kmLeft
                            }
                        add(svc.copy(kmLeft = left))
                    }
                }
                latestLocalServiceByName.forEach { (key, local) ->
                    if (key !in seenNames) {
                        add(
                            GoodmilesServiceSummary(
                                name = local.itemName,
                                everyKm = null,
                                everyMonths = null,
                                lastKm = local.odometerKm,
                                lastDate = local.date,
                                kmLeft = null,
                            ),
                        )
                    }
                }
            }.sortedBy { it.kmLeft ?: Int.MAX_VALUE }

        return GoodmilesVehicleSummary(
            name = baseName,
            odometerKm = odometerKm,
            tankLitres = tankLitres,
            avgKmPerLitre = avgKmL,
            estimatedRangeKm = estRange,
            fillUps = combinedFillUps.reversed(),
            services = mergedServices,
            papers = imported?.papers.orEmpty(),
        )
    }
}
