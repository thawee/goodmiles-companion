package io.github.thawee.goodmiles.companion

/** Old Cabin versions did not expose grey-tank freshness, so their OK cannot establish health. */
fun DeviceRemote.isFreshReading(): Boolean = fresh ?: (headline != null && kind != BleCampKind.GREY_TANK.name)

fun directRecoveryDevices(saved: List<SavedBleDevice>, cabin: List<DeviceRemote>?, enabled: Boolean): List<SavedBleDevice> {
    if (!enabled) return emptyList()
    if (cabin == null) return saved
    val reporting = cabin.filter(DeviceRemote::isFreshReading).map { it.address.uppercase() }.toSet()
    // Broadcast listeners coexist. A missing GATT reading does not prove Cabin released its connection.
    return saved.filter { it.kind.broadcastsOnly && it.address.uppercase() !in reporting }
}

fun waterDaysLeft(litres: Double?, dailyUse: Double): Double? =
    litres?.takeIf { it.isFinite() && it >= 0 && dailyUse.isFinite() && dailyUse > 0 }?.div(dailyUse)
