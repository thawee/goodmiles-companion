package io.github.thawee.goodmiles.companion

import org.junit.Assert.*
import org.junit.Test

class PlannerTest {
    private val pin = TripStopModel(1L, "Pai", latitude = 19.3, longitude = 98.4, kind = "camp", campInfo = "Booking 43", feeBaht = 250.0)
    private val base = TripPlanModel("North", 20L, listOf(pin), "test", 4L, listOf("Water", "Stove"))
    private val gps = base.copy(stops = listOf(pin.copy(visitedAtMs = 500, visitedByGps = true)), revision = 5)

    @Test fun legacyPlanAndFullPayloadRoundTrip() {
        assertEquals(TripPlanModel(), TripPlanCodec.decode("""{"stops":[]}"""))
        assertEquals(gps, TripPlanCodec.decode(TripPlanCodec.encode(gps)))
    }

    @Test fun manualEditAndArrivalMerge() {
        val phone = base.copy(stops = listOf(pin.copy(note = "check in at gate")), packed = listOf("Stove"))
        val result = requireNotNull(reconcile(base, phone, gps.copy(packed = listOf("Water"))))
        assertEquals("check in at gate", result.stops.first().note)
        assertTrue(result.stops.first().visitedByGps)
        assertEquals(listOf("Water", "Stove"), result.packed)
        assertEquals(5L, result.revision)
    }

    @Test fun contradictoryChangesNeverDiscardArrivals() {
        assertNull(reconcile(base, base.removeStop(1), gps))
        assertNull(reconcile(base, base.updateStopStatus(1, skipped = true), gps))
        assertNull(reconcile(base, base.withTitle("Home"), gps.withTitle("Beach")))
        assertNull(reconcile(base, base, gps.copy(tripId = "second")))
    }

    @Test fun onlyFreshCabinOrIdenticalTripCanAutoLink() {
        assertEquals(base, reconcile(null, base, TripPlanModel()))
        assertNull(reconcile(null, base, TripPlanModel(revision = 9)))
        assertNull(reconcile(null, base, TripPlanModel("Someone else")))
        assertEquals(gps, reconcile(null, gps.copy(revision = 4), gps))
    }

    @Test fun concurrentOrderEditsRequireReview() {
        val old = base.addStop("A").addStop("B")
        assertNull(reconcile(old, old.moveStop(1, 1), old.moveStop(1, 2)))
        val result = reconcile(old, old.moveStop(1, 1), old.updateStopStatus(1, visited = true))
        assertTrue(requireNotNull(result).stops[1].isVisited)
    }

    @Test fun pairAddressRequiresPathTokenAndNoExtraComponents() {
        assertEquals("http://192.168.1.5:5000/van_12/", pairedTripUrl("192.168.1.5:5000/van_12"))
        for (raw in listOf("localhost", "http://host/trip/api/", "http://user@host/van/", "http://host/van/?a=b")) {
            assertNull(pairedTripUrl(raw))
        }
    }

    @Test fun portableLibraryHasOneActiveTripAndNoPeerState() {
        val data = listOf(PlannerTrip("test", TripPlanCodec.encode(base), baseline = "peer", synced = 98), newTrip("Fall"))
        val backup = PhoneBackup(mapOf("planner-library.json" to exportLibrary(data)), emptyMap())
        val read = PhoneBackup.read(backup.encode().inputStream())
        val restored = importLibrary(read.files.getValue("planner-library.json"))
        assertEquals(base, restored.first().plan())
        assertTrue(restored.all { it.dirty && it.baseline == null && it.synced == 0L })
        assertTrue(runCatching { importLibrary(exportLibrary(data + data[0])) }.isFailure)
        assertTrue(runCatching { importLibrary(exportLibrary(data.drop(1))) }.isFailure)
    }

    @Test fun manualEstimatesAreIndependentAndHandleMissingReadings() {
        assertEquals(2.0, daysLeft(50.0, 30.0, 120.0)!!, .01)
        assertEquals(1.0, daysLeft(50.0, 156.0, 312.0)!!, .01)
        assertEquals(3.0, daysLeft(90.0, 30.0)!!, .01)
        assertNull(daysLeft(null, 10.0))
        assertNull(daysLeft(101.0, 10.0, 120.0))
        assertNull(daysLeft(100.0, 0.0))
    }

    @Test fun tripDatesIncludeEndpointsAndExcludeOtherFuel() {
        val row = newTrip("Test").copy(start = "2027-01-01", end = "2027-01-02")
        val log = PhoneVanLogbook(
            fillUps = listOf(PhoneFillUpEntry(1,"2027-01-01",1,100,25.0,800),PhoneFillUpEntry(2,"2027-01-03",3,500,20.0,600)),
            expenses = listOf(TripExpenseEntry(3,"2027-01-02",ExpenseCategory.CAMPSITE,"Park",300)))
        assertEquals(1100L, tripSpend(row, log))
        assertNull(tripSpend(row.copy(start = ""), log))
    }

    @Test fun offlinePackIncludesReservationAndFees() {
        val text = offlineTripSheet(base, null, emptyList(), PackingChecklistModel())
        assertTrue(text.contains("Booking 43"))
        assertTrue(text.contains("฿250"))
    }

    @Test fun offlineWeatherKeepsFetchTimeAndMatchesStopId() {
        val at = java.time.LocalDateTime.parse("2027-01-01T09:45")
        val weather = StopForecast(1, 17.0, 28.0, 2.5, null, 12.0, at)
        val sheet = offlineTripSheet(base, null, emptyList(), PackingChecklistModel(),
            forecasts = mapOf(1L to weather, 2L to weather.copy(stopId = 2L, rainMm24h = 99.0)))
        assertTrue(sheet.contains("2027-01-01 09:45"))
        assertTrue(sheet.contains("2.5 mm rain"))
        assertTrue(sheet.contains("12.0 µg/m³"))
        assertFalse(sheet.contains("99.0"))
    }

    @Test fun routePlotFitsAndKeepsNorthUp() {
        val top = pin.copy(latitude = 20.1, longitude = 99.0)
        val points = routePoints(listOf(pin, top))
        assertTrue(points.all { it.x in 0f..1f && it.y in 0f..1f })
        assertTrue(points.first().y > points.last().y)
        assertTrue(points.first().x < points.last().x)
        assertEquals(0.5f, routePoints(listOf(pin)).single().x)
    }
}
