package io.github.thawee.goodmiles.companion

import org.junit.Assert.*
import org.junit.Test

class CompanionStatusTest {
    @Test fun todaySummaryIncludesOfflineQueueAndTripEdits() {
        assertEquals("No changes waiting to sync", pendingSummary(0, 0, false))
        assertEquals("1 record waiting to sync", pendingSummary(1, 0, false))
        assertEquals("2 records · 1 stop · trip changes waiting to sync", pendingSummary(2, 1, true))
    }

    @Test fun localTripDocumentIncludesUnsyncedStateAndRemainsCompatible() {
        val plan = TripPlanModel(title = "Tomorrow")
        val unsynced = encodeLocalTripPlan(plan, true)
        assertEquals(true, SimpleJson.parseObject(unsynced)["_phoneDirty"])
        assertEquals(plan, TripPlanCodec.decode(unsynced))
        assertEquals(false, SimpleJson.parseObject(encodeLocalTripPlan(plan, false))["_phoneDirty"])
    }

    @Test fun disconnectedAndUnpairedNeverClaimSyncReady() {
        assertEquals(CompanionStatus("Phone only", StatusTone.NEUTRAL), vanSyncStatus(false, false, 0, false))
        assertEquals("Cabin offline", vanSyncStatus(false, true, 0, false).label)
        assertEquals("3 waiting to sync", vanSyncStatus(false, false, 3, false).label)
        assertEquals("Up to date", vanSyncStatus(true, true, 0, false).label)
    }

    @Test fun watchReadinessRequiresEnabledConfiguredAndFreshSensors() {
        fun status(enabled: Boolean = true, count: Int = 1, permissions: Boolean = true, bluetooth: Boolean = true, fresh: Boolean = true, night: Boolean = false) =
            bluetoothWatchStatus(false, enabled, permissions, bluetooth, count, fresh, night)
        assertEquals("Phone watch off", status(enabled = false).label)
        assertEquals("Add a sensor", status(count = 0).label)
        assertEquals("Bluetooth permission needed", status(permissions = false).label)
        assertEquals("Bluetooth is off", status(bluetooth = false).label)
        assertEquals("Waiting for sensors", status(fresh = false, night = true).label)
        assertEquals("Watching tonight", status(night = true).label)
        assertEquals(StatusTone.CAUTION, status(bluetooth = false, night = true).tone)
        assertEquals("Some sensors missing", bluetoothWatchStatus(false, true, true, true, 2, true, true, missingReadings = true).label)
    }

    @Test fun queueReceiptPreservesNewAndEditedItems() {
        val sent = QueuedTripItem(1, "Submitted", "https://example.com")
        val added = QueuedTripItem(2, "Added during sync", "https://example.com/new")
        val edited = sent.copy(name = "Edited during sync")
        assertEquals(listOf(added), removeConfirmedQueueItems(listOf(sent, added), setOf(sent)))
        assertEquals(listOf(edited, added), removeConfirmedQueueItems(listOf(edited, added), setOf(sent)))
        assertEquals(listOf(sent), removeConfirmedQueueItems(listOf(sent), emptySet()))
    }

    @Test fun cachedStatusNeverLooksLiveAndDoesNotInventUnknownContactTimes() {
        assertEquals("Cabin connected · readings update automatically", cabinContactSummary(true, true, null, 1_000_000))
        assertEquals("Cabin offline · no saved status yet", cabinContactSummary(false, false, null, 1_000_000))
        assertEquals("Saved Cabin status · last contact time unknown", cabinContactSummary(false, true, null, 1_000_000))
        assertEquals("Saved Cabin status · last contact time unknown", cabinContactSummary(false, true, 2_000_000, 1_000_000))
        assertEquals("Saved Cabin status · received 5m ago", cabinContactSummary(false, true, 700_000, 1_000_000))
        assertEquals("Saved Cabin status · received 2d ago", cabinContactSummary(false, true, 1, 172_800_001))
    }

    @Test fun supportStatusReportsUnconfirmedSavesAndRecoveryWithoutRecordPayloads() {
        val report = phoneSupportSummary("test", 37, "Cabin offline", "Phone watch off", "2 records waiting to sync",
            listOf("trip-plan.json"), listOf(DocumentRecovery("campsite-diary.json", false)))
        assertTrue(report.contains("Waiting to save: trip-plan.json"))
        assertTrue(report.contains("campsite-diary.json: no readable saved copy"))
        assertTrue(report.contains("2 records waiting to sync"))
        assertFalse(report.contains("no pending save failures"))
    }
}
