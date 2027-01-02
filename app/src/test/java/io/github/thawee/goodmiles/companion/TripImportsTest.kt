package io.github.thawee.goodmiles.companion

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Test

class TripImportsTest {
    @Test fun apiDirectionsKeepOriginWaypointsAndDestinationInOrder() {
        val stops = TripImports.parse("https://www.google.com/maps/dir/?api=1&origin=18.7%2C98.9&waypoints=Pai%7C19.3%2C98.4&destination=Mae+Hong+Son")
        assertEquals(listOf("18.7,98.9", "Pai", "19.3,98.4", "Mae Hong Son"), stops.map { it.name })
        assertEquals(18.7, stops.first().latitude!!, 0.0)
        assertEquals(19.3, stops[2].latitude!!, 0.0)
        assertFalse(stops.last().hasCoordinates)
        assertEquals(stops.size, stops.map { it.id }.distinct().size)
    }

    @Test fun pathDirectionsDoNotImportTheViewport() {
        val stops = TripImports.parse("https://www.google.com/maps/dir/Chiang+Mai/19.3,98.4/Mae+Hong+Son/@18.5,99.5,8z/data=!4m2")
        assertEquals(listOf("Chiang Mai", "19.3,98.4", "Mae Hong Son"), stops.map { it.name })
        assertNull(stops.first().latitude)
        assertEquals(98.4, stops[1].longitude!!, 0.0)
        assertNull(stops.last().longitude)
    }

    @Test fun currentLocationIsNotAddedAsAnInventedStop() {
        assertEquals(listOf("Pai"), TripImports.parse("https://www.google.com/maps/dir/?origin=Your+location&destination=Pai").map { it.name })
    }

    @Test fun placePinOverridesViewportAndLabelCanBeSupplied() {
        val raw = "https://www.google.com/maps/place/Doi+Inthanon/@18.1,98.1,10z/data=!4m2!3d18.588!4d98.486"
        val stop = TripImports.parse(raw).single()
        assertEquals("Doi Inthanon", stop.name)
        assertEquals(18.588, stop.latitude!!, 0.0)
        assertEquals(98.486, stop.longitude!!, 0.0)
        assertEquals(raw, stop.url)
        assertEquals("Summit", TripImports.parse(raw, "Summit").single().name)
        assertFalse(TripImports.parse("https://www.google.com/maps/place/Camp/@18.1,98.1,10z").single().hasCoordinates)
    }

    @Test fun searchCoordinatesAndGeoQueriesRetainNames() {
        val search = TripImports.parse("https://maps.google.com/?q=18.75%2C98.95%20(Camp)").single()
        assertEquals("Camp", search.name)
        assertEquals(18.75, search.latitude!!, 0.0)
        val geo = TripImports.parse("geo:0,0?q=19.3,98.4(Pai)").single()
        assertEquals("Pai", geo.name)
        assertEquals(19.3, geo.latitude!!, 0.0)
        val named = TripImports.parse("geo:18.5,98.5?q=Coffee").single()
        assertEquals("Coffee", named.name)
        assertFalse(named.hasCoordinates)
    }

    @Test fun invalidCoordinatesStayUnlocatedAndBoundsRemainValid() {
        for (raw in listOf("91,98", "18,181", "NaN,98", "Infinity,98", "0,0")) {
            assertFalse(raw, TripImports.parse(raw).single().hasCoordinates)
        }
        assertEquals(-90.0, TripImports.parse("-90,180").single().latitude!!, 0.0)
    }

    @Test fun pastedLinksHaveSeparateNamesAndKeepUnresolvedOriginals() {
        val stops = TripImports.parse("Camp: https://maps.app.goo.gl/abc\nWater: https://www.google.com/maps/search/?api=1&query=18.7%2C98.9")
        assertEquals(listOf("Camp", "Water"), stops.map { it.name })
        assertEquals("https://maps.app.goo.gl/abc", stops.first().url)
        assertNull(stops.first().latitude)
        assertTrue(stops.last().hasCoordinates)
    }

    @Test fun shortLinkDetectionRejectsOtherSchemesHostsPortsAndCredentials() {
        assertTrue(TripImports.isShort("https://maps.app.goo.gl/abc"))
        assertTrue(TripImports.isShort("https://goo.gl/maps/abc"))
        for (raw in listOf(null, "http://maps.app.goo.gl/abc", "https://maps.app.goo.gl.evil.test/abc", "https://user@maps.app.goo.gl/abc", "https://maps.app.goo.gl:8443/abc", "https://goo.gl/other/abc", "https://maps.app.goo.gl/")) assertFalse(raw, TripImports.isShort(raw))
        val stop = TripStopModel(7, "Camp", url = "https://example.invalid/private")
        assertEquals(listOf(stop), TripImports.resolve(listOf(stop)))
    }

