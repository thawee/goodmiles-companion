package io.github.thawee.goodmiles.companion

import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.URI
import kotlin.math.abs

data class LevelerGuidance(
    val headline: String,
    val detail: String,
    val isLevel: Boolean,
)

/** Pure UX helpers for smart pairing URL detection, outdoor leveling advice, and relative timestamps. */
object CompanionHelpers {
    private val URL_REGEX = Regex("""https?://[^\s<>"]+""", RegexOption.IGNORE_CASE)
    private val BARE_LAN_REGEX = Regex("""\b(?:192\.168|10\.\d{1,3}|172\.(?:1[6-9]|2\d|3[01]))\.\d{1,3}\.\d{1,3}:\d{2,5}(?:/[^\s<>"]*)?""")

    /** True if [raw] looks like a local-LAN / hotspot Goodmiles Cabin remote address. */
    fun isLikelyLocalCabinUrl(raw: String): Boolean {
        val normalized = CabinRemoteClient.normalizeBaseUrl(raw) ?: return false
        val host = runCatching { URI(normalized).host?.lowercase() }.getOrNull() ?: return false
        return host == "localhost" ||
            host.endsWith(".local") ||
            host.startsWith("192.168.") ||
            host.startsWith("10.") ||
            Regex("""^172\.(1[6-9]|2\d|3[01])\.""").containsMatchIn(host)
    }

    /** Extracts a local Cabin Remote URL from clipboard text, QR payload, or Share Sheet text. */
    fun extractLocalCabinUrl(text: String?): String? {
        val raw = text?.trim() ?: return null
        if (raw.isEmpty()) return null
        val explicit = URL_REGEX.find(raw)?.value
        if (explicit != null && isLikelyLocalCabinUrl(explicit)) {
            return CabinRemoteClient.normalizeBaseUrl(explicit)
        }
        val bare = BARE_LAN_REGEX.find(raw)?.value
        if (bare != null) {
            return CabinRemoteClient.normalizeBaseUrl("http://$bare")
        }
        return null
    }

    /** Short friendly host label for chips and headers (e.g., `192.168.43.1:51234`). */
    fun shortHostLabel(url: String): String {
        val normalized = CabinRemoteClient.normalizeBaseUrl(url) ?: return url
        val uri = runCatching { URI(normalized) }.getOrNull() ?: return url
        val host = uri.host ?: return url
        return if (uri.port > 0) "$host:${uri.port}" else host
    }

    /**
     * Converts calibrated pitch° (front/rear) and roll° (left/right) into clear outdoor wheel-block guidance.
     * Positive pitch = nose low (raise front); positive roll = left low (raise left).
     */
    fun levelerAdvice(
        pitchDeg: Double,
        rollDeg: Double,
        toleranceDeg: Double = 1.5,
    ): LevelerGuidance {
        val pitchNeeds = abs(pitchDeg) > toleranceDeg
        val rollNeeds = abs(rollDeg) > toleranceDeg
        if (!pitchNeeds && !rollNeeds) {
            return LevelerGuidance(
                headline = "Van is Level",
                detail = "Both axes within ±${"%.1f".format(toleranceDeg)}° — ready to camp!",
                isLevel = true,
            )
        }
        val fb =
            when {
                pitchDeg > toleranceDeg -> "Front"
                pitchDeg < -toleranceDeg -> "Rear"
                else -> null
            }
        val lr =
            when {
                rollDeg > toleranceDeg -> "Left"
                rollDeg < -toleranceDeg -> "Right"
                else -> null
            }
        val target = listOfNotNull(fb, lr).joinToString("-")
        val maxTilt = maxOf(abs(pitchDeg), abs(rollDeg))
        // Rough block estimate for a ~3.2 m wheelbase / ~1.8 m track campervan (~3 cm per degree across wheel track)
        val approxCm = (maxTilt * 3.0).toInt().coerceAtLeast(2)
        return LevelerGuidance(
            headline = "Raise $target",
            detail = "Place leveling block (~$approxCm cm) under $target wheels",
            isLevel = false,
        )
    }

    fun relativeTimeLabel(
        timestampMs: Long,
        nowMs: Long = System.currentTimeMillis(),
    ): String {
        if (timestampMs <= 0L) return "Saved"
        val diffSec = ((nowMs - timestampMs) / 1000L).coerceAtLeast(0L)
        return when {
            diffSec < 60L -> "Just now"
            diffSec < 3_600L -> "${diffSec / 60L} min ago"
            diffSec < 86_400L -> "${diffSec / 3_600L} hr ago"
            else -> "${diffSec / 86_400L} d ago"
        }
    }

    /** Formats a clickable Google Maps pin message for sharing a parked campervan location to chat apps. */
    fun parkedShareText(pin: ParkedRemote): String {
        val title = pin.label?.trim()?.takeIf { it.isNotEmpty() }?.let { " ($it)" }.orEmpty()
        return "Parked campervan$title: https://maps.google.com/?q=${pin.latitude},${pin.longitude}"
    }

    /**
     * True when the phone has a non-cellular site-local IPv4 interface up — covers both home/camp Wi-Fi
     * AND when the phone itself is hosting the mobile Wi-Fi hotspot for the head unit off-grid.
     */
    fun hasSiteLocalWifiOrHotspotIp(): Boolean =
        runCatching {
            val cellularPrefixes = listOf("rmnet", "r_rmnet", "ccmni", "radio", "pdp", "ppp", "wwan", "v4-", "tun", "dummy")
            NetworkInterface
                .getNetworkInterfaces()
                ?.asSequence()
                ?.filter { iface ->
                    iface.isUp &&
                        !iface.isLoopback &&
                        !iface.isPointToPoint &&
                        cellularPrefixes.none { iface.name.startsWith(it) }
                }?.flatMap { it.inetAddresses.asSequence() }
                ?.any { it is Inet4Address && it.isSiteLocalAddress } == true
        }.getOrDefault(true)

    /** Human-friendly diagnosis for the Cabin pairing card when not yet connected. */
    fun connectionDiagnostic(
        hasLocalNetwork: Boolean,
        hasUrl: Boolean,
        discoveredCount: Int,
        hasCachedStatus: Boolean,
    ): String =
        when {
            !hasLocalNetwork ->
                "Phone Wi-Fi / hotspot is off — connect to the same Wi-Fi or turn on your phone hotspot for the head unit."
            discoveredCount > 0 ->
                "Found $discoveredCount Goodmiles Cabin head unit(s) on Wi-Fi — tap below to connect."
            hasUrl && hasCachedStatus ->
                "Head unit unreachable on Wi-Fi — open Camp → Phone Remote on Goodmiles Cabin, or tap Retry Now."
            hasUrl ->
                "Waiting for head unit at saved address — open Camp → Phone Remote on the same Wi-Fi or hotspot."
            else ->
                "Open Goodmiles Cabin → Camp → Phone Remote on the same Wi-Fi/hotspot, then scan the QR once."
        }
}
