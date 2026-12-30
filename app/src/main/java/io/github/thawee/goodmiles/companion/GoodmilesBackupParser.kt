package io.github.thawee.goodmiles.companion

import kotlin.math.roundToInt

data class GoodmilesVehicleSummary(
    val name: String,
    val odometerKm: Int?,
    val tankLitres: Int?,
    val avgKmPerLitre: Double?,
    val estimatedRangeKm: Int?,
    val fillUps: List<GoodmilesFillUpSummary>,
    val services: List<GoodmilesServiceSummary>,
)

data class GoodmilesFillUpSummary(
    val date: String,
    val odometerKm: Int,
    val litres: Double,
    val totalCost: Double?,
    val fullTank: Boolean,
)

data class GoodmilesServiceSummary(
    val name: String,
    val everyKm: Int?,
    val everyMonths: Int?,
    val lastKm: Int?,
    val lastDate: String?,
    val kmLeft: Int?,
)

/** Parses a Goodmiles Maintenance & Fuel JSON backup so your van's records are readable on your phone. */
object GoodmilesBackupParser {
    @Suppress("UNCHECKED_CAST")
    fun parse(jsonText: String): GoodmilesVehicleSummary {
        val root = SimpleJson.parseObject(jsonText)
        val cars = root.arr("cars").mapNotNull { it as? Map<String, Any?> }
        require(cars.isNotEmpty()) { "Backup has no vehicles" }
        val activeId = root.longVal("activeCarId")
        val car = cars.firstOrNull { it.longVal("id") == activeId } ?: cars.first()
        val carId = car.longVal("id") ?: 1L
        val name = car.str("name") ?: "My Van"
        val tankLitres = car.intVal("tankLitres")

        var odometerKm: Int? = null
        root.arr("odometers").mapNotNull { it as? Map<String, Any?> }.forEach { o ->
            if ((o.longVal("carId") ?: carId) == carId) {
                val km = o.intVal("km") ?: o.intVal("odometerKm")
                if (km != null && km >= 0 && (odometerKm == null || km > odometerKm)) odometerKm = km
            }
        }

        val fillUps =
            root.arr("fillUps").mapNotNull { it as? Map<String, Any?> }.mapNotNull { f ->
                if ((f.longVal("carId") ?: carId) != carId) return@mapNotNull null
                val km = f.intVal("odometerKm") ?: 0
                if (odometerKm == null || km > odometerKm) odometerKm = km
                val day = f.longVal("day")
                val dateLabel = f.str("date") ?: day?.let { runCatching { java.time.LocalDate.ofEpochDay(it).toString() }.getOrNull() }.orEmpty()
                GoodmilesFillUpSummary(
                    date = dateLabel,
                    odometerKm = km,
                    litres = f.doubleVal("litres") ?: 0.0,
                    totalCost = f.doubleVal("baht") ?: f.doubleVal("cost"),
                    fullTank = f.boolVal("full", true),
                )
            }.sortedBy { it.odometerKm }

        val avgKmL = computeAverageKmPerLitre(fillUps)
        val lastFullKm = fillUps.lastOrNull { it.fullTank }?.odometerKm
        val estRange =
            if (avgKmL != null && tankLitres != null && tankLitres > 0) {
                val drivenSinceFull = if (odometerKm != null && lastFullKm != null) (odometerKm - lastFullKm).coerceAtLeast(0) else 0
                (avgKmL * tankLitres - drivenSinceFull).roundToInt().coerceAtLeast(0)
            } else {
                null
            }

        val recordsByItem = mutableMapOf<Long, Pair<Int?, String?>>()
        root.arr("records").mapNotNull { it as? Map<String, Any?> }.forEach { r ->
            val itemId = r.longVal("itemId") ?: return@forEach
            val km = r.intVal("odometerKm")
            val day = r.longVal("day")
            val date = r.str("date") ?: day?.let { runCatching { java.time.LocalDate.ofEpochDay(it).toString() }.getOrNull() }
            val prev = recordsByItem[itemId]
            if (prev == null || (km != null && (prev.first == null || km > prev.first!!))) {
                recordsByItem[itemId] = km to date
            }
        }

        val services =
            root.arr("items").mapNotNull { it as? Map<String, Any?> }.mapNotNull { item ->
                if ((item.longVal("carId") ?: carId) != carId) return@mapNotNull null
                val id = item.longVal("id") ?: return@mapNotNull null
                val everyKm = item.intVal("everyKm")
                val everyMonths = item.intVal("everyMonths")
                val (lastKm, lastDate) = recordsByItem[id] ?: (null to null)
                val kmLeft =
                    if (everyKm != null && lastKm != null && odometerKm != null) {
                        (lastKm + everyKm) - odometerKm
                    } else {
                        null
                    }
                GoodmilesServiceSummary(
                    name = item.str("name") ?: "Service",
                    everyKm = everyKm,
                    everyMonths = everyMonths,
                    lastKm = lastKm,
                    lastDate = lastDate,
                    kmLeft = kmLeft,
                )
            }.sortedBy { it.kmLeft ?: Int.MAX_VALUE }

        return GoodmilesVehicleSummary(
            name = name,
            odometerKm = odometerKm,
            tankLitres = tankLitres,
            avgKmPerLitre = avgKmL,
            estimatedRangeKm = estRange,
            fillUps = fillUps.reversed(),
            services = services,
        )
    }

    private fun computeAverageKmPerLitre(sorted: List<GoodmilesFillUpSummary>): Double? {
        val fullIndices = sorted.indices.filter { sorted[it].fullTank }
        if (fullIndices.size < 2) return null
        val first = fullIndices.first()
        val last = fullIndices.last()
        val distance = sorted[last].odometerKm - sorted[first].odometerKm
        val litres = sorted.subList(first + 1, last + 1).sumOf { it.litres }
        if (distance <= 0 || litres <= 0.0) return null
        return distance / litres
    }
}
