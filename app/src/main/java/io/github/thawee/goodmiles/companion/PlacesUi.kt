package io.github.thawee.goodmiles.companion

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class PlacesController(val store: PlacesStore, private val scope: CoroutineScope) {
    var editor by mutableStateOf<PlacesProfile?>(null)
    var book by mutableStateOf(PlacesNotebook())
    var ready by mutableStateOf(false)
    var busy by mutableStateOf(false)
    var message by mutableStateOf<String?>(null)

    fun load() = scope.launch {
        busy = true
        runCatching { withContext(Dispatchers.IO) { store.read() } }
            .onSuccess { book = it; ready = true; message = store.recoveryMessage }
            .onFailure { message = it.message ?: "Could not load the notebook." }
        busy = false
    }

    fun save(next: PlacesNotebook, failed: (String) -> Unit = {}, complete: () -> Unit = {}) {
        if (!ready || busy) return
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            if (persist(next)) complete() else failed(message.orEmpty())
        }
    }

    suspend fun persist(next: PlacesNotebook): Boolean {
        if (!ready || busy) return false
        busy = true
        return try {
            withContext(NonCancellable) {
                withContext(Dispatchers.IO) { store.write(next) }
                book = next
                message = "Saved on this phone."
            }
            true
        } catch (e: Exception) {
            message = e.message ?: "Could not save. Try again."
            false
        } finally {
            busy = false
        }
    }
}

@Composable
internal fun rememberPlacesController(): PlacesController {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val controller = remember(context) { PlacesController(PlacesStore(context), scope) }
    LaunchedEffect(controller) { controller.load() }
    return controller
}

