package io.github.thawee.goodmiles.companion

import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.edit
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.*
import java.net.HttpURLConnection
import java.net.URI
import java.util.UUID

internal fun cabinCaptures(json: String): List<PlacesProfile> {
    val root = SimpleJson.parseObject(json)
    require((root["version"] as Number).toDouble() == 1.0)
    val rows = root["spots"] as List<*>
    require(rows.size <= 256)
    return rows.map {
        val row = it as Map<*, *>
        val id = row["id"] as String
        require(UUID.fromString(id).toString() == id)
        val time = (row["capturedAtMs"] as Number).toLong()
        require(time > 0)
        val lat = (row["latitude"] as Number).toDouble()
        val lon = (row["longitude"] as Number).toDouble()
        require(lat != 0.0 || lon != 0.0)
        val accuracy = (row["accuracyM"] as Number).toDouble()
        require(accuracy > 0 && accuracy <= 100)
        newSpot(lat, lon, accuracy, time)
            .copy(id = "cabin-$id", name = row["name"] as String).also { p -> p.validate() }
    }.also { list -> require(list.distinctBy { it.id }.size == list.size) }
}

internal suspend fun importCabinSpots(
    incoming: List<PlacesProfile>,
    book: PlacesNotebook,
    persist: suspend (PlacesNotebook) -> Boolean,
    acknowledge: suspend (List<String>) -> Unit,
) {
    val existing = book.places.mapTo(hashSetOf()) { it.id }
    val fresh = incoming.filterNot { it.id in existing }
    if (fresh.isNotEmpty() && !persist(book.copy(places = fresh + book.places))) return
    acknowledge(incoming.map { it.id.removePrefix("cabin-") })
}

internal fun favouritesPayload(places: List<PlacesProfile>): String {
    val pins = places.filter { it.spot.favourite && it.toPin().hasCoordinates }
    require(pins.size <= 500) { "Cabin holds up to 500 favourites." }
    return SimpleJson.encode(mapOf("version" to 1, "places" to pins.map {
        mapOf("id" to it.id, "name" to it.name, "latitude" to it.latitude, "longitude" to it.longitude)
    }))
}

private class UnsupportedSpots : Exception()

internal fun spotExchange(peer: String, path: String, body: String? = null): String {
    val base = requireNotNull(pairedTripUrl(peer))
    val connection = URI("${base}api/$path").toURL().openConnection() as HttpURLConnection
    return with(connection) {
        try {
            instanceFollowRedirects = false
            useCaches = false
            connectTimeout = 3000
            readTimeout = 4000
            if (body != null) {
                requestMethod = "POST"
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                outputStream.use { it.write(body.toByteArray()) }
            }
            if (responseCode == 404) throw UnsupportedSpots()
            check(responseCode in 200..299)
            val response = inputStream.bufferedReader().use { reader ->
                val buffer = CharArray(8192)
                buildString {
                    while (true) {
                        val n = reader.read(buffer)
                        if (n < 0) break
                        require(length + n <= 512 * 1024)
                        append(buffer, 0, n)
                    }
                }
            }
            if (body != null) check(SimpleJson.parseObject(response)["ok"] == true)
            response
        } finally {
            disconnect()
        }
    }
}

internal class SpotSharing(private val preferences: android.content.SharedPreferences, val peer: String) {
    var enabled by mutableStateOf(peer.isNotEmpty() && preferences.getString("spots_peer", "") == peer)
        private set
    var message by mutableStateOf("")
    var clearing by mutableStateOf(peer.isNotEmpty() && preferences.getString("spots_clear", "") == peer)
        private set

    fun toggle(share: Boolean) {
        enabled = share
        clearing = !share
        preferences.edit {
            putString("spots_peer", if (share) peer else "")
            putString("spots_clear", if (share) "" else peer)
        }
        message = if (share) "Waiting to send favourites…" else "Waiting for Cabin to remove favourites…"
    }

    fun cleared() {
        preferences.edit { remove("spots_clear") }
        clearing = false
    }
}

@Composable
internal fun rememberSpotSharing(controller: PlacesController, url: String, connected: Boolean, trusted: Boolean): SpotSharing {
    val context = LocalContext.current
    val prefs = remember(context) { PhoneBackupStore(context).phone }
    val peer = url.takeIf { trusted && prefs.getString("planner_peer", "") == it && pairedTripUrl(it) != null }.orEmpty()
    val sharing = remember(peer) { SpotSharing(prefs, peer) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(sharing, connected, controller.ready, sharing.enabled, sharing.clearing, lifecycle) {
        if (!connected || peer.isEmpty() || !controller.ready) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            var sent: String? = null
            while (isActive) {
                try {
                    val incoming = withContext(Dispatchers.IO) { cabinCaptures(spotExchange(peer, "spots")) }
                    // Acknowledge only IDs present in the durable notebook. A failed write is retried.
                    if (incoming.isNotEmpty() && !controller.busy) {
                        val before = controller.book.places.size
                        importCabinSpots(incoming, controller.book, controller::persist) { ids ->
                            val count = controller.book.places.size - before
                            if (count > 0) controller.message = "Saved ${countLabel(count, "spot")} from Cabin."
                            val ack = SimpleJson.encode(mapOf("ids" to ids))
                            withContext(Dispatchers.IO) { spotExchange(peer, "spots/ack", ack) }
                        }
                    }
                    if (sharing.enabled || sharing.clearing) {
                        val places = if (sharing.enabled) controller.book.places else emptyList()
                        val payload = withContext(Dispatchers.Default) { favouritesPayload(places) }
                        if (sent != payload) {
                            withContext(Dispatchers.IO) { spotExchange(peer, "favourites", payload) }
                            sent = payload
                            if (sharing.clearing) sharing.cleared()
                        }
                    }
                    sharing.message = if (sharing.enabled) "GPS favourites synced with Cabin." else "Connected to Cabin."
                } catch (e: CancellationException) {
                    throw e
                } catch (_: UnsupportedSpots) {
                    sharing.message = "Update Cabin to sync spots."
                    return@repeatOnLifecycle
                } catch (_: Exception) {
                    sharing.message = if (sharing.enabled && controller.book.places.count { it.spot.favourite && it.toPin().hasCoordinates } > 500)
                        "Cabin holds up to 500 GPS favourites." else "Spot sync interrupted. Retrying…"
                }
                delay(10_000)
            }
        }
    }
    return sharing
}
