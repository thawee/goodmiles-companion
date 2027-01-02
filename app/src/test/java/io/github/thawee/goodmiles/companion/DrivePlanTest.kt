package io.github.thawee.goodmiles.companion

import org.junit.Assert.*
import org.junit.Test

class DrivePlanTest {
    private val start = TripStopModel(1, "Start", "Day 1", latitude = 15.0, longitude = 101.0)
    private val camp = TripStopModel(2, "Camp", "Day 1", "private", 15.2, 102.0,
        kind = "camp", campInfo = "door code", feeBaht = 300.0, url = "https://example.org/private")
    private val end = TripStopModel(3, "End", "Day 2", latitude = 16.0, longitude = 102.0)
    private val stops = listOf(start, camp, end)
    private val plan = TripPlanModel(stops = stops)

    @Test fun budgetUsesUnroundedRoadLegsWhenAvailable() {
        val estimate = TripForecaster.estimateRouteDiesel(plan, null, null, 33.0, routedKm = 285.85)!!
        assertTrue(estimate.fromRoadRoute)
        assertEquals(286, estimate.roadDistanceKm)
        assertEquals(993, estimate.estimatedCostThb)
        assertFalse(TripForecaster.estimateRouteDiesel(plan, null, null)!!.fromRoadRoute)
        assertNull(TripForecaster.estimateRouteDiesel(plan, null, null, routedKm = Double.NaN))
    }

    @Test fun dropAndSchedulePreserveStopMetadataAndReassignDays() {
        val dropped = plan.dropStop(2, 1)
        assertEquals(listOf(start, end, camp.copy(dayLabel = "Day 2")), dropped.stops)
        assertEquals(dropped.stops, plan.schedule(2, "Day 2").stops)
        assertEquals(plan.stops, dropped.schedule(2, "Day 1").stops)
        assertEquals(plan, plan.dropStop(2, 10))
    }

    @Test fun morningLegCountsOnceAndOvernightSuggestionUsesTimeRemaining() {
        val legs = estimatedLegs(stops, 60.0)
        val days = drivingDays(stops, legs, 1.0)
        assertEquals(2, days.size)
        assertEquals(legs.getValue(2).km, days[0].km, 0.0001)
        assertEquals(legs.getValue(3).km, days[1].km, 0.0001)
        assertEquals(2L, days.first().overnight!!.first)
        assertEquals(1.0, days[0].overnight!!.second * days[0].hours, 0.0001)
        val oneDay = drivingDays(stops.map { it.copy(dayLabel = null) }, legs, 3.0).single()
        assertEquals(3L, oneDay.overnight!!.first)
        assertEquals(3.0, days[0].hours + oneDay.overnight!!.second * days[1].hours, 0.0001)
    }

    @Test fun missingGpsNeverCreatesBypassLeg() {
        val input = listOf(start, camp.copy(latitude = null), end)
        val legs = estimatedLegs(input, 60.0)
        assertTrue(legs.isEmpty())
        assertTrue(drivingDays(input, legs, 5.0).all { it.incomplete && it.overnight == null })
    }

    @Test fun passengerShareExcludesPrivateDataAndPreservesDayOrder() {
        val payload = itineraryShare(plan.copy(stops = listOf(start, camp, end.copy(skipped = true))))
        assertFalse(payload.contains("private"))
        assertFalse(payload.contains("door code"))
        val imported = parseImport(ImportRequest(payload))
        assertEquals(listOf("Start", "Camp"), imported.map { it.name })
        assertEquals("Day 1", imported.last().dayLabel)
        assertNull(imported.last().feeBaht)
        assertEquals("camp", imported.last().kind)
        assertTrue(runCatching { parseImport(ImportRequest(payload.replace("15.2", "115.2"))) }.isFailure)
    }

    @Test fun identifiesRepeatedPinsButKeepsDifferentUnresolvedWaypoints() {
        val incoming = TripImports.parse("https://www.google.com/maps/dir/Bangkok/Pai/Mae+Hong+Son/")
        assertEquals(3, incoming.map { it.url }.distinct().size)
        assertTrue(duplicateStops(stops, incoming).isEmpty())
        assertEquals(setOf(0, 2), duplicateStops(stops, listOf(camp.copy(latitude = 15.2001), incoming[0], incoming[0])))
        val inserted = plan.insertStops(incoming, 1, 1L)
        assertEquals(6, inserted.stops.map { it.id }.distinct().size)
        assertEquals(camp, inserted.stops[4])
    }

    @Test fun osrmUsesRoadGeometryAndConvertsUnits() {
        val json = """{"code":"Ok","routes":[{"legs":[{"distance":12500,"duration":900,"steps":[{"geometry":{"coordinates":[[101,15],[101,15.2],[102,15.2]]}}]}]}]}"""
        val leg = RouteServices.parseRoute(json, stops.take(2)).getValue(2)
        assertEquals(12.5, leg.km, 0.001)
        assertEquals(0.25, leg.hours, 0.001)
        assertEquals(15.2, leg.along(0.5).lat, 0.0001)
        assertTrue(runCatching { RouteServices.parseRoute(json, stops) }.isFailure)
        assertTrue(runCatching { RouteServices.parseRoute("""{"code":"NoRoute"}""", stops) }.isFailure)
    }

    @Test fun tagsWarnForMetricClearanceWithoutGuessingOtherUnits() {
        val json = """{"elements":[{"center":{"lat":18.5,"lon":98.4},"tags":{"maxheight":"2.7 m","maxwidth":"6'","access":"private"}},{"lat":18.7,"lon":98.5,"tags":{"tourism":"caravan_site","drinking_water":"yes"}}]}"""
        val features = RouteServices.parseFeatures(json)
        assertEquals("limits", features.first().kind)
        val warnings = features.first().checks(2.7, 2.4)
        assertEquals(1, warnings.count { it.contains("exceeds") })
        assertTrue(warnings.contains("access private"))
        assertTrue(features.first().checks(null, null).none { it.contains("exceeds") })
        assertEquals("camp", features.last().kind)
        assertTrue(features.last().details.contains("water yes"))
        assertTrue(RouteServices.query(features[0].point, "limits").contains("maxheight"))
    }
}
