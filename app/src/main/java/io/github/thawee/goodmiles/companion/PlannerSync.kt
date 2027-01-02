package io.github.thawee.goodmiles.companion

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI

internal data class CabinPlan(val plan: TripPlanModel, val supportsRevision: Boolean)

internal fun TripPlanModel.content() = copy(updatedAtMs = 0, revision = 0)

private class Conflict : Exception()

/** Resolve only independent changes. Treat stop progress as a single value. */
internal fun reconcile(base: TripPlanModel?, phone: TripPlanModel, cabin: TripPlanModel): TripPlanModel? {
    if (phone.content() == cabin.content()) return cabin
    if (base == null) return if (cabin.content() == TripPlanModel() && cabin.revision == 0L) phone else null
    if (base.tripId != cabin.tripId || base.tripId != phone.tripId) return null
    fun <T> pick(old: T, local: T, remote: T): T = when {
        local == old -> remote
        remote == old || local == remote -> local
        else -> throw Conflict()
    }
    fun TripStopModel.details() = copy(visitedAtMs = null, visitedByGps = false, skipped = false)
    fun TripStopModel.progress() = Triple(visitedAtMs, visitedByGps, skipped)
    return try {
        val b = base.stops.associateBy { it.id }
        val p = phone.stops.associateBy { it.id }
        val c = cabin.stops.associateBy { it.id }
        val order = pick(b.keys.toList(), p.keys.toList(), c.keys.toList())
        val merged = (b.keys + p.keys + c.keys).associateWith { id ->
            val old = b[id]
            val local = p[id]
            val remote = c[id]
            if (old == null || local == null || remote == null) pick(old, local, remote)
            else {
                val (time, gps, skipped) = pick(old.progress(), local.progress(), remote.progress())
                pick(old.details(), local.details(), remote.details()).copy(visitedAtMs = time, visitedByGps = gps, skipped = skipped)
            }
        }
        val items = pick(base.packing, phone.packing, cabin.packing)
        val packed = (base.packing + items).distinct().filter { item ->
            fun state(plan: TripPlanModel) = if (item in plan.packing) item in plan.packed else null
            pick(state(base), state(phone), state(cabin)) == true
        }
        phone.copy(
            title = pick(base.title, phone.title, cabin.title),
            revision = cabin.revision,
            stops = order.map { requireNotNull(merged[it]) },
            packing = items, packed = items.filter { it in packed },
            updatedAtMs = maxOf(phone.updatedAtMs, cabin.updatedAtMs),
        )
    } catch (_: Conflict) { null }
}

internal fun pairedTripUrl(raw: String): String? {
    val base = CabinRemoteClient.normalizeBaseUrl(raw) ?: return null
    val uri = URI(base)
    return base.takeIf { uri.userInfo == null && uri.query == null && uri.fragment == null &&
        Regex("/[A-Za-z0-9_-]+/").matches(uri.rawPath.orEmpty()) }
}

internal fun exchangeTrip(raw: String, send: TripPlanModel? = null, revision: Long? = null): CabinPlan {
    val base = requireNotNull(pairedTripUrl(raw))
    val connection = URI(base + "api/trip").toURL().openConnection() as HttpURLConnection
    val protocol = "X-Goodmiles-Trip-Sync"
    return with(connection) {
        try {
            instanceFollowRedirects = false
            useCaches = false
            connectTimeout = 3500
            readTimeout = 5000
            if (send != null) {
                requestMethod = "POST"
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                if (revision != null) {
                    setRequestProperty(protocol, "2")
                    setRequestProperty("If-Match", "\"$revision\"")
                }
                doOutput = true
                val bytes = TripPlanCodec.encode(send).toByteArray()
                setFixedLengthStreamingMode(bytes.size)
                outputStream.use { it.write(bytes) }
            }
            if (responseCode != 200) throw IOException("HTTP $responseCode")
            if (send != null && revision == null) return exchangeTrip(raw)
            val v2 = getHeaderField(protocol) == "2"
            val data = SimpleJson.parseObject(inputStream.bufferedReader().use { it.readText() })
            val result = TripPlanCodec.fromMap(data)
            require((data["stops"] is List<*> || (!v2 && "stops" !in data)) && data.arr("stops").size == result.stops.size)
            require(result.stops.map { it.id }.distinct().size == result.stops.size)
            require(!v2 || data.longVal("revision") != null)
            if (send != null) require(v2 && result.content() == send.content() && result.revision >= requireNotNull(revision))
            CabinPlan(result, v2)
        } finally { disconnect() }
    }
}
