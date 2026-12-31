package io.github.thawee.goodmiles.companion

data class NightAlarm(val address: String, val text: String, val urgent: Boolean)

data class NightDevice(
    val name: String,
    val kind: BleCampKind,
    val lastHeardMs: Long,
    val headline: String? = null,
    val problem: String? = null,
    val rungAtMs: Map<String, Long> = emptyMap(),
)

data class NightStep(val watch: NightWatch, val alarms: List<NightAlarm>)

/** Overnight alarm rules. Times are milliseconds since the phone booted, so a clock change cannot hide a silent device. */
data class NightWatch(val devices: Map<String, NightDevice> = emptyMap()) {
    /** Follows the saved list. A new device gets the full silence limit before it counts as missing. */
    fun following(saved: List<SavedBleDevice>, nowMs: Long): NightWatch =
        NightWatch(
            saved.associate { s ->
                val address = s.address.uppercase()
                address to (devices[address]?.copy(name = s.name, kind = s.kind) ?: NightDevice(s.name, s.kind, nowMs))
            },
        )

    fun heard(reading: DeviceRemote, nowMs: Long): NightStep {
        if (!reading.isFreshReading()) return NightStep(this, emptyList())
        val address = reading.address.uppercase()
        val device = devices[address] ?: return NightStep(this, emptyList())
        // "Low battery (19%)" and "Low battery (18%)" are the same problem.
        val problem = reading.warning?.substringBefore(" (")
        val fresh = device.copy(lastHeardMs = nowMs, headline = reading.headline)
        return change(address, fresh, problem, reading.warning.orEmpty(), urgent = true, nowMs)
    }

    fun tick(nowMs: Long): NightStep =
        devices.keys.fold(NightStep(this, emptyList())) { step, address ->
            val device = step.watch.devices.getValue(address)
            if (nowMs - device.lastHeardMs < SILENT_MS) {
                step
            } else {
                val next = step.watch.change(address, device, NO_READINGS, "No readings for ${SILENT_MS / 60_000} minutes", urgent = false, nowMs)
                NightStep(next.watch, step.alarms + next.alarms)
            }
        }

    fun summary(nowMs: Long): String {
        val reporting = devices.values.filter { it.headline != null && nowMs - it.lastHeardMs < SILENT_MS }
        val problems = devices.values.filter { it.problem != null }.map { "${it.name}: ${it.problem}" }
        val readings = reporting.mapNotNull { d -> d.headline?.let { "${d.name} $it" } }
        return (listOf("${reporting.size} of ${devices.size} reporting") + problems.ifEmpty { readings }).joinToString(" · ")
    }

    private fun change(address: String, device: NightDevice, problem: String?, text: String, urgent: Boolean, nowMs: Long): NightStep {
        val lastRung = problem?.let(device.rungAtMs::get)
        val ring = problem != null && problem != device.problem && (lastRung == null || nowMs - lastRung >= REPEAT_MS)
        val next =
            device.copy(
                problem = problem,
                rungAtMs = if (ring) device.rungAtMs + (problem to nowMs) else device.rungAtMs,
            )
        return NightStep(
            NightWatch(devices + (address to next)),
            if (ring) listOf(NightAlarm(address, "${device.name}: $text", urgent)) else emptyList(),
        )
    }

    companion object {
        const val NO_READINGS = "No readings"
        const val SILENT_MS = 15 * 60_000L

        /** A fridge or battery hovering at its limit rings once, not all night. */
        const val REPEAT_MS = 30 * 60_000L
    }
}
