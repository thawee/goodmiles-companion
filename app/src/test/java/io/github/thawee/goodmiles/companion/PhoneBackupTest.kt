package io.github.thawee.goodmiles.companion

import java.io.File
import java.io.IOException
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PhoneBackupTest {
    @get:Rule val folder = TemporaryFolder()
    private val backup = PhoneBackup(
        mapOf("trip-queue.json" to """[{"id":55,"name":"เชียงใหม่"}]""", "packing-checklist.json" to """{"items":["lamp"]}"""),
        mapOf("ble_watch_enabled" to false, "daily_water_litres" to "14", "diesel_price_thb" to 32.5),
    )

    @Test fun portableBackupRoundTripPreservesUnicodeAndSettings() {
        assertEquals(backup, PhoneBackup.read(backup.encode().inputStream()))
    }

    @Test fun invalidDocumentOrSettingCannotReachDisk() {
        for ((key, value) in listOf("../trip-queue.json" to "[]", "trip-queue.json" to "[1]",
            "trip-plan.json" to "{}", "phone-van-logbook.json" to "[]",
            "phone-van-logbook.json" to """{"fillUps":[{"id":"bad"}]}""", "last-cabin-status.json" to "{}")) {
            assertThrows(IllegalArgumentException::class.java) { PhoneBackup(mapOf(key to value), emptyMap()) }
        }
        for ((key, value) in listOf("cabin_url" to "secret", "night_watch_on" to true, "diesel_price_thb" to "33")) {
            assertThrows(IllegalArgumentException::class.java) { PhoneBackup(emptyMap(), mapOf(key to value)) }
        }
    }

    @Test fun corruptedDeepOrOversizedInputIsRejected() {
        val changed = String(backup.encode()).replace("lamp", "tarp")
        assertThrows(IllegalArgumentException::class.java) { PhoneBackup.read(changed.byteInputStream()) }
        assertThrows(IllegalArgumentException::class.java) { PhoneBackup.read(ByteArray(8388609).inputStream()) }
        assertThrows(IllegalArgumentException::class.java) { SimpleJson.parseArray("[".repeat(200) + "]".repeat(200)) }
    }

    @Test fun partialImportDoesNotPublishDocumentsAndCanRetry() {
        val dir = folder.newFolder()
        assertThrows(IOException::class.java) { backup.install(dir) { throw IOException("No space") } }
        assertTrue(dir.listFiles()!!.isEmpty())
        backup.install(dir) { assertEquals(backup.settings, it) }
        backup.files.forEach { (name, raw) -> assertEquals(raw, File(dir, "${PhoneBackup.restored}/$name").readText()) }
        assertThrows(IllegalStateException::class.java) { backup.install(dir) {} }
    }

    @Test fun existingFilesAreNeverReplaced() {
        val dir = folder.newFolder()
        val existing = File(dir, "trip-queue.json").apply { writeText("existing") }
        assertThrows(IllegalStateException::class.java) { backup.install(dir) {} }
        assertEquals("existing", existing.readText())
    }
}
