package io.github.thawee.goodmiles.companion

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal val spotTypes = listOf("Parking", "Scenic stop", "Wild camping", "Campsite")
internal val visitStates = listOf("Want to visit", "Visited")
internal val overnightStates = listOf("Unknown", "Allowed", "Ask first", "Prohibited")

/** Local observations are never attached to public shares or to a trip stop. */
data class SpotDetails(
    val type: String = "",
    val visit: String = "",
    val favourite: Boolean = false,
    val overnight: String = "Unknown",
    val conditions: String = "",
    val savedAtMs: Long = 0,
    val accuracyM: Double? = null,
    val sourceUrl: String = "",
    val photos: List<String> = emptyList(),
    val voice: String = "",
) {
    fun validate() {
        require(type.isEmpty() || type in spotTypes)
        require(visit.isEmpty() || visit in visitStates)
        require(overnight in overnightStates)
        require(conditions.length <= 4000 && sourceUrl.length <= 8192 && savedAtMs >= 0)
        require(accuracyM == null || accuracyM.isFinite() && accuracyM >= 0)
        require(photos.size <= 6 && photos.all { it.matches(Regex("[A-Za-z0-9-]+\\.jpg")) })
        require(voice.isEmpty() || voice.matches(Regex("[A-Za-z0-9-]+\\.m4a")))
    }

    fun fields() = mapOf(
        "type" to type, "visit" to visit, "favourite" to favourite, "overnight" to overnight,
        "conditions" to conditions, "savedAtMs" to savedAtMs, "accuracyM" to accuracyM,
        "sourceUrl" to sourceUrl, "photos" to photos, "voice" to voice,
    )

    companion object {
        fun read(raw: Any?): SpotDetails {
            if (raw == null) return SpotDetails()
            val m = raw as Map<*, *>
            return SpotDetails(
                m["type"] as String, m["visit"] as String, m["favourite"] as Boolean,
                m["overnight"] as String, m["conditions"] as String, (m["savedAtMs"] as Number).toLong(),
                (m["accuracyM"] as Number?)?.toDouble(), m["sourceUrl"] as String,
                (m["photos"] as List<*>).map { it as String }, m["voice"] as String,
            )
        }
    }
}

internal fun spotTime(ms: Long): String = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault())
    .format(DateTimeFormatter.ofPattern("d MMM yyyy · HH:mm"))

internal fun newSpot(lat: Double, lon: Double, accuracyM: Double? = null, now: Long = System.currentTimeMillis()) =
    PlacesProfile(name = "Spot · ${spotTime(now)}", latitude = lat, longitude = lon, kind = "place",
        spot = SpotDetails(type = "Parking", visit = "Want to visit", savedAtMs = now, accuracyM = accuracyM))

internal fun PlacesProfile.toPin() = TripStopModel(0, name, latitude = latitude, longitude = longitude,
    url = spot.sourceUrl.ifBlank { null })

internal fun TripStopModel.asSavedPlace(now: Long) = PlacesProfile(
    name = name.take(160), kind = kind?.takeIf { it in PlacesKinds } ?: "place",
    latitude = latitude.takeIf { hasCoordinates }, longitude = longitude.takeIf { hasCoordinates },
    feeBaht = feeBaht, privateNotes = listOfNotNull(note, campInfo).joinToString("\n").take(4000),
    spot = SpotDetails(visit = "Want to visit", savedAtMs = now, sourceUrl = url.orEmpty()),
).also { it.validate() }
