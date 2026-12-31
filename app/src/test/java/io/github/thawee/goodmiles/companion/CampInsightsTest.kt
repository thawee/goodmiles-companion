package io.github.thawee.goodmiles.companion

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CampInsightsTest {
    private val battery = SavedBleDevice("AA:BB:CC:DD:EE:01", "Battery", BleCampKind.BATTERY)
    private val water = SavedBleDevice("AA:BB:CC:DD:EE:02", "Water", BleCampKind.WATER)
    private fun reading(device: SavedBleDevice, fresh: Boolean) = DeviceRemote(device.address, device.name, device.kind.name, headline = "80%", fresh = fresh)

    @Test
    fun reachableCabinAllowsOnlyMissingBroadcastRecovery() {
        val saved = listOf(battery, water)
        assertEquals(listOf(water), directRecoveryDevices(saved, emptyList(), true))
        assertEquals(emptyList<SavedBleDevice>(), directRecoveryDevices(saved, listOf(reading(water, true)), true))
        assertEquals(listOf(water), directRecoveryDevices(saved, listOf(reading(water, false)), true))
        assertEquals(saved, directRecoveryDevices(saved, null, true))
        assertEquals(emptyList<SavedBleDevice>(), directRecoveryDevices(saved, null, false))
    }

    @Test
    fun shuntUsesBroadcastRecoveryWhileCabinOwnsTheJkBattery() {
        val kind = DirectBleProtocols.DecodedBthome.ShuntBattery(70, 12.4, -15).kind
        val shunt = SavedBleDevice("AA:BB:CC:DD:EE:03", "Shunt", kind)
        assertEquals(BleCampKind.METERED_BATTERY, kind)
        assertEquals(listOf(shunt), directRecoveryDevices(listOf(shunt, battery), emptyList(), true))
        assertEquals(80, OvernightReport(0).heard(reading(shunt, true), 1).batteries.single().lastPercent)
    }

    @Test
    fun waterEstimateRejectsUnknownInvalidOrNonFiniteInputs() {
        assertEquals(4.0, waterDaysLeft(40.0, 10.0)!!, 0.001)
        assertEquals(0.0, waterDaysLeft(0.0, 10.0)!!, 0.001)
        assertNull(waterDaysLeft(null, 10.0))
        assertNull(waterDaysLeft(-1.0, 10.0))
        assertNull(waterDaysLeft(40.0, 0.0))
        assertNull(waterDaysLeft(Double.NaN, 10.0))
        assertNull(waterDaysLeft(40.0, Double.POSITIVE_INFINITY))
    }

    @Test
    fun overnightReportUsesFreshBatterySamplesOnly() {
        val initial = OvernightReport(0)
        val first = reading(battery, true)
        assertEquals(initial, initial.heard(first.copy(fresh = false), 0))
        assertEquals(initial, initial.heard(reading(water, true), 0))
        val report = initial.heard(first, 0).heard(first.copy(headline = "70%"), 3_600_000)
        val sample = report.batteries.single()
        assertEquals(10, sample.usedPercent)
        assertEquals(1.0, sample.hours, 0.001)
        assertEquals(report, report.heard(first.copy(headline = "27V"), 7_200_000))
    }

    @Test
    fun tankMismatchCannotSupplyLitresForAnEstimate() {
        val valid = DirectBleProtocols.toDeviceRemote(water, DirectBleProtocols.DecodedBthome.FreshWater(30.0, false))
        val mismatch = DirectBleProtocols.toDeviceRemote(water, DirectBleProtocols.DecodedBthome.FreshWater(30.0, true))
        assertEquals(30.0, valid.litresLeft!!, 0.001)
        assertNull(mismatch.litresLeft)
        assertEquals("Tank sensor mismatch", mismatch.warning)
    }
}
