package io.github.thawee.goodmiles.companion

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.util.AtomicFile
import java.io.File
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.UUID

internal fun notebookDocuments() = LocalDocuments(validate = { _, text ->
    runCatching { PlacesNotebookCodec.decode(text) }.isSuccess
})

internal class PlacesStore(private val context: Context) {
    private val file = File(PhoneBackupStore(context).directory, "places-notebook.json")
    private val document = notebookDocuments()
    val recoveryMessage: String?
        get() = document.recoveries.value.takeIf { it.any { recovery -> recovery.usedPrevious } }
            ?.let { "Recovered your notebook from the previous saved copy. The damaged original will be preserved when you save." }

    fun read(): PlacesNotebook {
        val text = document.read(file)
        check(text != null || (!file.exists() && !File(file.parentFile, "${file.name}.previous").exists())) { "Your notebook could not be read. Its original file has been kept; restore a backup before editing." }
        val book = text?.let(PlacesNotebookCodec::decode) ?: return PlacesNotebook()
        if (recoveryMessage == null) runCatching { pruneUnusedMedia(book) }
        return book
    }

    // Keep media referenced by either recoverable generation. Allow in-flight edits a day of grace.
    private fun pruneUnusedMedia(book: PlacesNotebook) {
        val folder = File(context.noBackupFilesDir, "spot-media")
        val files = folder.listFiles() ?: return
        val previous = File(file.parentFile, "${file.name}.previous")
        val books = listOfNotNull(book, previous.takeIf { it.exists() }?.let { PlacesNotebookCodec.decode(it.readText()) })
        val keep = books.flatMap { it.places }.flatMap { it.spot.photos + it.spot.voice }.toSet()
        val cutoff = System.currentTimeMillis() - 86_400_000L
        val generated = Regex("[a-f0-9-]{36}[.](jpg|m4a)")
        files.filter { it.isFile && it.name.matches(generated) && it.lastModified() < cutoff && it.name !in keep }
            .forEach { it.delete() }
    }

    fun write(book: PlacesNotebook) {
        check(document.write(file, PlacesNotebookCodec.encode(book))) { "Could not save the notebook. Keep this screen open and try saving again." }
    }

    fun photo(name: String): File {
        require(name.matches(Regex("[A-Za-z0-9-]+\\.jpg")))
        return File(File(context.filesDir, "places-photos"), name)
    }

    fun spotFile(name: String): File {
        require(name.matches(Regex("[A-Za-z0-9-]+[.](jpg|m4a)")))
        val folder = File(context.noBackupFilesDir, "spot-media")
        folder.mkdirs()
        return File(folder, name)
    }

    /** Copy while the picker grant is alive; photos keep working after a reboot. */
    fun importPhoto(uri: Uri, spot: Boolean = false): String {
        val raw = context.contentResolver.openInputStream(uri)?.use { input ->
            val bytes = input.readBounded(12_000_001)
            require(bytes.size <= 12_000_000) { "Choose a photo smaller than 12 MB." }
            bytes
        } ?: error("Could not read that photo.")
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(raw, 0, raw.size, bounds)
        require(bounds.outWidth in 1..40000 && bounds.outHeight in 1..40000) { "Choose a supported image." }
        val options = BitmapFactory.Options().apply {
            inSampleSize = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / inSampleSize > 1800) inSampleSize *= 2
        }
        val decoded = BitmapFactory.decodeByteArray(raw, 0, raw.size, options) ?: error("Could not decode the photo.")
        val orientation = runCatching {
            raw.inputStream().use { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL) }
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
        val matrix = Matrix().apply {
            when (orientation) {
                ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> setScale(-1f, 1f)
                ExifInterface.ORIENTATION_ROTATE_180 -> setRotate(180f)
                ExifInterface.ORIENTATION_FLIP_VERTICAL -> setScale(1f, -1f)
                ExifInterface.ORIENTATION_TRANSPOSE -> { setRotate(90f); postScale(-1f, 1f) }
                ExifInterface.ORIENTATION_ROTATE_90 -> setRotate(90f)
                ExifInterface.ORIENTATION_TRANSVERSE -> { setRotate(-90f); postScale(-1f, 1f) }
                ExifInterface.ORIENTATION_ROTATE_270 -> setRotate(270f)
            }
        }
        val bitmap = if (matrix.isIdentity) decoded else Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true).also { if (it !== decoded) decoded.recycle() }
        val name = "${UUID.randomUUID()}.jpg"
        val target = if (spot) spotFile(name) else photo(name)
        check(target.parentFile?.mkdirs() == true || target.parentFile?.isDirectory == true)
        val atomic = AtomicFile(target)
        val output = atomic.startWrite()
        try {
            check(bitmap.compress(Bitmap.CompressFormat.JPEG, 85, output))
            atomic.finishWrite(output)
        } catch (failure: Exception) {
            atomic.failWrite(output)
            throw failure
        } finally {
            bitmap.recycle()
        }
        return name
    }

    fun readShare(uri: Uri): String = context.contentResolver.openInputStream(uri)?.use {
        val bytes = it.readBounded(250_001)
        require(bytes.size <= 250_000) { "Choose a share file smaller than 250 KB." }
        bytes.toString(Charsets.UTF_8)
    } ?: error("Could not read the shared file.")

    private fun InputStream.readBounded(limit: Int): ByteArray {
        val result = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (result.size() < limit) {
            val count = read(buffer, 0, minOf(buffer.size, limit - result.size()))
            if (count < 0) break
            result.write(buffer, 0, count)
        }
        return result.toByteArray()
    }
}
