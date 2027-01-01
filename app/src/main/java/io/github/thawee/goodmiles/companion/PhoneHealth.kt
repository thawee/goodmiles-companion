package io.github.thawee.goodmiles.companion

private const val CRASH_WINDOW_MS = 7L * 24 * 60 * 60 * 1000
internal const val MAX_RETAINED_CRASHES = 64

/** Bounded timestamps only: never retain exception messages, stacks, URLs or records. */
internal fun recentCrashTimes(raw: String, nowMs: Long): List<Long> = raw.split(',')
    .mapNotNull(String::toLongOrNull)
    .filter { it > 0 && it <= nowMs && nowMs - it < CRASH_WINDOW_MS }
    .sorted().takeLast(MAX_RETAINED_CRASHES)

internal data class PhoneHealthCounts(val pending: Int, val crashes: Int?, val saveFailures: Int) {
    fun headers(): Map<String, String> = buildMap {
        put("X-Goodmiles-Phone-Pending", pending.coerceIn(0, 9999).toString())
        crashes?.let { put("X-Goodmiles-Phone-Crashes", it.coerceIn(0, 9999).toString()) }
        put("X-Goodmiles-Phone-Save-Failures", saveFailures.coerceIn(0, 9999).toString())
    }
}

internal data class PhoneTimingSnapshot(
    val startupMs: Long?,
    val reconnectMs: Long?,
    val requestMs: Long?,
    val successfulRequests: Int,
    val failedRequests: Int,
    val consecutiveFailures: Int,
)

/** All durations use monotonic time; a wall clock change cannot alter measured latency. */
internal class PhoneHealthTracker(private val processStartedMs: Long) {
    private var startupMs: Long? = null
    private var reconnectStartedMs: Long? = null
    private var reconnectMs: Long? = null
    private var requestMs: Long? = null
    private var successes = 0
    private var failures = 0
    private var consecutiveFailures = 0

    @Synchronized fun firstDraw(nowMs: Long) {
        if (startupMs == null) startupMs = (nowMs - processStartedMs).coerceAtLeast(0)
    }

    @Synchronized fun connecting(nowMs: Long) { reconnectStartedMs = nowMs }

    @Synchronized fun statusResult(success: Boolean, startedMs: Long, finishedMs: Long) {
        requestMs = (finishedMs - startedMs).coerceAtLeast(0)
        if (success) {
            successes++
            reconnectStartedMs?.let { reconnectMs = (finishedMs - it).coerceAtLeast(0) }
            reconnectStartedMs = null
            consecutiveFailures = 0
        } else {
            failures++
            consecutiveFailures++
            if (reconnectStartedMs == null) reconnectStartedMs = startedMs
        }
    }

    @Synchronized fun snapshot() = PhoneTimingSnapshot(startupMs, reconnectMs, requestMs, successes, failures, consecutiveFailures)
}

internal data class PhonePilotSnapshot(
    val timing: PhoneTimingSnapshot,
    val crashesToday: Int,
    val crashesWeek: Int,
    val processPssKb: Long,
    val javaUsedBytes: Long,
    val javaLimitBytes: Long,
    val nativeBytes: Long,
    val memoryLow: Boolean,
) {
    fun report(): String = buildString {
        fun duration(value: Long?) = value?.let { "${it}ms" } ?: "not measured yet"
        appendLine("Startup to first draw: ${duration(timing.startupMs)} (this process)")
        appendLine("Cabin connect / reconnect: ${duration(timing.reconnectMs)}")
        appendLine("Last Cabin status poll: ${duration(timing.requestMs)}")
        appendLine("Cabin status polls this process: ${timing.successfulRequests} succeeded · ${timing.failedRequests} failed · ${timing.consecutiveFailures} consecutive failures")
        appendLine("Memory: process PSS ${processPssKb / 1024}MB · Java heap ${javaUsedBytes / 1048576}/${javaLimitBytes / 1048576}MB · native allocated ${nativeBytes / 1048576}MB")
        appendLine("Android memory pressure: ${if (memoryLow) "low memory" else "normal"}")
        append("Recorded uncaught crashes: $crashesToday in 24h · $crashesWeek in 7d (up to $MAX_RETAINED_CRASHES retained; excludes system kills / ANRs)")
    }
}
