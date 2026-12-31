package io.github.thawee.goodmiles.companion

import org.junit.Assert.*
import org.junit.Test

class SuiteIntegrationTest {
    private val fill = PhoneFillUpEntry(1720000000000L, "2026-01-01", 20454, 1100, 12.5, 350)
    private val service = PhoneServiceEntry(22, fill.date, fill.epochDay, "Oil", 1100, 800)

    @Test fun acknowledgeOnlyUnchangedSentRecords() {
        val sent = PhoneVanLogbook(listOf(fill, fill.copy(id = 14)), listOf(service))
        val payload = VanLoggerCodec.encodePendingSyncPayload(sent)
        assertTrue(payload.contains(fill.id.toString()))
        val receipt = """{"acceptedFills":[1720000000000,18],"acceptedServices":[22]}"""
        val current = sent.copy(fillUps = sent.fillUps + fill.copy(id = 18), services = listOf(service.copy(costThb = 900)))
        val result = VanLoggerCodec.applyReceipt(current, sent, receipt)!!
        assertEquals(listOf(14L, 18L), result.pendingFillUps.map { it.id })
        assertEquals(current.services, result.pendingServices)
        assertTrue(VanLoggerCodec.applyReceipt(sent, sent, receipt)!!.pendingServices.isEmpty())
        assertNull(VanLoggerCodec.applyReceipt(current, sent, "Added one"))
    }

    @Test fun expenseDistanceSurvivesRestart() {
        val log = PhoneVanLogbook(expenses = listOf(TripExpenseEntry(1, fill.date, ExpenseCategory.TOLL, "Bridge", 60)), tripDistanceKm = 24)
        assertEquals(2.5, VanLoggerCodec.decodeLogbook(VanLoggerCodec.encodeLogbook(log)).costPerKm!!, 0.001)
        assertNull(log.copy(tripDistanceKm = 0).costPerKm)
    }

    @Test fun cabinStatusCarriesModeAndFreshness() {
        val status = CabinRemoteClient.parseStatus("""{"mode":"SLEEP","devices":[{"fresh":false},{"fresh":true,"litresLeft":38.5}]}""")
        assertEquals("SLEEP", status.mode)
        assertEquals(false, status.devices.first().fresh)
        assertEquals(38.5, status.devices.last().litresLeft!!, 0.01)
        assertNull(CabinRemoteClient.parseStatus("{}").mode)
    }

    @Test fun offlineSheetKeepsNotesAndGaps() {
        val plan = TripPlanModel(stops = listOf(
            TripStopModel(1, "Lake", note = "West gate", latitude = 12.4, longitude = 99.5),
            TripStopModel(2, "Hill"), TripStopModel(3, "Skip me", skipped = true)))
        val pack = PackingChecklistModel(listOf("Tent", "Stove"), setOf("Tent"))
        val checks = tripChecks(null, GoodmilesRemote("connected", rangeKm = 45), 90, plan, pack, true)
        assertTrue(checks.any { it.contains("Hill") })
        assertTrue(checks.any { it.contains("45 km") })
        val sheet = offlineTripSheet(plan, null, checks, pack)
        listOf("West gate", "12.4, 99.5", "GPS missing", "□ Stove").forEach { assertTrue(it, sheet.contains(it)) }
        assertFalse(sheet.contains("Skip me") || sheet.contains("□ Tent"))
    }

    @Test fun partialFillHidesLoggedRange() {
        val second = fill.copy(id = 2, odometerKm = 1225)
        val log = PhoneVanLogbook(listOf(fill, second))
        assertEquals(750, VanLoggerCodec.mergedVehicleSummary(null, log)?.estimatedRangeKm)
        val partial = second.copy(id = 3, fullTank = false, odometerKm = 1300)
        assertNull(VanLoggerCodec.mergedVehicleSummary(null, log.copy(fillUps = log.fillUps + partial))?.estimatedRangeKm)
    }

    @Test fun readinessFlagsCalendarMileageAndExpiredDocuments() {
        val vehicle = GoodmilesVehicleSummary("Van", 9000, 75, null, null, emptyList(),
            listOf(GoodmilesServiceSummary("Oil", 10000, null, 0, null, 1000),
                GoodmilesServiceSummary("Filter", null, 6, null, "2025-01-01", null)),
            listOf(GoodmilesPaperSummary("Tax", "RoadTax", "2025-12-01", 60, 30, null, null)))
        val checks = tripChecks(vehicle, null, 1200, TripPlanModel(), PackingChecklistModel(), false,
            java.time.LocalDate.of(2026, 1, 1))
        listOf("Oil due in 1000", "Filter was due", "Tax expired", "range unavailable").forEach { phrase ->
            assertTrue(phrase, checks.any { phrase in it })
        }
    }

    @Test fun repeatedVisitsUseCoordinates() {
        val entry = CampsiteDiaryEntry(1, "Lake", fill.date, 5, latitude = 12.0, longitude = 99.0)
        assertEquals(entry.visitKey(), entry.copy(name = "Lake camp", latitude = 12.00001).visitKey())
        assertNotEquals(entry.visitKey(), entry.copy(latitude = 13.0).visitKey())
    }
}
