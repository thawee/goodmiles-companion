package io.github.thawee.goodmiles.companion

data class OvernightBattery(
    val address: String,
    val name: String,
    val firstPercent: Int,
    val lastPercent: Int,
    val firstAtMs: Long,
    val lastAtMs: Long,
) {
    val usedPercent: Int get() = firstPercent - lastPercent
    val hours: Double get() = (lastAtMs - firstAtMs).coerceAtLeast(0) / 3_600_000.0
}

data class OvernightReport(val startedAtMs: Long, val endedAtMs: Long? = null, val batteries: List<OvernightBattery> = emptyList()) {
    fun heard(reading: DeviceRemote, nowMs: Long): OvernightReport {
        if (!reading.isFreshReading() || reading.kind !in setOf(BleCampKind.BATTERY.name, BleCampKind.METERED_BATTERY.name)) return this
        val percent = reading.headline?.removeSuffix("%")?.takeIf { reading.headline.endsWith("%") }?.toIntOrNull()?.takeIf { it in 0..100 } ?: return this
        val address = reading.address.uppercase()
        val old = batteries.find { it.address == address }
        val next = old?.copy(name = reading.name, lastPercent = percent, lastAtMs = nowMs)
            ?: OvernightBattery(address, reading.name, percent, percent, nowMs, nowMs)
        return copy(batteries = batteries.filterNot { it.address == address } + next)
    }
}
