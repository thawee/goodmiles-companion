package io.github.thawee.goodmiles.companion

import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SpotDetailsTest {
    @get:Rule val folder = TemporaryFolder()
    private val id = "831db79f-89c9-4366-9b55-6c00a766035a"
    private val row = """{"id":"$id","name":"Lake","latitude":18.75,"longitude":98.95,"accuracyM":6,"capturedAtMs":1700000000000}"""
    private val payload = """{"version":1,"spots":[$row]}"""
    private val place = newSpot(18.75, 98.95).copy(
        privateNotes = "gate code",
        spot = SpotDetails("Parking", "Visited", true, "Ask first", "Uneven", 123456, 5.0, "private-url", listOf("a.jpg"), "b.m4a")
    )

    @Test fun durableAcrossRestartAndRecoversThePreviousCopy() {
        val file = File(folder.root, "notebook.json")
        val text = PlacesNotebookCodec.encode(PlacesNotebook(listOf(place)))
        assertTrue(notebookDocuments().write(file, text))
        assertEquals(place, PlacesNotebookCodec.decode(notebookDocuments().read(file)!!).places.single())
        assertTrue(notebookDocuments().write(file, PlacesNotebookCodec.encode(PlacesNotebook())))
        file.writeText("{")
        val documents = notebookDocuments()
        assertEquals(text, documents.read(file))
        assertTrue(documents.recoveries.value.single().usedPrevious)
        assertFalse(documents.write(file, "bad"))
    }

    @Test fun legacyAndSharedPlacesNeverInheritSpotDetails() {
        val legacy = PlacesNotebookCodec.encode(PlacesNotebook(listOf(place.copy(spot = SpotDetails()))))
        assertFalse(legacy.contains("\"spot\""))
        assertEquals(SpotDetails(), PlacesNotebookCodec.decode(legacy).places.single().spot)
        val shared = PlacesNotebookCodec.share(listOf(place))
        assertFalse(shared.contains("gate code") || shared.contains("private-url") || shared.contains("m4a") || shared.contains("Uneven"))
        val modified = shared.replace("\"name\":", "\"spot\":${SimpleJson.encode(place.spot.fields())},\"name\":")
        assertEquals(SpotDetails(), PlacesNotebookCodec.previewShare(modified).single().spot)
    }

    @Test fun invalidMediaIsRejected() {
        listOf(SpotDetails(photos = listOf("../a.jpg")), SpotDetails(voice = "../a.m4a"),
            SpotDetails(photos = List(7) { "p.jpg" })).forEach { assertTrue(runCatching { it.validate() }.isFailure) }
    }

    @Test fun requiresFreshAccuratePosition() {
        assertTrue(usableSpotFix(10_000, 100f, 18.75, 98.95))
        for (age in listOf(-1L, 10_001L)) assertFalse(usableSpotFix(age, 3f, 18.75, 98.95))
        for (accuracy in listOf(0f, Float.NaN, 101f)) assertFalse(usableSpotFix(1, accuracy, 18.75, 98.95))
        assertFalse(usableSpotFix(1, 5f, 0.0, 0.0))
    }

    @Test fun googleMapPinIsReusableWithoutATrip() {
        val stop = TripImports.parse("https://maps.google.com/?q=18.75%2C98.95%20(Camp)").single()
        val saved = stop.asSavedPlace(123)
        assertEquals(18.75, saved.latitude!!, 0.0)
        assertEquals("Want to visit", saved.spot.visit)
        assertEquals(setOf(0), duplicateStops(listOf(saved.toPin()), listOf(stop.copy(latitude = 18.75001))))
    }

    @Test fun cabinOnlyGetsFavouriteGpsPins() {
        val pins = favouritesPayload(listOf(place, newSpot(10.0, 12.0), place.copy(latitude = null, longitude = null)))
        val pin = (SimpleJson.parseObject(pins)["places"] as List<*>).single() as Map<*, *>
        assertEquals(setOf("id", "name", "latitude", "longitude"), pin.keys)
        assertEquals(place.name, pin["name"])
    }

    @Test fun invalidCabinBatchesAreRejected() {
        listOf(payload.replace(id, "123"), payload.replace(row, "$row,$row"), payload.replace("18.75", "91.0"),
            payload.replace("accuracyM\":6", "accuracyM\":101"),
            payload.replace("version\":1", "version\":2")).forEach { assertTrue(runCatching { cabinCaptures(it) }.isFailure) }
    }

    @Test fun onlyAcknowledgeAfterSavingAndKeepEditsOnRetry() = runBlocking {
        val batch = cabinCaptures(payload)
        var book = PlacesNotebook()
        importCabinSpots(batch, book, { false }, { fail("Failed write was acknowledged") })
        val acknowledgements = mutableListOf<String>()
        importCabinSpots(batch, book, { book = it; true }) {
            assertEquals("cabin-$id", book.places.single().id)
            acknowledgements.addAll(it)
        }
        book = book.copy(places = listOf(book.places.single().copy(name = "Renamed")))
        importCabinSpots(batch, book, { error("Retry overwrote edit") }) { acknowledgements.addAll(it) }
        assertEquals(listOf(id, id), acknowledgements)
        assertEquals("Renamed", book.places.single().name)
    }
}
