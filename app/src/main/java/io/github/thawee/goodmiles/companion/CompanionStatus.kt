package io.github.thawee.goodmiles.companion

internal enum class StatusTone { NORMAL, CAUTION, NEUTRAL }
internal data class CompanionStatus(val label: String, val tone: StatusTone)

internal fun vanSyncStatus(connected: Boolean, paired: Boolean, pending: Int, syncing: Boolean): CompanionStatus =
    when {
        syncing -> CompanionStatus("Syncing records", StatusTone.NORMAL)
        pending > 0 -> CompanionStatus("$pending waiting to sync", StatusTone.CAUTION)
        connected -> CompanionStatus("Up to date", StatusTone.NORMAL)
        paired -> CompanionStatus("Cabin offline", StatusTone.NEUTRAL)
        else -> CompanionStatus("Phone only", StatusTone.NEUTRAL)
    }

internal fun bluetoothWatchStatus(
    cabinConnected: Boolean,
    enabled: Boolean,
    permissions: Boolean,
    bluetoothOn: Boolean,
    configuredDevices: Int,
    freshReadings: Boolean,
    nightOn: Boolean,
    missingReadings: Boolean = false,
): CompanionStatus = when {
    !enabled && !nightOn -> CompanionStatus("Phone watch off", StatusTone.NEUTRAL)
    configuredDevices == 0 -> CompanionStatus("Add a sensor", StatusTone.NEUTRAL)
    !cabinConnected && !permissions -> CompanionStatus("Bluetooth permission needed", StatusTone.CAUTION)
    !cabinConnected && !bluetoothOn -> CompanionStatus("Bluetooth is off", StatusTone.CAUTION)
    !freshReadings -> CompanionStatus("Waiting for sensors", StatusTone.CAUTION)
    missingReadings -> CompanionStatus("Some sensors missing", StatusTone.CAUTION)
    nightOn -> CompanionStatus("Watching tonight", StatusTone.NORMAL)
    cabinConnected -> CompanionStatus("Cabin connected", StatusTone.NORMAL)
    else -> CompanionStatus("Phone watch active", StatusTone.NORMAL)
}

/** A response only acknowledges submitted, unchanged items; retain anything added during sync. */
internal fun removeConfirmedQueueItems(current: List<QueuedTripItem>, confirmed: Set<QueuedTripItem>): List<QueuedTripItem> =
    current.filterNot { it in confirmed }

/** Keep unsynced state in the same atomic document as the edits it describes. */
internal fun encodeLocalTripPlan(plan: TripPlanModel, dirty: Boolean): String =
    SimpleJson.encode(SimpleJson.parseObject(TripPlanCodec.encode(plan)) + ("_phoneDirty" to dirty))

internal fun countLabel(count: Int, noun: String): String = "$count $noun" + if (count == 1) "" else "s"

internal fun pendingSummary(records: Int, stops: Int, tripDirty: Boolean): String {
    val waiting = listOfNotNull(
        countLabel(records, "record").takeIf { records > 0 },
        countLabel(stops, "stop").takeIf { stops > 0 },
        "trip changes".takeIf { tripDirty },
    )
    return if (waiting.isEmpty()) "No changes waiting to sync"
    else waiting.joinToString(" · ").replaceFirstChar(Char::uppercase) + " waiting to sync"
}

internal fun cabinContactSummary(connected: Boolean, hasSavedStatus: Boolean, receivedAtMs: Long?, nowMs: Long): String {
    if (connected) return "Cabin connected · readings update automatically"
    if (!hasSavedStatus) return "Cabin offline · no saved status yet"
    if (receivedAtMs == null || receivedAtMs <= 0 || receivedAtMs > nowMs + 60_000) {
        return "Saved Cabin status · last contact time unknown"
    }
    val minutes = (nowMs - receivedAtMs).coerceAtLeast(0) / 60_000
    val age = when {
        minutes == 0L -> "less than a minute ago"
        minutes < 60 -> "${minutes}m ago"
        minutes < 1440 -> "${minutes / 60}h ago"
        else -> "${minutes / 1440}d ago"
    }
    return "Saved Cabin status · received $age"
}

internal fun phoneSupportSummary(
    version: String,
    androidApi: Int,
    cabin: String,
    watch: String,
    pending: String,
    failedFiles: List<String>,
    recoveries: List<DocumentRecovery>,
): String = buildString {
    appendLine("Goodmiles Companion $version · Android API $androidApi")
    appendLine(cabin)
    appendLine("Bluetooth: $watch")
    appendLine(pending)
    appendLine(if (failedFiles.isEmpty()) "Phone storage: no pending save failures" else "Waiting to save: ${failedFiles.joinToString()}")
    recoveries.forEach {
        appendLine("${it.name}: " + if (it.usedPrevious) "opened previous saved copy" else "no readable saved copy")
    }
    append("Status only. No locations, addresses or personal records included.")
}
