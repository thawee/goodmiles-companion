package io.github.thawee.goodmiles.companion

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.zip.ZipInputStream
import javax.xml.parsers.SAXParserFactory
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.helpers.DefaultHandler

/** Imports explicit destinations only. Place names remain useful stops without invented coordinates. */
object TripImports {
    private const val MAX_BYTES = 4 * 1024 * 1024
    private const val MAX_STOPS = 1000
    private const val MAX_URL = 16384
    private val links = Regex("""(?:https?://|geo:)[^\s<>\"']+""", RegexOption.IGNORE_CASE)
    private const val NUMBER = "[+-]?(?:\\d+(?:\\.\\d*)?|\\.\\d+)"
    private val pair = Regex("""^\s*($NUMBER)\s*,\s*($NUMBER)(?:\s*\((.*?)\))?\s*$""")
    private val pin = Regex("""!3d($NUMBER)!4d($NUMBER)""")
    private val routePin = Regex("""!1d($NUMBER)!2d($NUMBER)""")
    private val mapHosts = setOf(
        "google.com", "www.google.com", "maps.google.com", "maps.google.co.th", "google.co.th", "www.google.co.th",
        "google.co.uk", "www.google.co.uk", "maps.google.co.uk", "google.co.jp", "www.google.co.jp", "maps.google.co.jp",
        "google.de", "www.google.de", "maps.google.de", "google.fr", "www.google.fr", "maps.google.fr",
        "google.com.au", "www.google.com.au", "maps.google.com.au", "maps.google.ca", "google.ca", "www.google.ca",
    )

    fun parse(text: String, label: String? = null): List<TripStopModel> {
        require(text.length <= MAX_BYTES) { "Import is too large (maximum 4 MiB)" }
        val value = text.trim().removePrefix("\uFEFF")
        if (value.isEmpty()) return emptyList()
        if (value.startsWith("<")) return xml(value)
        if (value.startsWith("{")) return geoJson(value)
        val rows = csv(value)
        if (rows.isNotEmpty()) return reindex(rows)
        val found = links.findAll(value).take(MAX_STOPS + 1).toList()
        require(found.size <= MAX_STOPS) { "Too many map links" }
        if (found.isNotEmpty()) {
            val out = mutableListOf<TripStopModel>()
            found.forEach { match ->
                val raw = match.value.trimEnd('.', ',', ';', ']', '}').let {
                    if (it.endsWith(')') && it.count { c -> c == ')' } > it.count { c -> c == '(' }) it.dropLast(1) else it
                }
                val lineStart = value.lastIndexOf('\n', match.range.first).let { it + 1 }
                val prefix = value.substring(lineStart, match.range.first).trim().trimEnd(':', '-', '•').trim()
                val name = label?.takeIf { found.size == 1 } ?: prefix.takeIf { it.isNotBlank() && !links.containsMatchIn(it) }
                out += parseLink(raw, name)
                require(out.size <= MAX_STOPS) { "Too many trip stops" }
            }
            return reindex(out)
        }
        return value.lineSequence().filter { it.isNotBlank() }.take(MAX_STOPS + 1).map { line ->
            val coordinate = coordinates(line)
            stop(label ?: pair.matchEntire(line)?.groupValues?.get(3)?.takeIf { it.isNotBlank() } ?: line, coordinate)
        }.toList().also { require(it.size <= MAX_STOPS) { "Too many trip stops" } }.let(::reindex)
    }

