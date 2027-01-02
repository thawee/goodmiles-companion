package io.github.thawee.goodmiles.companion

import org.junit.Assert.*
import org.junit.Test

class PlacesModelsTest {
    private val place = PlacesProfile(
        id = "camp-1", name = "ลานแคมป์ริมเขา", region = "เชียงใหม่", latitude = 18.8, longitude = 98.9,
        facilities = listOf("Fresh water", "Van access"), access = "Under 6 m; paved approach",
        checkIn = "14:00–19:00", reservation = "Call ahead", contact = "Public camp phone",
        feeBaht = 350.0, rating = 4, publicNotes = "Quiet after 22:00", privateNotes = "Booking PIN 1234",
    )
    private val memory = PlacesMemory(
        id = "memory-1", tripId = "trip-2027", tripTitle = "Northern loop", date = "2027-01-02", title = "First sunrise",
        notes = "Coffee by the river", photos = listOf("abc-123.jpg"), stops = listOf("ลานแคมป์ริมเขา", "Home"),
    )

    @Test fun localNotebookRoundTripPreservesPrivateNotesAndTripHistory() {
        val book = PlacesNotebook(listOf(place), listOf(memory))
        assertEquals(book, PlacesNotebookCodec.decode(PlacesNotebookCodec.encode(book)))
    }

    @Test fun explicitShareExcludesPrivateNotesAndJournal() {
        val shared = PlacesNotebookCodec.share(listOf(place))
        assertFalse(shared.contains("Booking PIN"))
        assertFalse(shared.contains("Call ahead"))
        assertFalse(shared.contains("privateNotes"))
        assertFalse(shared.contains("memories"))
        val received = PlacesNotebookCodec.previewShare(shared).single()
        assertEquals(place.name, received.name)
        assertEquals(place.facilities, received.facilities)
        assertEquals("", received.privateNotes)
        assertNotEquals(place.id, received.id)
    }

    @Test fun passengerStopSharesExcludeAllFreeTextExceptNames() {
        val stop = TripStopModel(1, "Hill camp", note = "secret", url = "https://secret", arrival = "secret", campInfo = "secret",
            latitude = 18.5, longitude = 97.8, kind = "camp", feeBaht = 300.0)
        val text = PlacesNotebookCodec.shareStops(TripPlanModel(stops = listOf(stop)))
        assertFalse(text.contains("secret"))
        val received = PlacesNotebookCodec.previewShare(text).single()
        assertEquals(stop.name, received.name)
        assertEquals(stop.latitude, received.latitude)
        assertEquals(stop.feeBaht, received.feeBaht)
    }

    @Test fun maliciousPrivateFieldNeverEntersAnAcceptedShare() {
        val shared = PlacesNotebookCodec.share(listOf(place)).replace("\"publicNotes\":", "\"privateNotes\":\"secret\",\"publicNotes\":")
        assertEquals("", PlacesNotebookCodec.previewShare(shared).single().privateNotes)
    }

    @Test fun syncSummaryContainsVanDetailsButNoPrivateNotes() {
        val summary = place.summary()
        assertTrue(summary.contains("Fresh water"))
        assertTrue(summary.contains("14:00"))
        assertTrue(summary.contains("Call ahead"))
        assertFalse(summary.contains("1234"))
        assertTrue(place.copy(publicNotes = "a".repeat(4000)).summary().length <= 1200)
    }

    @Test fun suggestionMergeNeverOverwritesExistingProfileOrJournal() {
        val book = PlacesNotebook(listOf(place), listOf(memory))
        val incoming = PlacesNotebookCodec.previewShare(PlacesNotebookCodec.share(listOf(place.copy(privateNotes = "", rating = 1))))
        val merged = PlacesNotebookCodec.merge(book, incoming)
        assertEquals(book, merged)
        assertEquals("Booking PIN 1234", merged.places.single().privateNotes)
    }

    @Test fun newSuggestionCanBeAcceptedWithoutChangingOriginalNotebook() {
        val book = PlacesNotebook(listOf(place), listOf(memory))
        val other = place.copy(id = "water", name = "Water refill", kind = "water", latitude = 19.0)
        val incoming = PlacesNotebookCodec.previewShare(PlacesNotebookCodec.share(listOf(other)))
        val merged = PlacesNotebookCodec.merge(book, incoming)
        assertEquals(1, book.places.size)
        assertEquals(2, merged.places.size)
        assertEquals(book.memories, merged.memories)
    }

    @Test fun coordinatesMustBePairedFiniteAndWithinBounds() {
        for (bad in listOf(place.copy(longitude = null), place.copy(latitude = 91.0), place.copy(longitude = -181.0), place.copy(latitude = Double.NaN))) {
            rejects { bad.validate() }
        }
        place.copy(latitude = null, longitude = null).validate()
        place.copy(latitude = -90.0, longitude = 180.0).validate()
    }

    @Test fun feesRatingAndKindAreValidated() {
        for (bad in listOf(place.copy(feeBaht = -1.0), place.copy(feeBaht = Double.POSITIVE_INFINITY), place.copy(rating = 6), place.copy(kind = "script"))) {
            rejects { bad.validate() }
        }
        place.copy(feeBaht = 0.0, rating = 0).validate()
    }

    @Test fun journalRequiresRealDateAndSafeLocalPhotoNames() {
        for (bad in listOf(memory.copy(date = "2027-02-30"), memory.copy(photos = listOf("../outside.jpg")), memory.copy(photos = listOf("https://example.com/photo.jpg")), memory.copy(title = ""))) {
            rejects { bad.validate() }
        }
        memory.copy(date = "2028-02-29").validate()
    }

    @Test fun notebookRejectsDuplicateIdentifiersAndMissingLists() {
        rejects { PlacesNotebookCodec.encode(PlacesNotebook(listOf(place, place))) }
        rejects { PlacesNotebookCodec.encode(PlacesNotebook(memories = listOf(memory, memory))) }
        rejects { PlacesNotebookCodec.decode("""{"version":1,"places":[]}""") }
    }

    @Test fun previewRejectsOtherFormatsOversizedInputAndFractionalVersions() {
        rejects { PlacesNotebookCodec.previewShare("""{"format":"other","version":1,"places":[]}""") }
        rejects { PlacesNotebookCodec.previewShare("a".repeat(250001)) }
        rejects { PlacesNotebookCodec.previewShare(PlacesNotebookCodec.share(listOf(place)).replace("\"version\":1", "\"version\":1.5")) }
        rejects { PlacesNotebookCodec.previewShare("""{"format":"goodmiles-places","version":1,"places":[]}""") }
    }

    @Test fun malformedEntriesAreRejectedRatherThanSilentlyDiscarded() {
        val encoded = PlacesNotebookCodec.encode(PlacesNotebook(listOf(place)))
        rejects { PlacesNotebookCodec.decode(encoded.replace("\"rating\":4", "\"rating\":4.5")) }
        rejects { PlacesNotebookCodec.decode(encoded.replace("\"feeBaht\":350.0", "\"feeBaht\":\"free\"")) }
        rejects { PlacesNotebookCodec.decode(encoded.replace("\"facilities\":[\"Fresh water\",\"Van access\"]", "\"facilities\":[42]")) }
    }

    private fun rejects(block: () -> Unit) {
        try {
            block()
            fail("Expected validation to reject invalid input")
        } catch (_: IllegalArgumentException) {
            // Expected field validation error.
        } catch (_: IllegalStateException) {
            // Expected structural validation error.
        }
    }
}
