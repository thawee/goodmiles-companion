package io.github.thawee.goodmiles.companion

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CompanionCoreTest {
    @Test
    fun parsesCabinRemoteStatusJson() {
        val raw =
            """
            {
              "app": "Goodmiles Cabin",
              "version": "2.0.0",
              "timestampMs": 1735519000000,
              "goodmiles": {"connection": "connected", "coolantC": 87, "rpm": 1850, "batteryV": 14.1, "boostKpa": 65, "rangeKm": 480, "nextService": "Engine oil · Due in 880 km", "nextServiceOverdue": false, "carName": "Hyundai H-1", "dtcCodes": ["P0299"]},
              "tonight": {"spotName": "Doi Inthanon", "lowC": 12.5, "rainMm": 0.0, "sunrise": "06:45", "pm25UgM3": 41.0},
              "level": {"pitchDeg": 0.5, "rollDeg": -1.2, "isLevel": true},
              "devices": [{"address": "AA:BB", "name": "House", "kind": "BATTERY", "headline": "82%", "detail": "-40 W", "sunriseChargePercent": 70}],
              "checklist": [{"item": "Gas off", "ticked": true}],
              "spotsCount": 7,
              "parked": {"latitude": 18.7883, "longitude": 98.9853, "savedAtMs": 1735518000000, "label": "Nimman Rd"}
            }
            """.trimIndent()
        val parsed = CabinRemoteClient.parseStatus(raw)
        assertEquals("Goodmiles Cabin", parsed.app)
        assertEquals(87, parsed.goodmiles?.coolantC)
        assertEquals(1850, parsed.goodmiles?.rpm)
        assertEquals(listOf("P0299"), parsed.goodmiles?.dtcCodes)
        assertEquals("Doi Inthanon", parsed.tonight?.spotName)
        assertEquals(41.0, parsed.tonight?.pm25UgM3 ?: 0.0, 0.01)
        assertTrue(parsed.level?.isLevel == true)
        assertEquals(70, parsed.devices.first().sunriseChargePercent)
        assertEquals(7, parsed.spotsCount)
        assertEquals("Nimman Rd", parsed.parked?.label)
        assertEquals(18.7883, parsed.parked?.latitude ?: 0.0, 0.0001)
    }

    @Test
    fun normalizesCabinBaseUrls() {
        assertEquals("http://192.168.43.1:5000/abc/", CabinRemoteClient.normalizeBaseUrl("192.168.43.1:5000/abc"))
        assertEquals("http://192.168.43.1:5000/abc/", CabinRemoteClient.normalizeBaseUrl("http://192.168.43.1:5000/abc/"))
        assertNull(CabinRemoteClient.normalizeBaseUrl("   "))
    }

    @Test
    fun parsesGoodmilesBackupEconomyRangeAndServices() {
        val backup =
            """
            {
              "activeCarId": 1,
              "cars": [{"id": 1, "name": "Hyundai H-1", "tankLitres": 75}],
              "odometers": [{"carId": 1, "km": 152500}],
              "fillUps": [
                {"carId": 1, "odometerKm": 151500, "litres": 50.0, "baht": 1600.0, "full": true, "date": "2026-12-01"},
                {"carId": 1, "odometerKm": 152000, "litres": 50.0, "baht": 1600.0, "full": true, "date": "2026-12-15"}
              ],
              "items": [{"id": 10, "carId": 1, "name": "Engine oil", "everyKm": 10000}],
              "records": [{"id": 100, "itemId": 10, "odometerKm": 143000, "date": "2026-08-01"}],
              "papers": [
                {"id": 1, "carId": 1, "kind": "RoadTax", "title": "Annual road tax", "expiryEpochDay": 20600, "soonDays": 30, "reference": "TAX-88"}
              ]
            }
            """.trimIndent()
        val summary = GoodmilesBackupParser.parse(backup, today = java.time.LocalDate.ofEpochDay(20590))
        assertEquals("Hyundai H-1", summary.name)
        assertEquals(152500, summary.odometerKm)
        assertEquals(10.0, summary.avgKmPerLitre ?: 0.0, 0.01)
        // 10 km/L * 75 L = 750 km full tank - 500 km driven since last full = 250 km left
        assertEquals(250, summary.estimatedRangeKm)
        assertEquals(500, summary.services.first().kmLeft)
        assertEquals(1, summary.papers.size)
        assertEquals("Annual road tax", summary.papers.first().title)
        assertTrue(summary.papers.first().isExpiringSoon)
    }

    @Test
    fun searchesOfflineDtcCodes() {
        val turbo = DtcLookup.search("P0299")
        assertEquals(1, turbo.size)
        assertFalse(turbo.first().urgent)

        val unknownGearbox = DtcLookup.search("P0788")
        assertNotNull(unknownGearbox.firstOrNull())
        assertTrue(unknownGearbox.first().urgent)
    }

    @Test
    fun extractsLocalCabinUrlsFromClipboardAndShareText() {
        assertEquals(
            "http://192.168.43.1:5000/abc123/",
            CompanionHelpers.extractLocalCabinUrl("Open http://192.168.43.1:5000/abc123 on your phone"),
        )
        assertEquals(
            "http://10.0.0.5:8080/tok/",
            CompanionHelpers.extractLocalCabinUrl("10.0.0.5:8080/tok"),
        )
        assertNull(CompanionHelpers.extractLocalCabinUrl("https://maps.app.goo.gl/abc123"))
        assertEquals("192.168.43.1:5000", CompanionHelpers.shortHostLabel("http://192.168.43.1:5000/abc123/"))
    }

    @Test
    fun generatesClearOutdoorLevelerAdvice() {
        assertTrue(CompanionHelpers.levelerAdvice(0.4, -0.9).isLevel)
        val frontLeft = CompanionHelpers.levelerAdvice(2.5, 2.2)
        assertFalse(frontLeft.isLevel)
        assertEquals("Raise Front-Left", frontLeft.headline)

        val rearRight = CompanionHelpers.levelerAdvice(-3.0, -2.0)
        assertEquals("Raise Rear-Right", rearRight.headline)
    }

    @Test
    fun formatsRelativeTimestamps() {
        val now = 1_700_000_000_000L
        assertEquals("Just now", CompanionHelpers.relativeTimeLabel(now - 20_000L, now))
        assertEquals("12 min ago", CompanionHelpers.relativeTimeLabel(now - 12 * 60_000L, now))
        assertEquals("3 hr ago", CompanionHelpers.relativeTimeLabel(now - 3 * 3_600_000L, now))
    }

    @Test
    fun parsesAndValidatesUpdateManifest() {
        val sha = "a".repeat(64)
        val validJson =
            """
            {
              "schemaVersion": 1,
              "versionCode": 10400,
              "versionName": "1.4.0",
              "tag": "v1.4.0",
              "size": 30000000,
              "sha256": "$sha",
              "url": "https://github.com/thawee/goodmiles-companion/releases/download/v1.4.0/goodmiles-companion.apk"
            }
            """.trimIndent()
        val manifest = AppUpdater.parseUpdateManifest(validJson)
        assertNotNull(manifest)
        assertTrue(AppUpdater.isNewer(manifest!!, currentVersionCode = 10300))
        assertFalse(AppUpdater.isNewer(manifest, currentVersionCode = 10400))

        val releases = "https://github.com/thawee/goodmiles-roam/releases"
        assertEquals("$releases/latest/download/goodmiles-roam-update.json", AppUpdater.MANIFEST_URL)
        assertEquals("$releases/download/v1.4.0/goodmiles-companion.apk", manifest.url)
        val roamJson = validJson.replace("goodmiles-companion", "goodmiles-roam")
        assertEquals("$releases/download/v1.4.0/goodmiles-roam.apk", AppUpdater.parseUpdateManifest(roamJson)?.url)
        assertNull(AppUpdater.parseUpdateManifest(roamJson.replace("goodmiles-roam/", "goodmiles-roam-other/")))

        // Untrusted host must be rejected
        val badHost = validJson.replace("https://github.com/thawee/goodmiles-companion/releases/download/", "https://evil.example.com/")
        assertNull(AppUpdater.parseUpdateManifest(badHost))

        // Invalid SHA-256 must be rejected
        val badSha = validJson.replace(sha, "not-a-sha")
        assertNull(AppUpdater.parseUpdateManifest(badSha))
    }

    @Test
    fun formatsParkedPinShareTextAndConnectionDiagnostics() {
        val pin = ParkedRemote(latitude = 18.7883, longitude = 98.9853, savedAtMs = 1_700_000_000_000L, label = "Doi Suthep")
        assertEquals(
            "Parked campervan (Doi Suthep): https://maps.google.com/?q=18.7883,98.9853",
            CompanionHelpers.parkedShareText(pin),
        )

        assertTrue(
            CompanionHelpers
                .connectionDiagnostic(hasLocalNetwork = false, hasUrl = true, discoveredCount = 0, hasCachedStatus = true)
                .contains("Wi-Fi / hotspot is off"),
        )
        assertTrue(
            CompanionHelpers
                .connectionDiagnostic(hasLocalNetwork = true, hasUrl = false, discoveredCount = 1, hasCachedStatus = false)
                .contains("Found 1"),
        )
        assertTrue(
            CompanionHelpers
                .connectionDiagnostic(hasLocalNetwork = true, hasUrl = true, discoveredCount = 0, hasCachedStatus = true)
                .contains("unreachable"),
        )
    }

    @Test
    fun managesOrderedTripPlanExtractsCoordsImportsGpxAndMergesLiveGpsProgress() {
        // Coordinate extraction from Google Maps URLs, geo URIs, and bare lat,lon
        val atCoords = TripPlanCodec.extractCoordinates("https://www.google.com/maps/place/Doi+Inthanon/@18.5880,98.4871,15z")
        assertEquals(18.5880, atCoords?.first ?: 0.0, 0.0001)
        assertEquals(98.4871, atCoords?.second ?: 0.0, 0.0001)

        val bangCoords = TripPlanCodec.extractCoordinates("https://www.google.com/maps/place/Camp/data=!3d19.3082!4d98.4485")
        assertEquals(19.3082, bangCoords?.first ?: 0.0, 0.0001)

        val bareCoords = TripPlanCodec.extractCoordinates(" 18.7883, 98.9853 ")
        assertEquals(18.7883, bareCoords?.first ?: 0.0, 0.0001)

        // GPX waypoint import into ordered Trip Stops
        val gpx =
            """
            <gpx>
              <wpt lat="18.8048" lon="98.9216"><name>Doi Suthep</name><desc>Viewpoint</desc></wpt>
              <wpt lat="18.5880" lon="98.4871"><name>Doi Inthanon</name></wpt>
            </gpx>
            """.trimIndent()
        val imported = TripPlanCodec.parseWaypointsFromGpxOrKml(gpx, baseId = 100L)
        assertEquals(2, imported.size)
        assertEquals("Doi Suthep", imported[0].name)
        assertEquals("Viewpoint", imported[0].note)
        assertTrue(imported[0].hasCoordinates)

        // Reordering, nextStop, and JSON round-trip
        var plan = TripPlanModel(title = "North Loop", updatedAtMs = 1_000L, stops = imported)
        plan = plan.addStop(name = "Pai Canyon", dayLabel = "Day 2", coordsOrUrl = "19.3082, 98.4485", nowMs = 2_000L)
        assertEquals("Doi Suthep", plan.nextStop?.name)
        assertEquals(2, plan.upcomingAfterNext.size)

        val moved = plan.moveStop(imported[1].id, -1, nowMs = 2_500L)
        assertEquals("Doi Inthanon", moved.nextStop?.name)

        val encoded = TripPlanCodec.encode(plan)
        val decoded = TripPlanCodec.decode(encoded)
        assertEquals("North Loop", decoded.title)
        assertEquals(3, decoded.stops.size)

        // Merging live GPS arrival from Cabin while phone has unpushed stop additions
        val cabinStatusWithGpsVisit =
            TripPlanModel(
                title = "North Loop",
                updatedAtMs = 1_500L,
                stops =
                    listOf(
                        imported[0].copy(visitedAtMs = 1_500L, visitedByGps = true),
                        imported[1],
                    ),
            )
        val merged = TripPlanCodec.mergeLiveCabinPlan(local = plan, remote = cabinStatusWithGpsVisit, localDirty = true)
        assertEquals(3, merged.stops.size)
        assertTrue(merged.stops[0].isVisited)
        assertTrue(merged.stops[0].visitedByGps)
        assertEquals("Doi Inthanon", merged.nextStop?.name)
    }
}