    @Test fun googleCsvHandlesQuotedCommasQuotesMultilineNotesAndLinks() {
        val text = "Title,Note,URL\r\n\"Camp, north\",\"Gate says \"\"Welcome\"\"\nArrive early\",https://www.google.com/maps?q=18.7%2C98.9\r\nPai,,https://maps.app.goo.gl/abc"
        val stops = TripImports.readFile(text.byteInputStream())
        assertEquals(listOf("Camp, north", "Pai"), stops.map { it.name })
        assertEquals("Gate says \"Welcome\"\nArrive early", stops.first().note)
        assertEquals(18.7, stops.first().latitude!!, 0.0)
        assertNull(stops.last().longitude)
    }

    @Test fun takeoutGeoJsonUsesLongitudeLatitudeAndLocationName() {
        val stops = TripImports.parse("""{"type":"FeatureCollection","features":[{"type":"Feature","geometry":{"type":"Point","coordinates":[98.9,18.7]},"properties":{"location":{"name":"Camp"},"google_maps_url":"https://maps.google.com/?q=Camp","Comment":"Booking"}},{"type":"Feature","geometry":{"type":"Point","coordinates":[0,0]},"properties":{"name":"Unlocated","google_maps_url":"https://maps.app.goo.gl/abc"}}]}""")
        assertEquals(listOf("Camp", "Unlocated"), stops.map { it.name })
        assertEquals(18.7, stops.first().latitude!!, 0.0)
        assertEquals("Booking", stops.first().note)
        assertFalse(stops.last().hasCoordinates)
    }

    @Test fun namespacedKmlAndKmzPreserveDocumentOrderAndIgnoreLineGeometry() {
        val kml = """<k:kml xmlns:k="http://www.opengis.net/kml/2.2"><k:Document><k:Placemark><k:name>Camp &amp; Water</k:name><k:Point><k:coordinates>98.9,18.7,12</k:coordinates></k:Point></k:Placemark><k:Placemark><k:name>Route</k:name><k:LineString><k:coordinates>99,19 100,20</k:coordinates></k:LineString></k:Placemark><k:Placemark><k:name><![CDATA[Pai <camp>]]></k:name><k:Point><k:coordinates>98.4,19.3</k:coordinates></k:Point></k:Placemark></k:Document></k:kml>"""
        val stops = TripImports.parse(kml)
        assertEquals(listOf("Camp & Water", "Pai <camp>"), stops.map { it.name })
        assertEquals(98.9, stops.first().longitude!!, 0.0)
        val archive = ByteArrayOutputStream()
        ZipOutputStream(archive).use { zip -> zip.putNextEntry(ZipEntry("doc.kml")); zip.write(kml.toByteArray()); zip.closeEntry() }
        assertEquals(stops.map { it.name }, TripImports.readFile(archive.toByteArray().inputStream()).map { it.name })
    }

    @Test fun gpxMixedAttributeOrderAndSelfClosingPointsAreNotLost() {
        val stops = TripImports.parse("""<gpx><wpt lon="98.9" lat="18.7"><name>First</name></wpt><rte><rtept lat="19.3" lon="98.4"><name>Second</name><desc>Book ahead</desc></rtept><rtept lon="99" lat="20"/></rte><trk><trkseg><trkpt lat="21" lon="100"/><trkpt lat="22" lon="101"><name>Named track stop</name></trkpt></trkseg></trk></gpx>""")
        assertEquals(listOf("First", "Second", "Waypoint 3", "Named track stop"), stops.map { it.name })
        assertEquals(listOf(18.7, 19.3, 20.0, 22.0), stops.map { it.latitude })
        assertEquals("Book ahead", stops[1].note)
    }

    @Test fun unsafeXmlOversizeAndExcessStopsAreRejected() {
        rejects { TripImports.parse("""<!DOCTYPE gpx [<!ENTITY steal SYSTEM "file:///etc/passwd">]><gpx><wpt lat="18" lon="99"><name>&steal;</name></wpt></gpx>""") }
        rejects { TripImports.parse("x".repeat(4 * 1024 * 1024 + 1)) }
        rejects { TripImports.readFile(ByteArray(4 * 1024 * 1024 + 1).inputStream()) }
        rejects { TripImports.parse((1..1001).joinToString("\n") { "Stop $it" }) }
        rejects { TripImports.parse("<gpx>" + "<x>".repeat(65) + "</x>".repeat(65) + "</gpx>") }
    }

    private fun rejects(block: () -> Unit) {
        assertTrue(runCatching(block).exceptionOrNull() is IllegalArgumentException)
    }
}