    fun readFile(input: InputStream): List<TripStopModel> {
        val bytes = boundedRead(input)
        if (bytes.size >= 4 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()) {
            ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
                val files = mutableListOf<Pair<String, ByteArray>>()
                var expanded = 0
                var entries = 0
                while (true) {
                    val entry = zip.nextEntry ?: break
                    require(++entries <= 64) { "Too many archive entries" }
                    val body = boundedRead(zip, MAX_BYTES - expanded)
                    expanded += body.size
                    if (!entry.isDirectory && entry.name.endsWith(".kml", true)) files += entry.name to body
                    zip.closeEntry()
                }
                require(files.isNotEmpty()) { "KMZ does not contain a KML document" }
                // KMZ's principal document is doc.kml; other KML entries may be overlays, not extra stops.
                val principal = files.firstOrNull { it.first.equals("doc.kml", true) } ?: files.first()
                return parse(principal.second.toString(Charsets.UTF_8))
            }
        }
        return parse(bytes.toString(Charsets.UTF_8))
    }

    fun isShort(url: String?): Boolean {
        val uri = safeUri(url) ?: return false
        return uri.scheme.equals("https", true) && when (uri.host.lowercase()) {
            "maps.app.goo.gl" -> uri.rawPath.orEmpty().length > 1
            "goo.gl" -> uri.path.orEmpty().startsWith("/maps/")
            else -> false
        }
    }

    /** Blocking and optional: callers run this on IO. Failure always preserves the original stop. */
    fun resolve(stops: List<TripStopModel>): List<TripStopModel> {
        require(stops.size <= MAX_STOPS) { "Too many trip stops" }
        var requests = 0
        val out = mutableListOf<TripStopModel>()
        stops.forEach { original ->
            var current = original.url
            var resolved: List<TripStopModel>? = null
            if (!original.hasCoordinates && isShort(current)) {
                val seen = mutableSetOf<String>()
                for (hop in 0 until 4) {
                    val url = current ?: break
                    if (requests >= 8 || !isShort(url) || !seen.add(url)) break
                    requests++
                    val next = runCatching {
                        val connection = URI(url).toURL().openConnection() as HttpURLConnection
                        try {
                            connection.instanceFollowRedirects = false
                            connection.connectTimeout = 1200
                            connection.readTimeout = 1200
                            connection.setRequestProperty("User-Agent", "Goodmiles-Roam/1")
                            val status = connection.responseCode
                            if (status !in listOf(301, 302, 303, 307, 308)) null
                            else connection.getHeaderField("Location")?.takeIf { it.length <= MAX_URL }?.let { URI(url).resolve(it).toString() }
                        } finally {
                            connection.disconnect()
                        }
                    }.getOrNull() ?: break
                    val nextUri = safeUri(next) ?: break
                    if (!nextUri.scheme.equals("https", true)) break
                    if (isShort(next)) current = next
                    else {
                        if (isMap(nextUri)) resolved = runCatching { parseLink(next, null) }.getOrNull()
                        break
                    }
                }
            }
            val imported = resolved?.takeIf { it.isNotEmpty() }
            if (imported == null) out += original
            else imported.forEachIndexed { index, item ->
                out += original.copy(
                    id = if (index == 0) original.id else (stops.maxOfOrNull { it.id } ?: 0L) + out.size + 1,
                    name = if (imported.size == 1 && !genericName(original.name)) original.name else item.name,
                    latitude = item.latitude,
                    longitude = item.longitude,
                    url = if (imported.size == 1) original.url else item.url,
                )
            }
            require(out.size <= MAX_STOPS) { "Too many resolved trip stops" }
        }
        return out
    }

    private fun parseLink(raw: String, label: String?): List<TripStopModel> {
        if (raw.length > MAX_URL) return emptyList()
        if (raw.startsWith("geo:", true)) {
            val body = raw.substringAfter(':')
            val query = parameters(body.substringAfter('?', ""))["q"]
            val target = query ?: body.substringBefore('?').substringBefore(';')
            val match = pair.matchEntire(target)
            return listOf(stop(label ?: match?.groupValues?.get(3)?.takeIf { it.isNotBlank() } ?: target, coordinates(target), raw))
        }
        val uri = safeUri(raw) ?: return emptyList()
        if (isShort(raw)) return listOf(stop(label ?: "Google Maps place", null, raw))
        if (!isMap(uri)) return emptyList()
        val query = parameters(uri.rawQuery.orEmpty())
        val path = uri.rawPath.orEmpty().split('/').map(::decode)
        val dirIndex = path.indexOf("dir")
        val directions = query.containsKey("destination") || query.containsKey("daddr") || dirIndex >= 0
        if (directions) {
            val targets = if (query.containsKey("destination") || query.containsKey("daddr")) {
                listOfNotNull(query["origin"] ?: query["saddr"]) + query["waypoints"].orEmpty().split('|').filter { it.isNotBlank() } + listOfNotNull(query["destination"] ?: query["daddr"])
            } else path.drop(dirIndex + 1).takeWhile { !it.startsWith('@') && !it.startsWith("data=") }.filter { it.isNotBlank() }
            val pins = routePin.findAll(decode(uri.rawPath.orEmpty())).mapNotNull { valid(it.groupValues[2].toDoubleOrNull(), it.groupValues[1].toDoubleOrNull()) }.toList()
            return targets.mapIndexedNotNull { index, target ->
                if (target.lowercase() in setOf("your location", "my location", "current location")) null
                else {
                    val gps = coordinates(target) ?: pins.getOrNull(index).takeIf { pins.size == targets.size }
                    val queryValue = gps?.let { "${it.first},${it.second}" } ?: target
                    stop(target, gps, "https://www.google.com/maps/search/?api=1&query=${URLEncoder.encode(queryValue, "UTF-8")}")
                }
            }
        }
        val placeIndex = path.indexOf("place")
        val placeName = path.getOrNull(placeIndex + 1).takeIf { placeIndex >= 0 && !it.orEmpty().startsWith('@') }
        val target = query["query"] ?: query["q"] ?: query["destination"]
        val pinMatch = pin.findAll(decode(uri.rawPath.orEmpty())).lastOrNull()
        val pinCoordinates = pinMatch?.let { valid(it.groupValues[1].toDoubleOrNull(), it.groupValues[2].toDoubleOrNull()) }
        val exact = pinCoordinates ?: target?.let(::coordinates) ?: placeName?.let(::coordinates)
        val name = label ?: target?.let { pair.matchEntire(it)?.groupValues?.get(3)?.takeIf(String::isNotBlank) ?: it }
            ?: placeName ?: "Google Maps place"
        return listOf(stop(name, exact, raw))
    }

    private fun safeUri(raw: String?): URI? = runCatching {
        if (raw == null || raw.length > MAX_URL) return null
        URI(raw).takeIf { it.host != null && it.rawUserInfo == null && (it.port == -1 || it.port == 443) && it.scheme.lowercase() in setOf("http", "https") }
    }.getOrNull()

    private fun isMap(uri: URI): Boolean = uri.host.lowercase() in mapHosts &&
        (uri.host.lowercase().startsWith("maps.") || uri.path == "/maps" || uri.path.orEmpty().startsWith("/maps/"))

    private fun parameters(raw: String): Map<String, String> = raw.split('&').take(100).associate {
        decode(it.substringBefore('=')) to decode(it.substringAfter('=', ""))
    }

    private fun decode(value: String): String = runCatching { URLDecoder.decode(value, "UTF-8") }.getOrDefault(value)

    private fun valid(lat: Double?, lon: Double?): Pair<Double, Double>? =
        if (lat != null && lon != null && lat.isFinite() && lon.isFinite() && lat in -90.0..90.0 && lon in -180.0..180.0 && (lat != 0.0 || lon != 0.0)) lat to lon else null

    private fun coordinates(value: String): Pair<Double, Double>? = pair.matchEntire(value)?.let {
        valid(it.groupValues[1].toDoubleOrNull(), it.groupValues[2].toDoubleOrNull())
    }

    private fun stop(name: String, point: Pair<Double, Double>?, url: String? = null, note: String? = null): TripStopModel =
        TripStopModel(0, name.trim().take(512).ifBlank { "Imported place" }, note = note?.trim()?.take(8192)?.takeIf { it.isNotBlank() }, latitude = point?.first, longitude = point?.second, url = url)

    private fun genericName(name: String): Boolean = name == "Google Maps place" || name == "Imported place"
    private fun reindex(stops: List<TripStopModel>): List<TripStopModel> {
        val base = System.currentTimeMillis()
        return stops.mapIndexed { index, stop -> stop.copy(id = base + index) }
    }

    private fun boundedRead(input: InputStream, limit: Int = MAX_BYTES): ByteArray {
        require(limit >= 0) { "Archive is too large" }
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val count = input.read(buffer, 0, minOf(buffer.size, limit - output.size() + 1))
            if (count < 0) break
            if (count == 0) continue
            require(output.size() + count <= limit) { "Import is too large (maximum 4 MiB expanded)" }
            output.write(buffer, 0, count)
        }
        return output.toByteArray()
    }

    private fun geoJson(text: String): List<TripStopModel> {
        val root = SimpleJson.parseObject(text)
        val features = when (root["type"]) {
            "FeatureCollection" -> root["features"] as? List<*> ?: error("Missing GeoJSON features")
            "Feature" -> listOf(root)
            else -> throw IllegalArgumentException("Expected a GeoJSON FeatureCollection")
        }
        require(features.size <= MAX_STOPS) { "Too many GeoJSON features" }
        return reindex(features.mapNotNull { raw ->
            val feature = raw as? Map<*, *> ?: return@mapNotNull null
            val geometry = feature["geometry"] as? Map<*, *>
            val props = feature["properties"] as? Map<*, *> ?: emptyMap<Any, Any>()
            val location = props["location"] as? Map<*, *> ?: emptyMap<Any, Any>()
            val values = geometry?.get("coordinates") as? List<*>
            val point = if (geometry?.get("type") == "Point" && values != null) valid((values.getOrNull(1) as? Number)?.toDouble(), (values.getOrNull(0) as? Number)?.toDouble()) else null
            val url = (props["google_maps_url"] ?: props["url"]) as? String
            val name = (location["name"] ?: props["name"] ?: props["title"]) as? String
            val fallback = url?.let { parseLink(it, name).firstOrNull() }
            if (point == null && name.isNullOrBlank() && fallback == null) null
            else stop(name ?: fallback?.name ?: "Imported place", point ?: fallback?.let { valid(it.latitude, it.longitude) }, url?.takeIf { safeUri(it) != null }, (props["Comment"] ?: props["comment"] ?: props["description"]) as? String)
        })
    }

    private fun csv(text: String): List<TripStopModel> {
        val first = text.lineSequence().firstOrNull().orEmpty().lowercase()
        if (!first.contains(',') || !listOf("title", "name", "url", "latitude").any(first::contains)) return emptyList()
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val field = StringBuilder()
        var quoted = false
        var index = 0
        fun fieldEnd() { row += field.toString(); field.setLength(0); require(row.size <= 100) { "Too many CSV columns" } }
        fun rowEnd() { fieldEnd(); if (row.any { it.isNotBlank() }) rows += row; row = mutableListOf(); require(rows.size <= MAX_STOPS + 1) { "Too many CSV rows" } }
        while (index < text.length) {
            val c = text[index++]
            when {
                c == '"' && quoted && text.getOrNull(index) == '"' -> { field.append('"'); index++ }
                c == '"' -> quoted = !quoted
                c == ',' && !quoted -> fieldEnd()
                c == '\n' && !quoted -> rowEnd()
                c != '\r' || quoted -> field.append(c)
            }
        }
        require(!quoted) { "Unclosed CSV quote" }
        if (field.isNotEmpty() || row.isNotEmpty()) rowEnd()
        if (rows.isEmpty()) return emptyList()
        val header = rows.first().map { it.trim().lowercase() }
        fun List<String>.cell(vararg keys: String): String? = keys.firstNotNullOfOrNull { key -> getOrNull(header.indexOf(key))?.trim()?.takeIf { it.isNotBlank() } }
        return rows.drop(1).mapNotNull { cells ->
            val name = cells.cell("title", "name")
            val url = cells.cell("url", "google maps url", "google_maps_url")
            val parsed = url?.let { parseLink(it, name).firstOrNull() }
            val point = valid(cells.cell("latitude", "lat")?.toDoubleOrNull(), cells.cell("longitude", "lon", "lng")?.toDoubleOrNull())
            if (name == null && parsed == null && point == null) null
            else stop(name ?: parsed?.name ?: "Imported place", point ?: parsed?.let { valid(it.latitude, it.longitude) }, url?.takeIf { safeUri(it) != null }, cells.cell("note", "notes", "comment", "description"))
        }
    }

    private fun xml(text: String): List<TripStopModel> {
        require(!text.contains(Regex("""<!\s*(?:DOCTYPE|ENTITY)""", RegexOption.IGNORE_CASE))) { "XML entities and document types are not supported" }
        val out = mutableListOf<TripStopModel>()
        val factory = SAXParserFactory.newInstance().apply { isNamespaceAware = true }
        // Android and the JVM expose different feature sets. Entity resolution is also blocked below.
        listOf("http://xml.org/sax/features/external-general-entities", "http://xml.org/sax/features/external-parameter-entities", "http://apache.org/xml/features/nonvalidating/load-external-dtd").forEach {
            runCatching { factory.setFeature(it, false) }
        }
        val handler = object : DefaultHandler() {
            var depth = 0
            var pointDepth = 0
            var pointType = ""
            var name: String? = null
            var note: String? = null
            var location: Pair<Double, Double>? = null
            var inPoint = false
            var capture: String? = null
            val content = StringBuilder()

            override fun resolveEntity(publicId: String?, systemId: String?): InputSource = throw SAXException("External entities are not supported")
            override fun startElement(uri: String?, local: String, qName: String?, attributes: Attributes) {
                require(++depth <= 64) { "XML nesting limit exceeded" }
                val tag = local.ifBlank { qName.orEmpty().substringAfter(':') }.lowercase()
                if (tag in setOf("placemark", "wpt", "rtept", "trkpt")) {
                    require(pointDepth == 0) { "Nested XML points are not supported" }
                    pointDepth = depth; pointType = tag; name = null; note = null; location = null
                    if (tag != "placemark") location = valid(attributes.getValue("lat")?.toDoubleOrNull(), attributes.getValue("lon")?.toDoubleOrNull())
                }
                if (tag == "point") inPoint = true
                if (pointDepth > 0 && (tag in setOf("name", "desc", "description", "cmt") || (tag == "coordinates" && inPoint))) { capture = tag; content.setLength(0) }
            }
            override fun characters(chars: CharArray, start: Int, length: Int) {
                if (capture != null) { require(content.length + length <= 65536) { "XML field is too large" }; content.append(chars, start, length) }
            }
            override fun endElement(uri: String?, local: String, qName: String?) {
                val tag = local.ifBlank { qName.orEmpty().substringAfter(':') }.lowercase()
                if (capture == tag) {
                    val value = content.toString().trim()
                    when (tag) {
                        "name" -> name = value
                        "desc", "description", "cmt" -> note = value
                        "coordinates" -> { val values = value.split(Regex("\\s+")).firstOrNull().orEmpty().split(','); location = valid(values.getOrNull(1)?.toDoubleOrNull(), values.getOrNull(0)?.toDoubleOrNull()) }
                    }
                    capture = null
                }
                if (tag == "point") inPoint = false
                if (pointDepth == depth && tag == pointType) {
                    // Named track points are destinations; unnamed dense track geometry is not an itinerary.
                    if (location != null && (pointType != "trkpt" || !name.isNullOrBlank())) {
                        require(out.size < MAX_STOPS) { "Too many XML points" }
                        out += stop(name ?: "Waypoint ${out.size + 1}", location, note = note)
                    }
                    pointDepth = 0
                }
                depth--
            }
        }
        try { factory.newSAXParser().parse(InputSource(text.reader()), handler) }
        catch (error: SAXException) { throw IllegalArgumentException("Invalid waypoint XML", error) }
        return reindex(out)
    }
}
