package io.github.thawee.goodmiles.companion

import java.time.LocalDate
import java.util.UUID

data class PlacesProfile(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val region: String = "",
    val kind: String = "camp",
    val latitude: Double? = null,
    val longitude: Double? = null,
    val facilities: List<String> = emptyList(),
    val access: String = "",
    val checkIn: String = "",
    val reservation: String = "",
    val contact: String = "",
    val feeBaht: Double? = null,
    val rating: Int = 0,
    val publicNotes: String = "",
    val privateNotes: String = "",
    val spot: SpotDetails = SpotDetails(),
) {
    fun validate() {
        spot.validate()
        require(id.isNotBlank() && id.length <= 100)
        require(name.isNotBlank() && name.length <= 160) { "Enter a place name (up to 160 characters)." }
        require(kind in PlacesKinds) { "Choose a valid place type." }
        require((latitude == null) == (longitude == null)) { "Enter both latitude and longitude, or leave both empty." }
        require(latitude == null || latitude.isFinite() && latitude in -90.0..90.0) { "Latitude must be between −90 and 90." }
        require(longitude == null || longitude.isFinite() && longitude in -180.0..180.0) { "Longitude must be between −180 and 180." }
        require(feeBaht == null || feeBaht.isFinite() && feeBaht in 0.0..10_000_000.0) { "Enter a valid fee in baht." }
        require(rating in 0..5) { "Rating must be 0 to 5; 0 means unrated." }
        require(facilities.size <= 30 && facilities.all { it.length <= 80 })
        require(listOf(region, access, checkIn, reservation, contact, publicNotes, privateNotes).all { it.length <= 4000 }) { "Keep each note under 4,000 characters." }
    }

    fun summary(): String = listOf(
        facilities.joinToString(", "), access,
        checkIn.takeIf { it.isNotBlank() }?.let { "Check-in: $it" }.orEmpty(),
        reservation.takeIf { it.isNotBlank() }?.let { "Booking: $it" }.orEmpty(),
        publicNotes,
    ).filter { it.isNotBlank() }.joinToString(" · ").take(1200)
}

val PlacesKinds = listOf("camp", "fuel", "food", "water", "place")
val PlacesFacilities = listOf("Van access", "Electric hookup", "Fresh water", "Toilet", "Shower", "Grey water", "Pets welcome", "Shade")

data class PlacesMemory(
    val id: String = UUID.randomUUID().toString(),
    val tripId: String,
    val tripTitle: String,
    val date: String = LocalDate.now().toString(),
    val title: String,
    val notes: String = "",
    val photos: List<String> = emptyList(),
    val stops: List<String> = emptyList(),
) {
    fun validate() {
        require(id.isNotBlank() && id.length <= 100 && tripId.isNotBlank() && tripId.length <= 250)
        require(title.isNotBlank() && title.length <= 160) { "Add a title (up to 160 characters)." }
        require(tripTitle.length <= 250 && notes.length <= 20000) { "Keep notes under 20,000 characters." }
        require(date.length == 10 && runCatching { LocalDate.parse(date) }.isSuccess) { "Use a valid date, YYYY-MM-DD." }
        require(photos.size <= 12 && photos.all { it.matches(Regex("[A-Za-z0-9-]+\\.jpg")) })
        require(stops.size <= 500 && stops.all { it.length <= 250 })
    }
}

data class PlacesNotebook(val places: List<PlacesProfile> = emptyList(), val memories: List<PlacesMemory> = emptyList())

object PlacesNotebookCodec {
    private fun profileMap(p: PlacesProfile, includePrivate: Boolean) = buildMap<String, Any?> {
        put("id", p.id); put("name", p.name); put("region", p.region); put("kind", p.kind)
        put("latitude", p.latitude); put("longitude", p.longitude); put("facilities", p.facilities)
        put("access", p.access); put("checkIn", p.checkIn)
        if (includePrivate) put("reservation", p.reservation)
        put("contact", p.contact); put("feeBaht", p.feeBaht); put("rating", p.rating)
        put("publicNotes", p.publicNotes)
        if (includePrivate) {
            put("privateNotes", p.privateNotes)
            if (p.spot != SpotDetails()) put("spot", p.spot.fields())
        }
    }

    fun encode(book: PlacesNotebook): String {
        validate(book)
        return SimpleJson.encode(mapOf("version" to 1, "places" to book.places.map { profileMap(it, true) }, "memories" to book.memories.map {
            mapOf("id" to it.id, "tripId" to it.tripId, "tripTitle" to it.tripTitle, "date" to it.date,
                "title" to it.title, "notes" to it.notes, "photos" to it.photos, "stops" to it.stops)
        })).also { require(it.length <= 4_000_000) { "Notebook capacity reached. Export a backup before removing older entries." } }
    }

