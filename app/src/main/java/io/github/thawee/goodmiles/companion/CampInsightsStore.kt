package io.github.thawee.goodmiles.companion

import android.content.Context

class CampInsightsStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("camp_insights", Context.MODE_PRIVATE)

    var dailyWaterLitres: Double
        get() = prefs.getString("daily_water_litres", null)?.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 } ?: 10.0
        set(value) { if (value.isFinite() && value > 0) prefs.edit().putString("daily_water_litres", value.toString()).apply() }

    fun saveReport(report: OvernightReport) {
        val json = mapOf(
            "started" to report.startedAtMs, "ended" to report.endedAtMs,
            "batteries" to report.batteries.map { b ->
                mapOf("address" to b.address, "name" to b.name, "first" to b.firstPercent, "last" to b.lastPercent, "from" to b.firstAtMs, "to" to b.lastAtMs)
            },
        )
        prefs.edit().putString("overnight", SimpleJson.encode(json)).apply()
    }

    fun loadReport(): OvernightReport? = runCatching {
        val json = SimpleJson.parseObject(prefs.getString("overnight", null) ?: return null)
        OvernightReport(
            startedAtMs = (json["started"] as Number).toLong(),
            endedAtMs = (json["ended"] as? Number)?.toLong(),
            batteries = (json["batteries"] as List<*>).map { entry ->
                val b = entry as Map<*, *>
                OvernightBattery(b["address"] as String, b["name"] as String, (b["first"] as Number).toInt(), (b["last"] as Number).toInt(), (b["from"] as Number).toLong(), (b["to"] as Number).toLong())
            },
        )
    }.getOrNull()
}
