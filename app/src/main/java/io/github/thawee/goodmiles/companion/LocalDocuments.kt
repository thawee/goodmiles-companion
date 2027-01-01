package io.github.thawee.goodmiles.companion

import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class DocumentRecovery(val name: String, val usedPrevious: Boolean)

/** Keeps the previous valid generation and never replaces a damaged source without preserving it. */
internal class LocalDocuments(
    private val validate: (File, String) -> Boolean = { _, _ -> true },
    private val replace: (File, String) -> Unit = ::replaceAtomically,
) {
    private val pending = linkedMapOf<File, String>()
    private val _failedFiles = MutableStateFlow<List<String>>(emptyList())
    val failedFiles = _failedFiles.asStateFlow()
    private val _recoveries = MutableStateFlow<List<DocumentRecovery>>(emptyList())
    val recoveries = _recoveries.asStateFlow()

    @Synchronized
    fun write(file: File, text: String): Boolean {
        pending[file] = text
        return try {
            require(validate(file, text)) { "Invalid document" }
            if (file.exists()) {
                val original = file.readText()
                if (validate(file, original)) {
                    if (original != text) replace(previous(file), original)
                } else {
                    preserveDamage(file)
                }
            }
            replace(file, text)
            pending.remove(file)
            publishFailures()
            true
        } catch (_: Exception) {
            publishFailures()
            false
        }
    }

    @Synchronized
    fun read(file: File): String? {
        pending[file]?.takeIf { validate(file, it) }?.let { return it }
        val prior = previous(file)
        if (!file.exists() && !prior.exists()) return null
        readValid(file)?.let { return it }
        val recovered = readValid(prior, file)
        val issue = DocumentRecovery(file.name, recovered != null)
        _recoveries.value = _recoveries.value.filterNot { it.name == file.name } + issue
        return recovered
    }

    @Synchronized
    fun retry(): Boolean {
        pending.toMap().forEach { (file, text) -> write(file, text) }
        return pending.isEmpty()
    }

    private fun publishFailures() { _failedFiles.value = pending.keys.map { it.name } }

    private fun previous(file: File) = File(file.parentFile, "${file.name}.previous")

    private fun readValid(file: File, document: File = file): String? = runCatching {
        file.readText().takeIf { validate(document, it) }
    }.getOrNull()

    private fun preserveDamage(file: File) {
        val retained = File(file.parentFile, "${file.name}.damaged")
        if (retained.exists() && retained.readBytes().contentEquals(file.readBytes())) return
        val target = if (!retained.exists()) retained else File.createTempFile("${file.name}.", ".damaged", file.parentFile)
        FileOutputStream(target).use { output ->
            file.inputStream().use { it.copyTo(output) }
            output.fd.sync()
        }
    }
}

/** Match the expected root shape before forgiving model decoders can turn damage into empty data. */
internal fun validatePhoneDocument(file: File, text: String): Boolean = runCatching {
    when (file.name) {
        "trip-queue.json", "ble-devices.json", "campsite-diary.json" -> SimpleJson.parseArray(text)
        else -> SimpleJson.parseObject(text)
    }
    true
}.getOrDefault(false)

internal fun replaceAtomically(file: File, text: String) {
    val temporary = File.createTempFile(".${file.name}.", ".tmp", file.parentFile)
    try {
        FileOutputStream(temporary).use { stream ->
            stream.write(text.toByteArray(Charsets.UTF_8))
            stream.fd.sync()
        }
        Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    } finally {
        temporary.delete()
    }
}