    fun decode(text: String): PlacesNotebook {
        require(text.length <= 4_000_000) { "Notebook is too large." }
        val root = SimpleJson.parseObject(text)
        require(root["version"] == 1L || root["version"] == 1.0 || root["version"] == 1) { "Unsupported notebook version." }
        val places = rows(root, "places", 2000).map { profile(it) }
        val memories = rows(root, "memories", 5000).map {
            PlacesMemory(required(it, "id"), required(it, "tripId"), required(it, "tripTitle"), required(it, "date"),
                required(it, "title"), text(it, "notes"), strings(it, "photos"), strings(it, "stops")).also { m -> m.validate() }
        }
        return PlacesNotebook(places, memories).also(::validate)
    }

    // Skip free text from itinerary stops. It can contain gate codes and contact details.
    fun shareStops(plan: TripPlanModel): String = share(plan.stops.map { stop ->
        PlacesProfile(name = stop.name, kind = stop.kind ?: "place",
            latitude = stop.latitude, longitude = stop.longitude, feeBaht = stop.feeBaht)
    })

    /** Explicit collaboration format: private notes and all journal content are excluded. */
    fun share(places: List<PlacesProfile>): String {
        require(places.isNotEmpty() && places.size <= 100)
        places.forEach { it.validate() }
        return SimpleJson.encode(mapOf("format" to "goodmiles-places", "version" to 1, "places" to places.map { profileMap(it, false) }))
            .also { require(it.toByteArray(Charsets.UTF_8).size <= 250_000) { "Share fewer places at a time (250 KB maximum)." } }
    }

    fun previewShare(text: String): List<PlacesProfile> {
        require(text.length <= 250_000) { "Shared text is too large (250 KB maximum)." }
        val root = SimpleJson.parseObject(text)
        require(root["format"] == "goodmiles-places" && (root["version"] as? Number)?.toDouble() == 1.0) { "Choose a Goodmiles places share file." }
        return rows(root, "places", 100).map { profile(it - "spot").copy(id = UUID.randomUUID().toString(), privateNotes = "", reservation = "") }
            .also { require(it.isNotEmpty()) { "This share has no places." } }
    }

    fun merge(book: PlacesNotebook, incoming: List<PlacesProfile>): PlacesNotebook {
        val result = book.places.toMutableList()
        incoming.forEach { p -> if (result.none { it.name.equals(p.name, true) && it.latitude == p.latitude && it.longitude == p.longitude }) result.add(p) }
        return book.copy(places = result).also(::validate)
    }

    private fun validate(book: PlacesNotebook) {
        require(book.places.size <= 2000 && book.memories.size <= 5000) { "Notebook capacity reached." }
        require(book.places.map { it.id }.distinct().size == book.places.size)
        require(book.memories.map { it.id }.distinct().size == book.memories.size)
        book.places.forEach { it.validate() }; book.memories.forEach { it.validate() }
    }

    @Suppress("UNCHECKED_CAST")
    private fun rows(map: Map<String, Any?>, key: String, max: Int): List<Map<String, Any?>> {
        val list = map[key] as? List<*> ?: error("Missing $key list.")
        require(list.size <= max)
        return list.map { it as? Map<String, Any?> ?: error("Invalid $key entry.") }
    }
    private fun text(m: Map<String, Any?>, key: String): String = if (key !in m) "" else m[key] as? String ?: error("Invalid $key.")
    private fun required(m: Map<String, Any?>, key: String) = (m[key] as? String) ?: error("Missing $key.")
    private fun strings(m: Map<String, Any?>, key: String): List<String> =
        (m[key] as? List<*> ?: error("Missing $key list.")).map { it as? String ?: error("Invalid $key entry.") }
    private fun number(m: Map<String, Any?>, key: String): Double? = m[key]?.let { (it as? Number)?.toDouble() ?: error("Invalid $key.") }
    private fun profile(m: Map<String, Any?>): PlacesProfile = PlacesProfile(
        spot = SpotDetails.read(m["spot"]),
        id = required(m, "id"), name = required(m, "name"), region = text(m, "region"), kind = required(m, "kind"),
        latitude = number(m, "latitude"), longitude = number(m, "longitude"), facilities = strings(m, "facilities"),
        access = text(m, "access"), checkIn = text(m, "checkIn"), reservation = text(m, "reservation"),
        contact = text(m, "contact"), feeBaht = number(m, "feeBaht"), rating = number(m, "rating")?.let {
            require(it.isFinite() && it % 1.0 == 0.0); it.toInt()
        } ?: 0, publicNotes = text(m, "publicNotes"), privateNotes = text(m, "privateNotes"),
    ).also { it.validate() }
}
