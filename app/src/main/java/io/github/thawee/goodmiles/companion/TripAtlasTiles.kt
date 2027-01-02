package io.github.thawee.goodmiles.companion

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.text.Html
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Properties

internal data class AtlasOfflineMap(val name: String, val attribution: String, val xyz: Boolean, val minZoom: Int, val maxZoom: Int)

/** Only requests tiles in the visible viewport. Offline archives come from the user's own provider. */
internal class TripAtlasTiles(private val context: Context) {
    private val archive = File(context.filesDir, "trip-atlas.mbtiles")
    private val cache = File(context.cacheDir, "trip-atlas-tiles").apply { mkdirs() }

    private fun open(file: File): SQLiteDatabase = SQLiteDatabase.openDatabase(file.absolutePath, null,
        SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS)

    fun offlineMap(): AtlasOfflineMap? = if (archive.isFile) runCatching { inspect(archive) }.getOrNull() else null

    private fun inspect(file: File): AtlasOfflineMap = open(file).use { db ->
        val metadata = mutableMapOf<String, String>()
        db.rawQuery("SELECT substr(name,1,80), substr(value,1,4000) FROM metadata LIMIT 100", null).use { cursor ->
            while (cursor.moveToNext()) metadata[cursor.getString(0)] = cursor.getString(1).take(4000)
        }
        require(metadata["format"]?.lowercase() !in listOf("pbf", "mvt")) { "Choose raster MBTiles (PNG, JPEG or WebP), not vector tiles." }
        db.rawQuery("SELECT tile_data FROM tiles WHERE length(tile_data) BETWEEN 1 AND 3145728 LIMIT 1", null).use { cursor ->
            require(cursor.moveToFirst()) { "This MBTiles file contains no map tiles." }
            require(decode(cursor.getBlob(0)) != null) { "Choose raster MBTiles with PNG, JPEG or WebP map tiles." }
        }
        val min = metadata["minzoom"]?.toIntOrNull()?.coerceIn(1, 18) ?: 1
        val max = metadata["maxzoom"]?.toIntOrNull()?.coerceIn(min, 18) ?: 18
        AtlasOfflineMap(metadata["name"]?.takeIf { it.isNotBlank() }?.take(100) ?: "Imported offline map",
            metadata["attribution"]?.let { Html.fromHtml(it, Html.FROM_HTML_MODE_LEGACY).toString().trim() }
                ?.takeIf { it.isNotBlank() } ?: "Offline map · attribution not supplied in archive",
            metadata["scheme"].equals("xyz", ignoreCase = true), min, max)
    }

    fun import(uri: Uri): AtlasOfflineMap {
        val pending = File(context.filesDir, "trip-atlas-import.mbtiles")
        try {
            context.contentResolver.openInputStream(uri).use { input ->
                requireNotNull(input) { "The selected map could not be opened." }
                pending.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val count = input.read(buffer)
                        if (count == -1) break
                        total += count
                        require(total <= 2L * 1024 * 1024 * 1024) { "Choose an MBTiles map smaller than 2 GB." }
                        output.write(buffer, 0, count)
                    }
                }
            }
            val result = inspect(pending)
            check(pending.renameTo(archive)) { "The offline map could not be saved." }
            return result
        } finally {
            pending.delete()
        }
    }

    fun load(tile: AtlasTile, offline: AtlasOfflineMap?, allowNetwork: Boolean = true): Bitmap? {
        if (offline != null) return runCatching {
            open(archive).use { db ->
                db.rawQuery("SELECT tile_data FROM tiles WHERE zoom_level=? AND tile_column=? AND tile_row=? AND length(tile_data) BETWEEN 1 AND 3145728 LIMIT 1",
                    arrayOf(tile.zoom.toString(), tile.x.toString(), TripAtlasGeometry.mbtilesRow(tile, offline.xyz).toString())).use { cursor ->
                    if (cursor.moveToFirst()) decode(cursor.getBlob(0)) else null
                }
            }
        }.getOrNull()
        val file = File(cache, "${tile.zoom}-${tile.x}-${tile.y}.png")
        val headerFile = File(cache, "${tile.zoom}-${tile.x}-${tile.y}.properties")
        val headers = Properties().apply {
            if (headerFile.isFile) runCatching { headerFile.inputStream().use { load(it) } }
        }
        val cached = if (file.isFile) runCatching { decode(file.readBytes()) }.getOrNull() else null
        if (!allowNetwork) return cached
        if (cached != null && TripAtlasGeometry.cacheFresh(file.lastModified(), System.currentTimeMillis())) return cached
        val connection = URL("https://tile.openstreetmap.org/${tile.zoom}/${tile.x}/${tile.y}.png").openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 5000
            connection.readTimeout = 5000
            connection.setRequestProperty("User-Agent", "GoodmilesRoam/${BuildConfig.VERSION_NAME} (io.github.thawee.goodmiles.companion)")
            if (cached != null) {
                headers.getProperty("etag")?.let { connection.setRequestProperty("If-None-Match", it) }
                headers.getProperty("modified")?.let { connection.setRequestProperty("If-Modified-Since", it) }
            }
            if (connection.responseCode == HttpURLConnection.HTTP_NOT_MODIFIED && cached != null) {
                file.setLastModified(System.currentTimeMillis())
                return cached
            }
            if (connection.responseCode != HttpURLConnection.HTTP_OK) return cached
            val bytes = connection.inputStream.use { it.readTile() }
            val image = decode(bytes) ?: return cached
            file.writeBytes(bytes)
            Properties().apply {
                connection.getHeaderField("ETag")?.let { setProperty("etag", it) }
                connection.getHeaderField("Last-Modified")?.let { setProperty("modified", it) }
                headerFile.outputStream().use { store(it, null) }
            }
            return image
        } catch (_: Exception) {
            return cached
        } finally {
            connection.disconnect()
        }
    }

    /** Keep recent tiles for the policy's seven-day minimum, trim older entries on map opening. */
    fun trimCache() {
        val entries = cache.listFiles()?.filter { it.extension == "png" }?.sortedBy { it.lastModified() } ?: return
        var bytes = entries.sumOf { it.length() }
        for (file in entries) {
            if (bytes <= 128L * 1024 * 1024) break
            if (!TripAtlasGeometry.cacheFresh(file.lastModified(), System.currentTimeMillis())) {
                bytes -= file.length()
                file.delete()
                File(cache, file.nameWithoutExtension + ".properties").delete()
            }
        }
    }

    private fun decode(bytes: ByteArray): Bitmap? {
        if (bytes.size > 3 * 1024 * 1024) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth !in 1..1024 || bounds.outHeight !in 1..1024) return null
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    }

    private fun InputStream.readTile(): ByteArray {
        val output = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val count = read(buffer)
            if (count == -1) return output.toByteArray()
            require(output.size() + count <= 3 * 1024 * 1024) { "Map tile is too large." }
            output.write(buffer, 0, count)
        }
    }
}
