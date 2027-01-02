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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private class PlacesController(val store: PlacesStore, private val scope: CoroutineScope) {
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

    fun save(next: PlacesNotebook, complete: () -> Unit = {}) {
        if (!ready || busy) return
        busy = true
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { store.write(next) } }
                .onSuccess { book = next; message = "Saved on this phone."; complete() }
                .onFailure { message = it.message ?: "Could not save. Try again." }
            busy = false
        }
    }
}

@Composable
private fun rememberPlacesController(): PlacesController {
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
fun PlacesExplore(
    plan: TripPlanModel,
    onUpdate: (TripPlanModel, String) -> Unit,
    sharedPlaces: String?,
    onConsumePlaces: () -> Unit,
) {
    val controller = rememberPlacesController()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf("all") }
    var facility by remember { mutableStateOf("") }
    var editor by remember { mutableStateOf<PlacesProfile?>(null) }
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
        Text("Add stops to ${plan.title} or save passenger suggestions for later.", style = MaterialTheme.typography.bodyMedium)
        PlacesNotice(controller)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { editor = PlacesProfile(name = "") }, enabled = controller.ready && !controller.busy) { Text("Save a place") }
            OutlinedButton(onClick = { importOpen = true }, enabled = controller.ready && !controller.busy) { Text("Import suggestions") }
            OutlinedButton(onClick = {
                runCatching {
                    placesShare(context, PlacesNotebookCodec.shareStops(plan))
                }.onFailure { controller.message = it.message ?: "Sharing is unavailable." }
            }, enabled = plan.stops.isNotEmpty() && plan.stops.size <= 100) { Text("Share trip stops") }
        }
        Text("Trip sharing includes names, types, GPS and fees. Sharing an individual place also includes its public details.", style = MaterialTheme.typography.bodySmall)
        OutlinedTextField(query, { query = it }, label = { Text("Search name, area or facilities") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            (listOf("all") + PlacesKinds).forEach { kind -> FilterChip(selected = filter == kind, onClick = { filter = kind }, label = { Text(placesKindLabel(kind)) }) }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("Van access", "Electric hookup", "Fresh water", "Pets welcome").forEach { item ->
                FilterChip(selected = facility == item, onClick = { facility = if (facility == item) "" else item }, label = { Text(item) })
            }
        }
        val results = controller.book.places.filter {
            (filter == "all" || it.kind == filter) && (facility.isEmpty() || facility in it.facilities) &&
                (query.isBlank() || listOf(it.name, it.region, it.publicNotes, it.facilities.joinToString()).any { value -> value.contains(query.trim(), true) })
        }.sortedBy { it.name.lowercase() }
        Text("${results.size} saved ${if (results.size == 1) "place" else "places"}", style = MaterialTheme.typography.labelLarge)
        if (results.isEmpty()) Text(if (controller.book.places.isEmpty()) "Your next favourite overnight stop starts here. Save a place with GPS, van facilities and booking details." else "No matching places. Try another filter.")
        results.take(60).forEach { place ->
            HorizontalDivider()
            Text(place.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(listOf(placesKindLabel(place.kind), place.region, place.feeBaht?.let { "฿${placesFee(it)} / night or stop" }.orEmpty(), if (place.rating > 0) "${"★".repeat(place.rating)} ${place.rating}/5" else "Unrated").filter { it.isNotBlank() }.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
            if (place.latitude != null) Text("GPS ${place.latitude}, ${place.longitude}", style = MaterialTheme.typography.bodySmall)
            if (place.summary().isNotEmpty()) Text(place.summary(), style = MaterialTheme.typography.bodyMedium)
            if (place.contact.isNotBlank()) Text("Contact: ${place.contact}", style = MaterialTheme.typography.bodySmall)
            if (place.privateNotes.isNotBlank()) Text("Private: ${place.privateNotes}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Button(onClick = {
                    val added = plan.addStop(name = place.name, explicitLat = place.latitude, explicitLon = place.longitude)
                    val newId = added.stops.last().id
                    onUpdate(added.copy(stops = added.stops.map { if (it.id == newId) it.copy(kind = place.kind, campInfo = place.summary().ifBlank { null }, arrival = place.checkIn.ifBlank { null }, feeBaht = place.feeBaht) else it }), "Added ${place.name} to trip")
                    controller.message = "${place.name} added to ${plan.title}."
                }) { Text("Add to trip") }
                TextButton(onClick = { editor = place }, enabled = !controller.busy) { Text("Edit") }
                TextButton(onClick = { runCatching { placesShare(context, PlacesNotebookCodec.share(listOf(place))) }.onFailure { controller.message = "No sharing app is available." } }) { Text("Share") }
                TextButton(onClick = { delete = place }, enabled = !controller.busy) { Text("Remove") }
            }
        }
        if (results.size > 60) Text("Showing 60 places. Narrow your search to see more.", style = MaterialTheme.typography.bodySmall)
    }
    editor?.let { initial -> PlacesEditor(initial, controller.busy, controller.message, { editor = null }) { edited ->
        val others = controller.book.places.filterNot { it.id == edited.id }
        controller.save(controller.book.copy(places = others + edited)) { editor = null }
    } }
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
private fun PlacesEditor(initial: PlacesProfile, busy: Boolean, notice: String?, dismiss: () -> Unit, save: (PlacesProfile) -> Unit) {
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
            PlacesField(region, { region = it }, "Area / province")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) { PlacesKinds.forEach { item -> FilterChip(kind == item, { kind = item }, label = { Text(placesKindLabel(item)) }) } }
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
            initial.copy(name = name.trim(), region = region.trim(), kind = kind, latitude = optionalNumber(lat), longitude = optionalNumber(lon),
                facilities = facilities, access = access.trim(), checkIn = checkIn.trim(), reservation = reservation.trim(), contact = contact.trim(),
                feeBaht = optionalNumber(fee), rating = rating, publicNotes = publicNotes.trim(), privateNotes = privateNotes.trim()).also { it.validate() }
        }.onSuccess(save).onFailure { error = it.message ?: "Check the place details." }
    }) { Text(if (busy) "Saving…" else "Save place") } }, dismissButton = { TextButton(onClick = dismiss, enabled = !busy) { Text("Cancel") } })
}

@Composable
private fun PlacesField(value: String, onChange: (String) -> Unit, label: String, singleLine: Boolean = true) {
    OutlinedTextField(value, onChange, label = { Text(label) }, modifier = Modifier.fillMaxWidth(), singleLine = singleLine, maxLines = if (singleLine) 1 else 6)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PlacesJournal(plan: TripPlanModel, onUpdate: (TripPlanModel, String) -> Unit) {
    val controller = rememberPlacesController()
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
private fun PlacesPhotos(photos: List<String>, store: PlacesStore) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        photos.forEach { name ->
            val bitmap by produceState<Bitmap?>(null, name) {
                value = withContext(Dispatchers.IO) { runCatching {
                    val options = BitmapFactory.Options().apply { inSampleSize = 4 }
                    BitmapFactory.decodeFile(store.photo(name).absolutePath, options)
                }.getOrNull() }
            }
            val loaded = bitmap
            if (loaded != null) Image(loaded.asImageBitmap(), contentDescription = "Trip memory photo", modifier = Modifier.size(128.dp), contentScale = ContentScale.Crop)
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
