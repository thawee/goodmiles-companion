package io.github.thawee.goodmiles.companion

import org.junit.Assert.*
import org.junit.Test

class SavedRoutePlacesTest {
    private fun stop(id: Long, lat: Double, lon: Double, name: String = "Stop $id") = TripStopModel(id, name, latitude = lat, longitude = lon)

    @Test fun findsPlacesBesideWholeSegmentsRatherThanOnlyEndpointsOrMidpoint() {
        val stops = listOf(stop(1, 0.0, 1.0), stop(2, 0.0, 3.0))
        val places = listOf(
            PlacesProfile(id = "near", name = "Water", latitude = 0.04, longitude = 1.2),
            PlacesProfile(id = "far", name = "Too far", latitude = 1.0, longitude = 2.0),
            PlacesProfile(id = "missing", name = "No GPS"),
            PlacesProfile(id = "bad", name = "Bad GPS", latitude = Double.NaN, longitude = 1.0),
        )
        val matches = savedPlacesAlongRoute(places, stops, estimatedLegs(stops, 60.0))
        assertEquals(listOf("near"), matches.map { it.place.id })
        assertEquals(2L, matches.single().beforeStopId)
        assertEquals(4.45, matches.single().distanceKm, 0.02)
    }

    @Test fun usesLoadedBendsAndChoosesTheCorrectDestination() {
        val stops = listOf(stop(1, 0.0, 1.0), stop(2, 0.0, 2.0), stop(3, 0.0, 3.0))
        val place = PlacesProfile(name = "Camp on bend", latitude = 1.0, longitude = 2.5)
        val legs = mapOf(3L to DriveLeg(300.0, 5.0, listOf(RoutePoint(0.0, 2.0), RoutePoint(1.0, 2.5), RoutePoint(0.0, 3.0))))
        assertTrue(savedPlacesAlongRoute(listOf(place), stops, estimatedLegs(stops, 60.0)).isEmpty())
        val match = savedPlacesAlongRoute(listOf(place), stops, legs).single()
        assertEquals(3L, match.beforeStopId)
        assertEquals(0.0, match.distanceKm, 1e-7)
    }

    @Test fun handlesDateLineAndRepeatedPointsAndUsesEndpointsOutsideSegment() {
        assertEquals(5.56, routeSegmentDistanceKm(RoutePoint(.05, 180.0), RoutePoint(0.0, 179.0), RoutePoint(0.0, -179.0)), .02)
        assertEquals(111.19, routeSegmentDistanceKm(RoutePoint(0.0, 0.0), RoutePoint(0.0, 1.0), RoutePoint(0.0, 2.0)), .02)
        assertEquals(111.19, routeSegmentDistanceKm(RoutePoint(0.0, 2.0), RoutePoint(0.0, 1.0), RoutePoint(0.0, 1.0)), .02)
    }

    @Test fun avoidsDuplicateAddsAndDoesNotUseSkippedOrUnlocatedLegs() {
        val stops = listOf(stop(1, 1.0, 1.0), stop(2, 1.0, 2.0, "My camp"))
        val place = PlacesProfile(id = "camp", name = "My camp", latitude = 1.0, longitude = 2.0)
        val legs = estimatedLegs(stops, 60.0)
        val matches = savedPlacesAlongRoute(listOf(place, place), stops, legs)
        assertEquals(1, matches.size)
        assertTrue(matches.single().alreadyInTrip)
        assertTrue(savedPlacesAlongRoute(listOf(place), listOf(stops.first(), stops.last().copy(skipped = true)), legs).isEmpty())
        assertTrue(savedPlacesAlongRoute(listOf(place), emptyList(), emptyMap()).isEmpty())
        assertTrue(savedPlacesAlongRoute(listOf(place), stops, mapOf(2L to DriveLeg(0.0, 0.0, emptyList()))).isEmpty())
    }
}
