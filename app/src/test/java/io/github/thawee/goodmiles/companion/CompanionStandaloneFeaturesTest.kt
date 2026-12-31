package io.github.thawee.goodmiles.companion

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CompanionStandaloneFeaturesTest {
    @Test
    fun decodesBthomeSensorsWaterGreyTankAndShuntBattery() {
        // BTHome v2 unencrypted (0x40): packet 0x00=1, battery 0x01=88%, humidity 0x2E=54%, temp 0x45=26.5C (0x0109 LE)
        val tempPacket = byteArrayOf(0x40, 0x00, 0x01, 0x01, 88, 0x2E, 54, 0x45, 0x09, 0x01)
        val temp = DirectBleProtocols.decodeBthome(tempPacket) as? DirectBleProtocols.DecodedBthome.TempHumidity
        assertNotNull(temp)
        assertEquals(26.5, temp!!.tempC, 0.01)
        assertEquals(54, temp.humidityPct)
        assertEquals(88, temp.batteryPct)

        // Fresh water: 0x40, problem 0x26=0, volume 0x55=24000 mL (0x00005DC0 -> C0 5D 00 00 LE = 24.0 L)
        val waterPacket = byteArrayOf(0x40, 0x26, 0x00, 0x55, 0xC0.toByte(), 0x5D, 0x00, 0x00)
        val water = DirectBleProtocols.decodeBthome(waterPacket) as? DirectBleProtocols.DecodedBthome.FreshWater
        assertNotNull(water)
        assertEquals(24.0, water!!.litres, 0.01)
        val waterRemote = DirectBleProtocols.toDeviceRemote(SavedBleDevice("AA:BB", "Fresh", BleCampKind.WATER, litres = 40), water)
        assertEquals("60%", waterRemote.headline)

        // Grey tank wet: 0x40, 0x20=1
        val grey = DirectBleProtocols.decodeBthome(byteArrayOf(0x40, 0x20, 0x01)) as? DirectBleProtocols.DecodedBthome.GreyWater
        assertEquals(true, grey?.nearlyFull)

        // 12V INA226 shunt battery: 0x40, 0x01=75%, voltage 0x0C=13200 mV (0x3390 -> 90 33), power 0x5C=-4500 (-45.00 W -> 0xFFFFEE6C -> 6C EE FF FF)
        val shuntPacket =
            byteArrayOf(0x40, 0x01, 75, 0x0C, 0x90.toByte(), 0x33, 0x5C, 0x6C, 0xEE.toByte(), 0xFF.toByte(), 0xFF.toByte())
        val shunt = DirectBleProtocols.decodeBthome(shuntPacket) as? DirectBleProtocols.DecodedBthome.ShuntBattery
        assertNotNull(shunt)
        assertEquals(75, shunt!!.chargePct)
        assertEquals(13.2, shunt.voltageV, 0.01)
        assertEquals(-45, shunt.powerWatts)

        // Encrypted BTHome (0x41) is ignored
        assertNull(DirectBleProtocols.decodeBthome(byteArrayOf(0x41, 0x45, 0x09, 0x01)))
    }

    @Test
    fun decodesFridgeReplyAndImportsDevicesFromCampBackup() {
        // Build valid BLE 0x1234 fridge state reply (FE FE len=21 cmd=1 + 18 data bytes + 2-byte big-endian checksum)
        val frame = ByteArray(24)
        frame[0] = 0xFE.toByte()
        frame[1] = 0xFE.toByte()
        frame[2] = 21
        frame[3] = 1
        val d = 4
        frame[d + 1] = 1 // on = true
        frame[d + 2] = 1 // eco = true
        frame[d + 4] = (-2).toByte() // target = -2 C
        frame[d + 9] = 0 // Celsius
        frame[d + 14] = 3 // current = 3 C
        frame[d + 16] = 13 // 13 V
        frame[d + 17] = 1 // .1 V -> 13.1 V
        val sum = (0 until 22).sumOf { frame[it].toInt() and 0xFF } and 0xFFFF
        frame[22] = ((sum ushr 8) and 0xFF).toByte()
        frame[23] = (sum and 0xFF).toByte()

        val fridge = DirectBleProtocols.decodeFridgeReply(frame)
        assertNotNull(fridge)
        assertEquals(true, fridge!!.on)
        assertEquals(-2.0, fridge.targetC, 0.01)
        assertEquals(3.0, fridge.currentC, 0.01)
        assertEquals(13.1, fridge.supplyV, 0.01)

        val campBackup =
            """
            {
              "devices": [
                {"address": "aa:bb:cc:11:22:33", "kind": "BATTERY", "name": "24V A/C", "lowPercent": 25},
                {"address": "dd:ee:ff:44:55:66", "kind": "FRIDGE", "name": "WT-0001"}
              ]
            }
            """.trimIndent()
        val imported = DirectBleProtocols.importDevicesFromCampBackup(campBackup)
        assertEquals(2, imported.size)
        assertEquals("AA:BB:CC:11:22:33", imported[0].address)
        assertEquals(BleCampKind.BATTERY, imported[0].kind)
        assertEquals(25, imported[0].lowPercent)
    }

    @Test
    fun standaloneVanLoggerComputesEconomyRangeExpensesAndSyncPayload() {
        assertEquals(45.45, VanLoggerCodec.resolveLitres("1500", "33.0", "") ?: 0.0, 0.01)
        assertEquals(50.0, VanLoggerCodec.resolveLitres("1500", "33.0", "50.0") ?: 0.0, 0.01)

        val log =
            PhoneVanLogbook(
                fillUps =
                    listOf(
                        PhoneFillUpEntry(1L, "2026-12-20", 20808L, 150_000, 50.0, 1650, fullTank = true, syncedToVan = true),
                        PhoneFillUpEntry(2L, "2026-12-28", 20816L, 150_500, 50.0, 1650, fullTank = true, syncedToVan = false),
                    ),
                services =
                    listOf(
                        PhoneServiceEntry(3L, "2026-12-29", 20817L, "Engine oil", 150_550, 2200, "Hyundai Chiang Mai", null, syncedToVan = false),
                    ),
                expenses =
                    listOf(
                        TripExpenseEntry(4L, "2026-12-28", ExpenseCategory.DIESEL, "Diesel", 1650),
                        TripExpenseEntry(5L, "2026-12-29", ExpenseCategory.CAMPSITE, "River Camp", 300),
                    ),
            )
        assertEquals(2, log.pendingSyncCount)
        assertEquals(1950, log.totalExpensesThb)

        // Round-trip persistence
        val roundTrip = VanLoggerCodec.decodeLogbook(VanLoggerCodec.encodeLogbook(log))
        assertEquals(log, roundTrip)

        // Standalone vehicle summary (no imported backup needed!)
        val standalone = VanLoggerCodec.mergedVehicleSummary(imported = null, log = log)
        assertNotNull(standalone)
        assertEquals(150_550, standalone!!.odometerKm)
        assertEquals(10.0, standalone.avgKmPerLitre ?: 0.0, 0.01)
        // 75 L * 10 km/L = 750 km full tank - 50 km driven since last full (150550 - 150500) = 700 km remaining
        assertEquals(700, standalone.estimatedRangeKm)

        val payload = SimpleJson.parseObject(VanLoggerCodec.encodePendingSyncPayload(log))
        assertEquals(1, payload.arr("fillUps").size)
        assertEquals(1, payload.arr("services").size)
    }

    @Test
    fun estimatesRouteDieselCostRefuelStopsAndParsesMetForecast() {
        val plan =
            TripPlanModel(title = "North Loop")
                .addStop(name = "Bangkok", explicitLat = 13.7563, explicitLon = 100.5018, nowMs = 1L)
                .addStop(name = "Chiang Mai", explicitLat = 18.7883, explicitLon = 98.9853, nowMs = 2L)
        val est = TripForecaster.estimateRouteDiesel(plan, startPin = null, vehicle = null, dieselPriceThb = 33.0)
        assertNotNull(est)
        assertTrue(est!!.roadDistanceKm in 700..780)
        assertTrue(est.litresNeeded > 70.0)
        assertEquals(1, est.refuelStopsNeeded)
        assertTrue(est.estimatedCostThb > 2300)

        val sampleMet =
            """
            {
              "properties": {
                "timeseries": [
                  {"data": {"instant": {"details": {"air_temperature": 14.2, "wind_speed": 3.5}}, "next_1_hours": {"details": {"precipitation_amount": 0.4}}}},
                  {"data": {"instant": {"details": {"air_temperature": 25.8, "wind_speed": 5.1}}, "next_1_hours": {"details": {"precipitation_amount": 1.6}}}}
                ]
              }
            }
            """.trimIndent()
        val fc = TripForecaster.parseMetCompact24h(2L, sampleMet)
        assertNotNull(fc)
        assertEquals(14.2, fc!!.lowC, 0.01)
        assertEquals(25.8, fc.highC, 0.01)
        assertEquals(2.0, fc.rainMm24h, 0.01)
        assertEquals(5.1, fc.maxWindMs ?: 0.0, 0.01)
    }

    @Test
    fun persistsPackingChecklistAndCampsiteDiary() {
        val packing =
            PackingChecklistModel()
                .addItem("Portable 24V fan")
                .toggle("Portable 24V fan")
        val decodedPacking = CampNotebookCodec.decodePacking(CampNotebookCodec.encodePacking(packing))
        assertEquals(1, decodedPacking.packedCount)
        assertTrue("Portable 24V fan" in decodedPacking.items)
        assertEquals(0, decodedPacking.resetPacked().packedCount)

        val diary =
            listOf(
                CampsiteDiaryEntry(
                    id = 99L,
                    name = "Mae Wang Riverside",
                    date = "2026-12-30",
                    rating = 5,
                    pricePerNightThb = 200,
                    tags = setOf(CampsiteTag.QUIET, CampsiteTag.SHADE, CampsiteTag.CELL_SIGNAL),
                    notes = "Flat gravel spot near bamboo bridge",
                    latitude = 18.6123,
                    longitude = 98.7654,
                    linkedStopId = 10L,
                ),
            )
        val decodedDiary = CampNotebookCodec.decodeDiary(CampNotebookCodec.encodeDiary(diary))
        assertEquals(diary, decodedDiary)
    }
}
