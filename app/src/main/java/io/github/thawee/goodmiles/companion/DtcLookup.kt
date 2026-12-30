package io.github.thawee.goodmiles.companion

/** Plain-English explanation of an OBD2 / Hyundai diesel diagnostic trouble code for offline phone lookup. */
data class DtcEntry(
    val code: String,
    val title: String,
    val advice: String,
    val urgent: Boolean = false,
)

object DtcLookup {
    fun describe(rawCode: String): DtcEntry {
        val code = rawCode.trim().uppercase()
        known[code]?.let { return it }
        return when {
            code.startsWith("P07") || code.startsWith("P08") || code.startsWith("P09") ->
                DtcEntry(code, "Transmission fault", "Avoid heavy climbs or towing; check ATF temperature and visit a workshop.", urgent = true)
            code.startsWith("P02") ->
                DtcEntry(code, "Fuel or turbo boost fault", "Drive gently without hard acceleration; inspect injectors or boost hoses.")
            code.startsWith("P03") ->
                DtcEntry(code, "Ignition, misfire, or sensor fault", "If the engine runs rough or shakes, pull over safely and inspect.", urgent = true)
            code.startsWith("P04") ->
                DtcEntry(code, "Emissions / EGR / exhaust fault", "Usually safe to drive gently to a workshop unless power drops sharply.")
            code.startsWith("P05") ->
                DtcEntry(code, "Speed, idle, or charging fault", "Watch battery voltage and speed readings; have a workshop check it.")
            code.startsWith("P1") ->
                DtcEntry(code, "Manufacturer powertrain fault", "Vehicle-specific code — show to a Hyundai-capable workshop scanner.")
            code.startsWith("C") ->
                DtcEntry(code, "Chassis / ABS / brake fault", "Drive carefully and check brake/ABS warning lights on the dash.", urgent = true)
            code.startsWith("B") ->
                DtcEntry(code, "Body / cabin electrical fault", "Accessory or cabin circuit issue; usually safe to drive to a workshop.")
            code.startsWith("U") ->
                DtcEntry(code, "Module communication fault", "Check battery voltage and connections; show to a workshop if it returns.")
            else ->
                DtcEntry(code, "Stored diagnostic code", "Show this code to a workshop.")
        }
    }

    fun search(query: String): List<DtcEntry> {
        val q = query.trim()
        if (q.isEmpty()) return known.values.toList()
        val upper = q.uppercase()
        val matches = known.values.filter {
            it.code.contains(upper) || it.title.contains(q, ignoreCase = true) || it.advice.contains(q, ignoreCase = true)
        }
        return if (matches.isEmpty() && Regex("^[PCBU][0-9A-F]{4}$").matches(upper)) {
            listOf(describe(upper))
        } else {
            matches
        }
    }

    private val known: Map<String, DtcEntry> = listOf(
        DtcEntry("P0087", "Fuel rail pressure too low", "Check diesel fuel filter, leaks, or limp mode; avoid overtaking or steep climbs.", urgent = true),
        DtcEntry("P0088", "Fuel rail pressure too high", "Drive gently and have fuel pressure regulator checked promptly.", urgent = true),
        DtcEntry("P0101", "Mass airflow (MAF) range / performance", "Inspect air filter, intake hose leaks, or dirty MAF sensor."),
        DtcEntry("P0113", "Intake air temperature input high", "Unplugged or open IAT sensor; check airbox connector."),
        DtcEntry("P0118", "Coolant temperature sensor high", "Sensor unplugged or open circuit; fans may stay on.", urgent = true),
        DtcEntry("P0128", "Coolant below thermostat temperature", "Thermostat likely stuck open; engine runs cool, safe to drive to a workshop."),
        DtcEntry("P0191", "Fuel rail pressure sensor range", "Check fuel filter and sensor connector; drive gently to a workshop."),
        DtcEntry("P0217", "Engine overtemperature condition", "Pull over safely as soon as possible and let the engine cool down.", urgent = true),
        DtcEntry("P0234", "Turbocharger overboost", "Avoid hard throttle and steep climbs; check VGT actuator and boost hoses.", urgent = true),
        DtcEntry("P0299", "Turbocharger underboost", "Check intercooler/boost hoses for splits or loose clamps; avoid steep climbs."),
        DtcEntry("P0300", "Random / multiple cylinder misfire", "Avoid heavy load; if the engine shakes or lamp flashes, pull over safely.", urgent = true),
        DtcEntry("P0335", "Crankshaft position sensor", "Engine may stall or fail to restart; avoid remote stops until checked.", urgent = true),
        DtcEntry("P0340", "Camshaft position sensor", "May cause hard starting or limp mode; visit a workshop soon.", urgent = true),
        DtcEntry("P0380", "Glow plug / heater circuit", "Cold starts may be harder; usually safe to drive once warm."),
        DtcEntry("P0401", "EGR flow insufficient", "Often carbon buildup in EGR passage; safe to drive gently to a workshop."),
        DtcEntry("P0404", "EGR control circuit range", "EGR valve sticking or actuator issue; drive gently to a workshop."),
        DtcEntry("P0500", "Vehicle speed sensor", "Speedometer or gear shifts may act oddly; drive carefully."),
        DtcEntry("P0562", "System voltage low", "Check alternator belt and battery terminals; turn off heavy cabin loads.", urgent = true),
        DtcEntry("P0670", "Glow plug control module", "Cold starts may take longer; usually safe to drive once warm."),
        DtcEntry("P0700", "Transmission control fault", "Gearbox computer flagged a fault; avoid steep climbs and have ATF/TCU scanned.", urgent = true),
        DtcEntry("P0715", "Transmission input speed sensor", "Shifts may feel harsh or stay in limp gear; drive gently to a workshop.", urgent = true),
        DtcEntry("P0730", "Incorrect gear ratio", "Possible slipping transmission or low ATF; avoid hills and check fluid.", urgent = true),
        DtcEntry("P1186", "Minimum fuel pressure monitoring (Hyundai CRDi)", "Often a clogged diesel fuel filter or low-pressure supply leak; replace filter or visit a workshop.", urgent = true),
        DtcEntry("P2002", "Diesel particulate filter (DPF) efficiency", "DPF may be clogged or sensor faulty; avoid ignoring if power drops."),
        DtcEntry("P2263", "Turbo boost system performance", "Check VGT vacuum hoses, intercooler pipes, and boost actuator."),
        DtcEntry("U0100", "Lost communication with engine ECU", "Check battery voltage, fuses, and OBD adapter seating.", urgent = true),
        DtcEntry("U0101", "Lost communication with gearbox TCU", "Gearbox may stay in limp gear; check battery and visit a workshop.", urgent = true),
    ).associateBy { it.code }
}