@Composable
private fun PlacesNotice(controller: PlacesController) {
    if (controller.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    controller.message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    if (!controller.ready && !controller.busy) {
        OutlinedButton(onClick = { controller.load() }) { Text("Retry notebook") }
    }
}

@Composable
private fun PlacesCard(content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PlacesExplore(
    plan: TripPlanModel,
    onUpdate: (TripPlanModel, String) -> Unit,
    sharedPlaces: String?,
    onConsumePlaces: () -> Unit,
    controller: PlacesController,
    sharing: SpotSharing,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf("all") }
    var facility by remember { mutableStateOf("") }
    var map by remember { mutableStateOf(false) }
    var filters by remember { mutableStateOf(false) }
    var tools by remember { mutableStateOf(false) }
    var visit by remember { mutableStateOf("") }
    var type by remember { mutableStateOf("") }
    var favourites by remember { mutableStateOf(false) }
    fun resetFilters() {
        query = ""; filter = "all"; facility = ""; visit = ""; type = ""; favourites = false
    }
    if (map) TripAtlas(emptyList(), { map = false }, {}, savedPlaces = controller.book.places,
        onSelectPlace = { map = false; controller.editor = it },
        onSavePin = { lat, lon -> map = false; controller.editor = newSpot(lat, lon) }, placesOnly = true)
    var delete by remember { mutableStateOf<PlacesProfile?>(null) }
    var importOpen by remember { mutableStateOf(false) }
    var importText by remember { mutableStateOf("") }
    var preview by remember { mutableStateOf<List<PlacesProfile>?>(null) }
    var importError by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(sharedPlaces) {
        if (sharedPlaces != null) {
            importOpen = true
            preview = null
            importText = ""
            runCatching { withContext(Dispatchers.Default) { PlacesNotebookCodec.previewShare(sharedPlaces) } }
                .onSuccess { preview = it; importError = null }
                .onFailure { importError = it.message ?: "Could not open shared places." }
            onConsumePlaces()
        }
    }
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            runCatching { withContext(Dispatchers.IO) { PlacesNotebookCodec.previewShare(controller.store.readShare(uri)) } }
                .onSuccess { preview = it; importError = null }
                .onFailure { importError = it.message ?: "Could not open the share." }
        }
    }
    PlacesCard {
        Text("Your places", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Text("Save a GPS pin now. Add details or plan a visit later.", style = MaterialTheme.typography.bodyMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SaveSpotButton(controller, ::resetFilters)
            OutlinedButton({ map = true }, enabled = controller.ready) { Text("Places map") }
            TextButton({ controller.editor = PlacesProfile(name = "") }, enabled = controller.ready && !controller.busy) { Text("Save a place") }
        }
        PlacesNotice(controller)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(favourites, { favourites = !favourites }, label = { Text("★ Favourites") })
            FilterChip(filters, { filters = !filters }, label = { Text("Filters") })
            TextButton({ tools = !tools }) { Text("Share & sync") }
        }
        if (tools) {
            if (sharing.peer.isEmpty()) Text("Enable trip sync with your paired Cabin to receive saved spots.")
            else {
                Text("Cabin captures arrive automatically. Share GPS favourites with this Cabin? Only names and pins are sent.")
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Switch(checked = sharing.enabled, onCheckedChange = sharing::toggle)
                    Text("  Share favourites with Cabin")
                }
                if (sharing.message.isNotBlank()) Text(sharing.message, style = MaterialTheme.typography.bodySmall)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(onClick = { importOpen = true }, enabled = controller.ready && !controller.busy) { Text("Import suggestions") }
                OutlinedButton(onClick = {
                    runCatching {
                        placesShare(context, PlacesNotebookCodec.shareStops(plan))
                    }.onFailure { controller.message = it.message ?: "Sharing is unavailable." }
                }, enabled = plan.stops.isNotEmpty() && plan.stops.size <= 100) { Text("Share trip stops") }
            }
            Text("Trip sharing includes names, types, GPS and fees. Sharing an individual place also includes its public details.", style = MaterialTheme.typography.bodySmall)
        }
        if (filters) {
            PlannerChips(visitStates, visit) { visit = if (visit == it) "" else it }
            PlannerChips(spotTypes, type) { type = if (type == it) "" else it }
            OutlinedTextField(query, { query = it }, label = { Text("Search name, area or facilities") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                (listOf("all") + PlacesKinds).forEach { kind -> FilterChip(selected = filter == kind, onClick = { filter = kind }, label = { Text(placesKindLabel(kind)) }) }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("Van access", "Electric hookup", "Fresh water", "Pets welcome").forEach { item ->
                    FilterChip(selected = facility == item, onClick = { facility = if (facility == item) "" else item }, label = { Text(item) })
                }
            }
        }
        val applied = listOf(visit, type, query, facility, filter.takeUnless { it == "all" }.orEmpty()).filter { it.isNotBlank() }
        if (applied.isNotEmpty()) TextButton(::resetFilters) { Text("Clear · ${applied.joinToString(" · ")}") }
        val results = controller.book.places.filter {
            (!favourites || it.spot.favourite) && (visit.isEmpty() || visit == it.spot.visit) &&
                (type.isEmpty() || type == it.spot.type) && (filter == "all" || it.kind == filter) && (facility.isEmpty() || facility in it.facilities) &&
                (query.isBlank() || listOf(it.name, it.region, it.publicNotes, it.facilities.joinToString()).any { value -> value.contains(query.trim(), true) })
        }.sortedWith(compareByDescending<PlacesProfile> { it.spot.savedAtMs }.thenBy { it.name.lowercase() })
        Text("${results.size} saved ${if (results.size == 1) "place" else "places"}", style = MaterialTheme.typography.labelLarge)
        if (results.isEmpty()) Text(if (controller.book.places.isEmpty()) "Your next favourite overnight stop starts here. Save a place with GPS, van facilities and booking details." else "No matching places. Try another filter.")
        var shown by remember(results) { mutableIntStateOf(60) }
        results.take(shown).forEach { place ->
            HorizontalDivider()
            Text((if (place.spot.favourite) "★ " else "") + place.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            with(place.spot) {
                val tags = listOf(this.type, this.visit, if (this.type.isNotEmpty() || overnight != "Unknown") "Overnight · $overnight" else "",
                    if (photos.isNotEmpty()) countLabel(photos.size, "photo") else "", if (voice.isNotEmpty()) "Voice note" else "").filter { it.isNotEmpty() }
                if (tags.isNotEmpty()) Text(tags.joinToString(" · "), color = MaterialTheme.colorScheme.primary)
                if (place.id.startsWith("cabin-") && savedAtMs > 0) {
                    Text("From Cabin · ${spotTime(savedAtMs)}", style = MaterialTheme.typography.bodySmall)
                }
                if (conditions.isNotBlank()) Text(conditions)
                if (sourceUrl.isNotEmpty() && place.latitude == null) Text(sourceUrl, maxLines = 3)
            }
            Text(listOf(placesKindLabel(place.kind), place.region, place.feeBaht?.let { "฿${placesFee(it)} / night or stop" }.orEmpty(), if (place.rating > 0) "${"★".repeat(place.rating)} ${place.rating}/5" else "Unrated").filter { it.isNotBlank() }.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
            if (place.latitude != null) Text("GPS ${place.latitude}, ${place.longitude}", style = MaterialTheme.typography.bodySmall)
            if (place.summary().isNotEmpty()) Text(place.summary(), style = MaterialTheme.typography.bodyMedium)
            if (place.contact.isNotBlank()) Text("Contact: ${place.contact}", style = MaterialTheme.typography.bodySmall)
            if (place.privateNotes.isNotBlank()) Text("Private: ${place.privateNotes}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Button(onClick = {
                    val added = plan.addStop(name = place.name, explicitLat = place.latitude, explicitLon = place.longitude, coordsOrUrl = place.spot.sourceUrl.ifEmpty { null })
                    val newId = added.stops.last().id
                    onUpdate(added.copy(stops = added.stops.map { if (it.id == newId) it.copy(kind = place.kind, campInfo = place.summary().ifBlank { null }, arrival = place.checkIn.ifBlank { null }, feeBaht = place.feeBaht) else it }), "Added ${place.name} to trip")
                    controller.message = "${place.name} added to ${plan.title}."
                }) { Text("Add to trip") }
                TextButton(onClick = { controller.editor = place }, enabled = !controller.busy) { Text("Edit") }
                TextButton(onClick = { runCatching { placesShare(context, PlacesNotebookCodec.share(listOf(place))) }.onFailure { controller.message = "No sharing app is available." } }) { Text("Share") }
                TextButton(onClick = { delete = place }, enabled = !controller.busy) { Text("Remove") }
            }
        }
        if (results.size > shown) TextButton({ shown += 60 }) { Text("Show more places") }
    }
    delete?.let { place -> AlertDialog(onDismissRequest = { delete = null }, title = { Text("Remove ${place.name}?") },
        text = { Text("This removes the saved profile. Existing itinerary stops stay in your trip.") },
        confirmButton = { TextButton(onClick = { controller.save(controller.book.copy(places = controller.book.places.filterNot { it.id == place.id })) { delete = null } }, enabled = !controller.busy) { Text("Remove place") } },
        dismissButton = { TextButton(onClick = { delete = null }) { Text("Keep") } }) }
    if (importOpen) AlertDialog(onDismissRequest = { if (!controller.busy) importOpen = false }, title = { Text(if (preview == null) "Passenger suggestions" else "Review shared places") },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Import adds new profiles to your library after you accept. Your itinerary and existing profiles are preserved.")
            if (preview == null) {
                OutlinedTextField(importText, { importText = it; importError = null }, label = { Text("Paste Goodmiles share text") }, modifier = Modifier.fillMaxWidth(), minLines = 3, maxLines = 6)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextButton(onClick = { runCatching {
                        val clip = (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).primaryClip
                        importText = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty().take(250001)
                    }.onFailure { importError = "Clipboard is unavailable. Paste text into the field." } }) { Text("Paste clipboard") }
                    TextButton(onClick = { runCatching { filePicker.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) }.onFailure { importError = "This device has no file picker. Paste shared text instead." } }) { Text("Open file") }
                }
            } else preview.orEmpty().forEach { place ->
                Text(place.name, fontWeight = FontWeight.Bold)
                Text(listOf(place.region, placesKindLabel(place.kind), place.latitude?.let { "GPS $it, ${place.longitude}" }.orEmpty(), place.summary(), place.contact, place.feeBaht?.let { "฿${placesFee(it)}" }.orEmpty()).filter { it.isNotBlank() }.joinToString("\n"))
            }
            importError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            controller.message?.takeIf { controller.busy.not() }?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        } },
        confirmButton = { TextButton(enabled = !controller.busy && controller.ready, onClick = {
            val incoming = preview
            if (incoming == null) runCatching { PlacesNotebookCodec.previewShare(importText) }.onSuccess { preview = it; importError = null }.onFailure { importError = it.message ?: "Invalid shared places." }
            else runCatching { PlacesNotebookCodec.merge(controller.book, incoming) }.onSuccess { merged ->
                controller.save(merged) { importOpen = false; preview = null; importText = "" }
            }.onFailure { importError = it.message ?: "Could not import places." }
        }) { Text(if (preview == null) "Preview" else "Accept ${countLabel(preview.orEmpty().size, "suggestion")}") } },
        dismissButton = { TextButton(onClick = { importOpen = false; preview = null }) { Text("Cancel") } })
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PlaceEditorDialog(controller: PlacesController, onSaved: () -> Unit) {
    controller.editor?.let { initial ->
        key(initial.id) {
            var spot by remember { mutableStateOf(initial.spot) }
            PlacesEditor(initial, controller, spot, { spot = it }, { controller.editor = null }) { edited ->
                val others = controller.book.places.filterNot { it.id == edited.id }
                controller.save(controller.book.copy(places = listOf(edited) + others)) {
                    controller.editor = null
                    onSaved()
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlacesEditor(initial: PlacesProfile, controller: PlacesController, spot: SpotDetails, update: (SpotDetails) -> Unit,
    dismiss: () -> Unit, save: (PlacesProfile) -> Unit) {
    var mediaBusy by remember { mutableStateOf(false) }
    val busy = controller.busy || mediaBusy || !controller.ready
    val notice = controller.message
    var name by remember(initial.id) { mutableStateOf(initial.name) }
    var region by remember(initial.id) { mutableStateOf(initial.region) }
    var kind by remember(initial.id) { mutableStateOf(initial.kind) }
    var lat by remember(initial.id) { mutableStateOf(initial.latitude?.toString().orEmpty()) }
    var lon by remember(initial.id) { mutableStateOf(initial.longitude?.toString().orEmpty()) }
    var facilities by remember(initial.id) { mutableStateOf(initial.facilities) }
    var access by remember(initial.id) { mutableStateOf(initial.access) }
    var checkIn by remember(initial.id) { mutableStateOf(initial.checkIn) }
    var reservation by remember(initial.id) { mutableStateOf(initial.reservation) }
    var contact by remember(initial.id) { mutableStateOf(initial.contact) }
    var fee by remember(initial.id) { mutableStateOf(initial.feeBaht?.toString().orEmpty()) }
    var rating by remember(initial.id) { mutableIntStateOf(initial.rating) }
    var publicNotes by remember(initial.id) { mutableStateOf(initial.publicNotes) }
    var privateNotes by remember(initial.id) { mutableStateOf(initial.privateNotes) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(onDismissRequest = { if (!busy) dismiss() }, title = { Text(if (initial.name.isBlank()) "Save a place" else "Edit place") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PlacesField(name, { name = it }, "Place name")
            if (spot.savedAtMs > 0) Text(spotTime(spot.savedAtMs) + (spot.accuracyM?.let { " · GPS ±${it.toInt()} m" } ?: ""))
            FilterChip(spot.favourite, { update(spot.copy(favourite = !spot.favourite)) }, label = { Text("★ Favourite") })
            PlannerChips(visitStates, spot.visit) { update(spot.copy(visit = if (it == spot.visit) "" else it)) }
            Text("Campervan spot", fontWeight = FontWeight.Bold)
            PlannerChips(spotTypes, spot.type) {
                val type = if (spot.type == it) "" else it
                if (type.isNotEmpty()) kind = if (type == "Wild camping" || type == "Campsite") "camp" else "place"
                update(spot.copy(type = type))
            }
            if (kind == "camp" || kind == "place" || spot.overnight != "Unknown" || spot.conditions.isNotEmpty()) {
                Text("Overnight permission")
                PlannerChips(overnightStates, spot.overnight) { update(spot.copy(overnight = it)) }
                PlacesField(spot.conditions, { update(spot.copy(conditions = it)) }, "Safety, noise, shade & level ground", false)
            }
            SpotMedia(controller.store, spot, update, { mediaBusy = it }, controller.busy)
            if (spot.sourceUrl.isNotBlank()) PlacesField(spot.sourceUrl, { update(spot.copy(sourceUrl = it)) }, "Original map link")
            PlacesField(region, { region = it }, "Area / province")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) { PlacesKinds.forEach { item -> FilterChip(kind == item, {
                if (kind != item) update(spot.copy(type = ""))
                kind = item
            }, label = { Text(placesKindLabel(item)) }) } }
            PlacesField(lat, { lat = it }, "Latitude (optional)")
            PlacesField(lon, { lon = it }, "Longitude (optional)")
            Text("Van facilities", fontWeight = FontWeight.Bold)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) { PlacesFacilities.forEach { item ->
                FilterChip(item in facilities, { facilities = if (item in facilities) facilities - item else facilities + item }, label = { Text(item) })
            } }
            PlacesField(access, { access = it }, "Van size, road access & ground")
            PlacesField(checkIn, { checkIn = it }, "Check-in / quiet hours")
            PlacesField(reservation, { reservation = it }, "Reservation / booking instructions")
            PlacesField(contact, { contact = it }, "Public phone / website")
            PlacesField(fee, { fee = it }, "Fee ฿ per night or stop (optional)")
            Text("Your rating", fontWeight = FontWeight.Bold)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) { (0..5).forEach { value -> FilterChip(rating == value, { rating = value }, label = { Text(if (value == 0) "Unrated" else "$value ★") }) } }
            PlacesField(publicNotes, { publicNotes = it }, "Public tips (included when sharing)", singleLine = false)
            PlacesField(privateNotes, { privateNotes = it }, "Private notes (phone only)", singleLine = false)
            Text("Private notes stay on your phone. Booking instructions go to paired Cabin when you add the place to your active trip.", style = MaterialTheme.typography.bodySmall)
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            notice?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
    }, confirmButton = { TextButton(enabled = !busy, onClick = {
        runCatching {
            fun optionalNumber(value: String): Double? = if (value.isBlank()) null else value.trim().toDoubleOrNull() ?: error("Enter numbers for GPS and fee.")
            val latitude = optionalNumber(lat)
            val longitude = optionalNumber(lon)
            val details = spot.copy(savedAtMs = spot.savedAtMs.takeIf { it > 0 } ?: System.currentTimeMillis(),
                accuracyM = spot.accuracyM.takeIf { latitude == initial.latitude && longitude == initial.longitude })
            initial.copy(spot = details, name = name.trim(), region = region.trim(), kind = kind, latitude = latitude, longitude = longitude,
                facilities = facilities, access = access.trim(), checkIn = checkIn.trim(), reservation = reservation.trim(), contact = contact.trim(),
                feeBaht = optionalNumber(fee), rating = rating, publicNotes = publicNotes.trim(), privateNotes = privateNotes.trim()).also { it.validate() }
        }.onSuccess(save).onFailure { error = it.message ?: "Check the place details." }
    }) { Text(when { mediaBusy -> "Attachment in progress…"; busy -> "Saving…"; else -> "Save place" }) } }, dismissButton = { TextButton(onClick = dismiss, enabled = !busy) { Text("Cancel") } })
}

@Composable
private fun PlacesField(value: String, onChange: (String) -> Unit, label: String, singleLine: Boolean = true) {
    OutlinedTextField(value, onChange, label = { Text(label) }, modifier = Modifier.fillMaxWidth(), singleLine = singleLine, maxLines = if (singleLine) 1 else 6)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PlacesJournal(plan: TripPlanModel, onUpdate: (TripPlanModel, String) -> Unit, controller: PlacesController) {
    var allTrips by remember { mutableStateOf(false) }
    var search by remember { mutableStateOf("") }
    var editor by remember { mutableStateOf<PlacesMemory?>(null) }
    var delete by remember { mutableStateOf<PlacesMemory?>(null) }
    val tripKey = plan.tripId.ifBlank { "legacy:${plan.title}" }
    PlacesCard {
        Text("Trip journal", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Text("Keep the small moments, favourite stops and photos together, long after the trip.")
        PlacesNotice(controller)
        Button(onClick = { editor = PlacesMemory(tripId = tripKey, tripTitle = plan.title, title = "", stops = plan.stops.map { it.name }.take(500)) }, enabled = controller.ready && !controller.busy) { Text("Add a memory") }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(!allTrips, { allTrips = false }, label = { Text("This trip") })
            FilterChip(allTrips, { allTrips = true }, label = { Text("All trip memories") })
        }
        OutlinedTextField(search, { search = it }, label = { Text("Search memories or trip names") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        Text("Journal notes are included in phone backups. Imported photos stay in this app on this phone and are separate from portable backups.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val memories = controller.book.memories.filter { (allTrips || it.tripId == tripKey) && (search.isBlank() || listOf(it.title, it.notes, it.tripTitle, it.date).any { text -> text.contains(search.trim(), true) }) }.sortedByDescending { it.date }
        if (memories.isEmpty()) Text("No memories here yet. Save a photo, a great overnight stop, or a story from the road.")
        Text("${memories.size} memories · ${memories.map { it.tripId }.distinct().size} trips", style = MaterialTheme.typography.labelLarge)
        memories.take(60).forEach { memory ->
            HorizontalDivider()
            Text(memory.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text("${memory.date} · ${memory.tripTitle}", style = MaterialTheme.typography.bodySmall)
            if (memory.notes.isNotBlank()) Text(memory.notes)
            if (memory.photos.isNotEmpty()) PlacesPhotos(memory.photos, controller.store)
            if (memory.stops.isNotEmpty()) Text("Trip route: ${memory.stops.joinToString(" → ")}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow {
                TextButton(onClick = { editor = memory }, enabled = !controller.busy) { Text("Edit memory") }
                TextButton(onClick = { delete = memory }, enabled = !controller.busy) { Text("Remove") }
            }
        }
        if (memories.size > 60) Text("Showing 60 memories. Search to find earlier trips.", style = MaterialTheme.typography.bodySmall)
    }
    editor?.let { initial -> PlacesMemoryEditor(initial, controller, { editor = null }) { memory ->
        controller.save(controller.book.copy(memories = controller.book.memories.filterNot { it.id == memory.id } + memory)) { editor = null }
    } }
    delete?.let { memory -> AlertDialog(onDismissRequest = { delete = null }, title = { Text("Remove this memory?") }, text = { Text("“${memory.title}” will be removed from the journal.") },
        confirmButton = { TextButton(onClick = { controller.save(controller.book.copy(memories = controller.book.memories.filterNot { it.id == memory.id })) { delete = null } }, enabled = !controller.busy) { Text("Remove memory") } },
        dismissButton = { TextButton(onClick = { delete = null }) { Text("Keep") } }) }
}

@Composable
private fun PlacesMemoryEditor(initial: PlacesMemory, controller: PlacesController, dismiss: () -> Unit, save: (PlacesMemory) -> Unit) {
    val scope = rememberCoroutineScope()
    var title by remember(initial.id) { mutableStateOf(initial.title) }
    var date by remember(initial.id) { mutableStateOf(initial.date) }
    var notes by remember(initial.id) { mutableStateOf(initial.notes) }
    var photos by remember(initial.id) { mutableStateOf(initial.photos) }
    var error by remember { mutableStateOf<String?>(null) }
    var copying by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            copying = true
            runCatching { withContext(Dispatchers.IO) { controller.store.importPhoto(uri) } }
                .onSuccess { photos = photos + it; error = null }
                .onFailure { error = it.message ?: "Could not add that photo." }
            copying = false
        }
    }
    AlertDialog(onDismissRequest = { if (!copying && !controller.busy) dismiss() }, title = { Text("${initial.tripTitle} · memory") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            PlacesField(title, { title = it }, "Memory title")
            PlacesField(date, { date = it }, "Date · YYYY-MM-DD")
            PlacesField(notes, { notes = it }, "Notes from the road", singleLine = false)
            Text("${photos.size}/12 photos · saved privately on this phone", style = MaterialTheme.typography.bodySmall)
            photos.forEach { photo ->
                PlacesPhotos(listOf(photo), controller.store)
                TextButton(onClick = { photos = photos - photo }, enabled = !copying && !controller.busy) { Text("Remove photo from memory") }
            }
            OutlinedButton(onClick = { runCatching { picker.launch(arrayOf("image/*")) }.onFailure { error = "This device has no photo picker. You can still save notes." } }, enabled = photos.size < 12 && !copying && !controller.busy) { Text(if (copying) "Adding photo…" else "Choose a photo") }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            if (controller.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            controller.message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
    }, confirmButton = { TextButton(enabled = !copying && !controller.busy, onClick = {
        runCatching { initial.copy(title = title.trim(), date = date.trim(), notes = notes.trim(), photos = photos).also { it.validate() } }
            .onSuccess(save).onFailure { error = it.message ?: "Check the memory details." }
    }) { Text("Save memory") } }, dismissButton = { TextButton(onClick = dismiss, enabled = !copying && !controller.busy) { Text("Cancel") } })
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PlacesPhotos(photos: List<String>, store: PlacesStore, spot: Boolean = false) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        photos.forEach { name ->
            val bitmap by produceState<Bitmap?>(null, name) {
                value = withContext(Dispatchers.IO) { runCatching {
                    val options = BitmapFactory.Options().apply { inSampleSize = 4 }
                    val file = if (spot) store.spotFile(name) else store.photo(name)
                    BitmapFactory.decodeFile(file.absolutePath, options)
                }.getOrNull() }
            }
            val loaded = bitmap
            if (loaded != null) Image(loaded.asImageBitmap(), contentDescription = if (spot) "Spot photo" else "Trip memory photo", modifier = Modifier.size(128.dp), contentScale = ContentScale.Crop)
            else Text("Photo unavailable on this phone", style = MaterialTheme.typography.bodySmall, modifier = Modifier.width(140.dp))
        }
    }
}

private fun placesShare(context: Context, text: String) {
    val send = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, text); putExtra(Intent.EXTRA_SUBJECT, "Goodmiles · places for our trip") }
    context.startActivity(Intent.createChooser(send, "Share places with a passenger"))
}

private fun placesKindLabel(kind: String): String = when (kind) { "all" -> "All"; "camp" -> "Camps"; "fuel" -> "Fuel"; "food" -> "Food"; "water" -> "Water"; else -> "Places" }
private fun placesFee(value: Double): String = if (value % 1.0 == 0.0) value.toLong().toString() else value.toString()
