package io.github.thawee.goodmiles.companion

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class TripAtlasGeometryTest {
    @Test fun droppedPinUsesThePannedAndZoomedCoordinate() {
        val view = AtlasViewport(TripAtlasGeometry.project(17.0, 101.0), 7.25)
        val point = TripAtlasGeometry.project(18.7883, 98.9853)
        val screen = TripAtlasGeometry.screen(point, view, 1000, 800, 256.0)
        val coordinate = TripAtlasGeometry.coordinateAt(screen.x, screen.y, view, 1000, 800, 256.0)
        assertEquals(18.7883, coordinate.first, 1e-8)
        assertEquals(98.9853, coordinate.second, 1e-8)
    }

    @Test fun droppedPinWrapsTheDateLineAndClampsThePoles() {
        val view = AtlasViewport(TripAtlasGeometry.project(0.0, 179.9), 8.0)
        val screen = TripAtlasGeometry.screen(TripAtlasGeometry.project(5.0, -179.8), view, 1000, 800, 256.0)
        val coordinate = TripAtlasGeometry.coordinateAt(screen.x, screen.y, view, 1000, 800, 256.0)
        assertEquals(5.0, coordinate.first, 1e-8)
        assertEquals(-179.8, coordinate.second, 1e-8)
        val north = TripAtlasGeometry.coordinateAt(500.0, -1e9, view, 1000, 800, 256.0)
        assertEquals(TripAtlasGeometry.MAX_LATITUDE, north.first, 1e-8)
    }

    @Test fun mercatorUsesGeographicCoordinatesAndClampsPoles() {
        val origin = TripAtlasGeometry.project(0.0, 0.0)
        assertEquals(.5, origin.x, 1e-9)
        assertEquals(.5, origin.y, 1e-9)
        val north = TripAtlasGeometry.project(90.0, 180.0)
        assertTrue(north.x.isFinite() && north.y.isFinite())
        assertEquals(0.0, north.x, 1e-9)
        assertEquals(0.0, north.y, 1e-8)
        assertEquals(TripAtlasGeometry.project(TripAtlasGeometry.MAX_LATITUDE, 180.0), north)
    }

    @Test fun fittingCrossesTheDateLineWithoutZoomingOutToTheWholeWorld() {
        val points = listOf(TripAtlasGeometry.project(15.0, 179.8), TripAtlasGeometry.project(15.2, -179.7))
        val view = TripAtlasGeometry.fit(points, 1000, 700, 256.0, 60.0)
        assertTrue(view.zoom > 8)
        points.forEach {
            val screen = TripAtlasGeometry.screen(it, view, 1000, 700, 256.0)
            assertTrue(screen.x in 59.9..940.1)
            assertTrue(screen.y in 59.9..640.1)
        }
    }

    @Test fun singleStopFitsAndRemainsAtViewportCenter() {
        val point = TripAtlasGeometry.project(18.7883, 98.9853)
        val view = TripAtlasGeometry.fit(listOf(point), 400, 700, 256.0, 50.0)
        val screen = TripAtlasGeometry.screen(point, view, 400, 700, 256.0)
        assertEquals(16.0, view.zoom, 0.0)
        assertEquals(200.0, screen.x, 1e-8)
        assertEquals(350.0, screen.y, 1e-8)
    }

    @Test fun zoomKeepsTheGeographicLocationUnderTheFinger() {
        val point = TripAtlasGeometry.project(18.7883, 98.9853)
        val view = AtlasViewport(TripAtlasGeometry.project(18.0, 98.0), 6.0)
        val before = TripAtlasGeometry.screen(point, view, 1000, 800, 256.0)
        val afterView = TripAtlasGeometry.transform(view, 1000, 800, 256.0, before.x, before.y, 0.0, 0.0, 2.0)
        val after = TripAtlasGeometry.screen(point, afterView, 1000, 800, 256.0)
        assertEquals(before.x, after.x, 1e-8)
        assertEquals(before.y, after.y, 1e-8)
    }

    @Test fun panningMovesStopsWithTheGestureAndWrapsLongitude() {
        val point = TripAtlasGeometry.project(0.0, 179.9)
        val view = AtlasViewport(point, 5.0)
        val moved = TripAtlasGeometry.transform(view, 600, 800, 256.0, 300.0, 400.0, 80.0, -40.0, 1.0)
        val screen = TripAtlasGeometry.screen(point, moved, 600, 800, 256.0)
        assertEquals(380.0, screen.x, 1e-8)
        assertEquals(360.0, screen.y, 1e-8)
        assertTrue(moved.center.x in 0.0..1.0)
    }

    @Test fun visibleTilesAreBoundedWrappedAndCoverTheViewport() {
        val view = AtlasViewport(AtlasPoint(.9999, .5), 5.4)
        val tiles = TripAtlasGeometry.tiles(view, 1080, 1920, 768.0)
        assertTrue(tiles.size in 1..20)
        assertTrue(tiles.all { it.tile.zoom == 5 && it.tile.x in 0 until 32 && it.tile.y in 0 until 32 })
        assertTrue(tiles.minOf { it.left } <= 0)
        assertTrue(tiles.minOf { it.top } <= 0)
        assertTrue(tiles.maxOf { it.left + it.size } >= 1080)
        assertTrue(tiles.maxOf { it.top + it.size } >= 1920)
        assertTrue(tiles.any { it.tile.x == 0 })
        assertTrue(tiles.any { it.tile.x == 31 })
    }

    @Test fun tmsAndXyzArchivesAddressDifferentRows() {
        val tile = AtlasTile(4, 7, 3)
        assertEquals(12, TripAtlasGeometry.mbtilesRow(tile, xyz = false))
        assertEquals(3, TripAtlasGeometry.mbtilesRow(tile, xyz = true))
    }

    @Test fun viewportCacheIsFreshForSevenDaysAndThenRevalidates() {
        val saved = 1_800_000_000_000L
        val week = 7 * 24 * 60 * 60 * 1000L
        assertTrue(TripAtlasGeometry.cacheFresh(saved, saved + week - 1))
        assertFalse(TripAtlasGeometry.cacheFresh(saved, saved + week))
        assertFalse(TripAtlasGeometry.cacheFresh(0L, saved))
    }

    @Test fun extremePanAndPinchStayInsideTheSupportedMapRange() {
        val moved = TripAtlasGeometry.transform(AtlasViewport(AtlasPoint(.5, .5), 10.0),
            400, 800, 256.0, 200.0, 400.0, 1e9, -1e9, 1e9)
        assertEquals(18.0, moved.zoom, 0.0)
        assertTrue(moved.center.x >= 0 && moved.center.x < 1)
        assertTrue(moved.center.y in 0.0..1.0)
        assertTrue(abs(moved.center.y - 1.0) < 1e-9)
    }
}
