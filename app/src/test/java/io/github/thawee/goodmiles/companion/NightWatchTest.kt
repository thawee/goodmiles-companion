package io.github.thawee.goodmiles.companion

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NightWatchTest {
    private val minute = 60_000L
    private val battery = SavedBleDevice("AA:BB:CC:DD:EE:01", "Battery", BleCampKind.BATTERY)
    private val sensor = SavedBleDevice("AA:BB:CC:DD:EE:02", "Inside", BleCampKind.SENSOR)
    private val start = NightWatch().following(listOf(battery, sensor), 0L)

    private fun reading(device: SavedBleDevice, warning: String? = null) =
        DeviceRemote(device.address.lowercase(), device.name, device.kind.name, headline = "50%", warning = warning)

    @Test
    fun aFallingBatteryRingsOnce() {
        val first = start.heard(reading(battery, "Low battery (20%)"), minute)
        assertEquals(listOf(NightAlarm(battery.address, "Battery: Low battery (20%)", urgent = true)), first.alarms)
        assertTrue(first.watch.heard(reading(battery, "Low battery (19%)"), 90 * minute).alarms.isEmpty())
    }

    @Test
    fun aNewProblemOnTheSameDeviceRings() {
        val low = start.heard(reading(battery, "Low battery (20%)"), minute).watch
        assertEquals(1, low.heard(reading(battery, "Battery hot (52°C)"), 2 * minute).alarms.size)
    }

    @Test
    fun aProblemThatComesAndGoesStaysQuietForHalfAnHour() {
        val rung = start.heard(reading(battery, "Low battery (20%)"), 0L).watch
        val cleared = rung.heard(reading(battery), 5 * minute).watch
        assertTrue(cleared.heard(reading(battery, "Low battery (20%)"), 10 * minute).alarms.isEmpty())
        assertEquals(1, cleared.heard(reading(battery, "Low battery (20%)"), 31 * minute).alarms.size)
    }

    @Test
    fun aSilentDeviceRingsOnceAndClearsWhenHeardAgain() {
        val heard = start.heard(reading(sensor), 10 * minute).watch
        assertTrue(heard.tick(14 * minute).alarms.isEmpty())

        val silent = heard.tick(15 * minute)
        assertEquals(listOf(NightAlarm(battery.address, "Battery: No readings for 15 minutes", urgent = false)), silent.alarms)
        assertTrue(silent.watch.tick(16 * minute).alarms.isEmpty())

        val back = silent.watch.heard(reading(battery), 17 * minute).watch
        assertEquals(null, back.devices.getValue(battery.address).problem)
        assertEquals("2 of 2 reporting · Battery 50% · Inside 50%", back.summary(17 * minute))
    }

    @Test
    fun followingAnEditedListKeepsWhatIsKnown() {
        val low = start.heard(reading(battery, "Low battery (20%)"), 0L).watch
        val renamed = low.following(listOf(battery.copy(name = "House")), 5 * minute)
        assertEquals(setOf(battery.address), renamed.devices.keys)
        assertTrue(renamed.heard(reading(battery, "Low battery (19%)"), 6 * minute).alarms.isEmpty())
        assertTrue(renamed.heard(reading(sensor, "Too cold"), 6 * minute).alarms.isEmpty())
    }

    @Test
    fun pollingCachedReadingsDoesNotResetSilenceOrRingTheirWarnings() {
        val cached = reading(battery, "Low battery (1%)").copy(fresh = false)
        val step = start.heard(cached, 14 * minute)
        assertTrue(step.alarms.isEmpty())
        assertEquals(2, step.watch.tick(15 * minute).alarms.size)
    }

    @Test
    fun unknownGreyTankCannotKeepTheWatchHealthy() {
        val grey = SavedBleDevice("AA:BB:CC:DD:EE:03", "Grey", BleCampKind.GREY_TANK)
        val initial = NightWatch().following(listOf(grey), 0)
        val unknown = reading(grey).copy(headline = "OK")
        assertEquals(1, initial.heard(unknown, 14 * minute).watch.tick(15 * minute).alarms.size)
        assertTrue(initial.heard(unknown.copy(fresh = true), 14 * minute).watch.tick(15 * minute).alarms.isEmpty())
    }
}
