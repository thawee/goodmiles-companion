package io.github.thawee.goodmiles.companion

import java.io.File
import java.io.IOException
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LocalDocumentsTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun failedSavePreservesDiskAndRetainsLatestChangesForRetry() {
        val file = folder.newFile("records.json").apply { writeText("original unsynced records") }
        var full = true
        val documents = LocalDocuments { target, text ->
            if (full) throw IOException("Disk full")
            replaceAtomically(target, text)
        }
        assertFalse(documents.write(file, "new records"))
        assertFalse(documents.write(file, "newest records"))
        assertEquals("original unsynced records", file.readText())
        assertEquals("newest records", documents.read(file))
        assertEquals(listOf("records.json"), documents.failedFiles.value)
        full = false
        assertTrue(documents.retry())
        assertEquals("newest records", file.readText())
        assertTrue(documents.failedFiles.value.isEmpty())
    }

    @Test fun retryKeepsFailedDocumentsWhileSavingOtherDocuments() {
        val a = File(folder.root, "a.json")
        val b = File(folder.root, "b.json")
        var failing = setOf("a.json", "b.json")
        val documents = LocalDocuments { target, text ->
            if (target.name in failing) throw IOException("Unavailable")
            replaceAtomically(target, text)
        }
        documents.write(a, "A")
        documents.write(b, "B")
        failing = setOf("b.json")
        assertFalse(documents.retry())
        assertEquals("A", a.readText())
        assertEquals("B", documents.read(b))
        assertEquals(listOf("b.json"), documents.failedFiles.value)
    }

    @Test fun atomicReplacementWritesWholeUtf8DocumentAndCleansTemporaryFile() {
        val file = folder.newFile("diary.json").apply { writeText("old") }
        replaceAtomically(file, "คืนใหม่ 🚐")
        assertEquals("คืนใหม่ 🚐", file.readText())
        assertEquals(listOf("diary.json"), folder.root.list()!!.toList())
    }

    @Test fun failedAtomicMoveLeavesExistingDestinationIntact() {
        val destination = folder.newFolder("not-a-file")
        File(destination, "existing").writeText("keep")
        assertTrue(runCatching { replaceAtomically(destination, "new") }.isFailure)
        assertEquals("keep", File(destination, "existing").readText())
        assertEquals(listOf("not-a-file"), folder.root.list()!!.toList())
    }

    @Test fun damagedCurrentOpensPreviousGenerationAfterRestartAndPreservesSourceBeforeSaving() {
        val file = File(folder.root, "trip-queue.json")
        val documents = LocalDocuments(validate = ::validatePhoneDocument)
        assertTrue(documents.write(file, "[{\"name\":\"First stop\"}]"))
        assertTrue(documents.write(file, "[{\"name\":\"Second stop\"}]"))
        file.writeText("[{\"name\":")

        val reopened = LocalDocuments(validate = ::validatePhoneDocument)
        assertEquals("[{\"name\":\"First stop\"}]", reopened.read(file))
        assertEquals(listOf(DocumentRecovery(file.name, true)), reopened.recoveries.value)
        assertEquals("[{\"name\":", file.readText())
        assertTrue(reopened.write(file, "[]"))
        assertEquals("[{\"name\":", File(folder.root, "trip-queue.json.damaged").readText())
        assertEquals("[{\"name\":\"First stop\"}]", File(folder.root, "trip-queue.json.previous").readText())
    }

    @Test fun unreadableSourceAndMissingPreviousReturnNoDataAndReportDamage() {
        val file = folder.newFolder("phone-van-logbook.json")
        val documents = LocalDocuments(validate = ::validatePhoneDocument)
        assertNull(documents.read(file))
        assertEquals(listOf(DocumentRecovery(file.name, false)), documents.recoveries.value)
        assertFalse(documents.write(file, "{}"))
        assertTrue(file.isDirectory)
    }

    @Test fun invalidJsonCannotReplaceValidSavedData() {
        val file = folder.newFile("campsite-diary.json").apply { writeText("[]") }
        val documents = LocalDocuments(validate = ::validatePhoneDocument)
        assertFalse(documents.write(file, "[] trailing data"))
        assertFalse(documents.write(file, "{}"))
        assertEquals("[]", file.readText())
        assertEquals("[]", documents.read(file))
        assertFalse(documents.retry())
    }

    @Test fun failedGenerationRetentionCannotOverwriteTheCurrentDocument() {
        val file = folder.newFile("notes.json").apply { writeText("original") }
        val documents = LocalDocuments { target, text ->
            if (target.name.endsWith(".previous")) throw IOException("Backup unavailable")
            replaceAtomically(target, text)
        }
        assertFalse(documents.write(file, "edited"))
        assertEquals("original", file.readText())
        assertEquals("edited", documents.read(file))
    }

    @Test fun missingCurrentCanRecoverRetainedCopyAndNewDocumentIsNotAnError() {
        val file = File(folder.root, "packing-checklist.json")
        val documents = LocalDocuments(validate = ::validatePhoneDocument)
        assertNull(documents.read(file))
        assertTrue(documents.recoveries.value.isEmpty())
        File(folder.root, "packing-checklist.json.previous").writeText("{\"items\":[\"Water\"]}")
        assertEquals("{\"items\":[\"Water\"]}", documents.read(file))
        assertEquals(listOf(DocumentRecovery(file.name, true)), documents.recoveries.value)
    }

    @Test fun repeatedDamageKeepsBothOriginalDamagedGenerations() {
        val file = folder.newFile("trip-plan.json").apply { writeText("first broken") }
        val documents = LocalDocuments(validate = ::validatePhoneDocument)
        assertTrue(documents.write(file, "{}"))
        file.writeText("second broken")
        assertTrue(documents.write(file, "{}"))
        val retained = folder.root.listFiles()!!.filter { it.name.endsWith(".damaged") }.map { it.readText() }
        assertEquals(setOf("first broken", "second broken"), retained.toSet())
    }
}
