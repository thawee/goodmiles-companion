package io.github.thawee.goodmiles.companion

import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TripArrivalForecastTest {
    private val bangkok = ZoneId.of("Asia/Bangkok")
    private val stop = TripStopModel(id = 7, name = "Camp", dayLabel = "2027-01-03", arrival = "18:30")

    private fun point(time: String, details: String, interval: String = ""): String =
        """{"time":"$time","data":{"instant":{"details":{$details}}$interval}}"""

    private fun series(vararg points: String): String =
        """{"properties":{"timeseries":[${points.joinToString(",")}]}}"""

    @Test
    fun isoDateAndDayNumberResolveToTheSamePhoneTime() {
        val iso = TripForecaster.resolveArrival(stop, zone = bangkok).plannedAt!!
        val day = TripForecaster.resolveArrival(stop.copy(dayLabel = "Day 3"), "2027-01-01", bangkok).plannedAt!!
        assertEquals(iso, day)
        assertEquals(Instant.parse("2027-01-03T11:30:00Z"), iso.toInstant())
    }

    @Test
    fun missingOrInvalidInputsDoNotGuessDatesAndTimes() {
        assertNull(TripForecaster.resolveArrival(stop.copy(dayLabel = "Day 3"), zone = bangkok).plannedAt)
        assertNull(TripForecaster.resolveArrival(stop.copy(dayLabel = "2027-02-30"), zone = bangkok).plannedAt)
        assertNull(TripForecaster.resolveArrival(stop.copy(arrival = "24:00"), zone = bangkok).plannedAt)
        assertNull(TripForecaster.resolveArrival(stop.copy(arrival = "6pm"), zone = bangkok).plannedAt)
        assertNull(TripForecaster.resolveArrival(stop.copy(arrival = null), zone = bangkok).plannedAt)
        assertNull(TripForecaster.resolveArrival(stop.copy(dayLabel = "Day 0"), "2027-01-01", bangkok).plannedAt)
    }

    @Test
    fun nonexistentPhoneClockTimeIsReported() {
        val result = TripForecaster.resolveArrival(
            stop.copy(dayLabel = "2027-03-14", arrival = "02:30"),
            zone = ZoneId.of("America/New_York"),
        )
        assertNull(result.plannedAt)
        assertTrue(result.message.contains("clock change"))
    }

    @Test
    fun nearestPointUsesTheWholeHorizonAndKeepsRainInterval() {
        val met = series(
            point("2027-01-01T00:00:00Z", "\"air_temperature\":12"),
            point("2027-01-03T11:00:00Z", "\"air_temperature\":27,\"wind_speed\":9,\"relative_humidity\":70,\"cloud_area_fraction\":80",
                ",\"next_6_hours\":{\"details\":{\"precipitation_amount\":12}}"),
            point("2027-01-03T12:00:00Z", "\"air_temperature\":28"),
        )
        val result = TripForecaster.parseMetArrival(stop, "", met, bangkok)
        assertNotNull(result.forecast)
        val forecast = result.forecast!!
        assertEquals(27.0, forecast.temperatureC, 0.001)
        assertEquals(12.0, forecast.rainMm!!, 0.001)
        assertEquals(6, forecast.rainHours)
        assertEquals(70.0, forecast.humidityPercent!!, 0.001)
        assertEquals(Instant.parse("2027-01-03T11:00:00Z"), forecast.forecastAt.toInstant())
    }

    @Test
    fun arrivalOutsideForecastHorizonIsNotClampedToLastOrFirstPoint() {
        val met = series(
            point("2027-01-03T11:00:00Z", "\"air_temperature\":27"),
            point("2027-01-03T12:00:00Z", "\"air_temperature\":28"),
        )
        val before = TripForecaster.parseMetArrival(stop.copy(arrival = "17:59"), "", met, bangkok)
        val after = TripForecaster.parseMetArrival(stop.copy(arrival = "19:01"), "", met, bangkok)
        assertNull(before.forecast)
        assertNull(after.forecast)
        assertTrue(before.message.contains("outside"))
        assertTrue(after.message.contains("outside"))
    }

    @Test
    fun gapsAndMissingTemperaturesAreUnavailableRatherThanInvented() {
        val gap = series(
            point("2027-01-03T07:00:00Z", "\"air_temperature\":27"),
            point("2027-01-03T16:00:00Z", "\"air_temperature\":28"),
        )
        val result = TripForecaster.parseMetArrival(stop, "", gap, bangkok)
        assertNull(result.forecast)
        assertTrue(result.message.contains("within 3 hours"))
        val missing = series(point("2027-01-03T11:30:00Z", "\"wind_speed\":2"))
        assertNull(TripForecaster.parseMetArrival(stop, "", missing, bangkok).forecast)
        assertNull(TripForecaster.parseMetArrival(stop, "", "{}", bangkok).forecast)
    }

    @Test
    fun unknownRainAndCurrentAirQualityStayExplicitInCampFactors() {
        val met = series(point("2027-01-03T11:30:00Z", "\"air_temperature\":32"))
        val arrival = TripForecaster.parseMetArrival(stop, "", met, bangkok).forecast!!
        assertNull(arrival.rainMm)
        val forecast = StopForecast(7, 20.0, 32.0, 0.0, null, 18.0, arrival = arrival)
        val factors = TripForecaster.campSuitabilityFactors(forecast).joinToString(" ")
        assertTrue(factors.contains("Warm arrival"))
        assertTrue(factors.contains("rain amount unavailable"))
        assertTrue(factors.contains("Current PM2.5"))
        assertTrue(factors.contains("not an arrival air-quality forecast"))
        assertTrue(factors.contains("overnight permission"))
        val unknown = TripForecaster.campSuitabilityFactors(forecast.copy(arrival = null, pm25UgM3 = null)).joinToString(" ")
        assertTrue(unknown.contains("Arrival conditions unknown"))
        assertTrue(unknown.contains("PM2.5 unavailable"))
    }
}
