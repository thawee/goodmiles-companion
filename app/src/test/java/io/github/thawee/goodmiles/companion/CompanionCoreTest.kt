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
}
