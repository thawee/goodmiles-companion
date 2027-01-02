package io.github.thawee.goodmiles.companion

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.edit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun TripImportDialog(request: ImportRequest, library: PlannerLibrary, places: PlacesController, close: () -> Unit, onSavedPlaces: (Int) -> Unit, done: (String) -> Unit) {
    val context = LocalContext.current
    val prefs = PhoneBackupStore(context).phone
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf(request.text) }
    var items by remember { mutableStateOf<List<TripStopModel>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var destination by remember { mutableStateOf(if (library.current.state == "Completed") "New trip" else "Existing") }
    var tripId by remember { mutableStateOf(if (request.saved == null) library.current.id else library.active.id) }
    var title by remember { mutableStateOf("") }
    var expanded by remember { mutableStateOf(false) }
    var overrides by remember { mutableStateOf<Map<Int, Boolean>>(emptyMap()) }
    var auto by remember { mutableStateOf(prefs.getBoolean("resolve_maps", false)) }
    val trips = library.rows.filter { it.state != "Completed" }
    val target = when (destination) {
        "Existing" -> trips.find { it.id == tripId }
        "Later" -> trips.find { it.state == "Draft" && it.id == prefs.getString("later_id", null) }
        else -> null
    }
    val plan = remember(target) { target?.plan() }
    val savePlaces = destination == "Your places"
    val saved = if (savePlaces) places.book.places else emptyList()
    val checked = key(plan, items, savePlaces, saved) {
        val matches by produceState<Set<Int>?>(null) {
            value = withContext(Dispatchers.Default) {
                duplicateStops(if (savePlaces) saved.map { it.toPin() } else plan?.stops.orEmpty(), items)
            }
        }
        matches
    }
    val duplicates = checked.orEmpty()
    fun included(i: Int) = checked != null && (overrides[i] ?: (i !in duplicates))
    val selected = items.filterIndexed { i, _ -> included(i) }
    var attempted by remember { mutableStateOf(false) }
    val short = items.any { !it.hasCoordinates && TripImports.isShort(it.url) }
    fun load(resolve: Boolean = auto, source: () -> List<TripStopModel>) {
        if (busy) return
        busy = true
        attempted = resolve
        error = null
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    val raw = source()
                    require(raw.size <= 500)
                    val places = if (resolve && raw.any { TripImports.isShort(it.url) }) TripImports.resolve(raw) else raw
                    require(places.size <= 500)
                    places.map { it.copy(dayLabel = request.day ?: it.dayLabel, kind = request.kind ?: it.kind, note = request.note ?: it.note) }
                }
                items = result
                overrides = emptyMap()
                if (items.isEmpty()) error = "No stops found. Try a Maps link, coordinates or an exported list."
            } catch (_: Exception) {
                error = "Couldn’t read the stops. Check the format or try a smaller list (up to 500 stops)."
            } finally { busy = false }
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) load { context.contentResolver.openInputStream(uri)!!.use(TripImports::readFile) }
    }
    LaunchedEffect(request) { if (request.text.isNotBlank() || request.saved != null) load { parseImport(request) } }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding().imePadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Import stops", style = MaterialTheme.typography.headlineSmall)
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                @Composable
                fun AutomaticResolution() {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(auto, { auto = it; prefs.edit { putBoolean("resolve_maps", it) } }, enabled = !busy)
                        Text("Automatically expand future short links with Google")
                    }
                }
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (items.isEmpty()) item {
                        OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), label = { Text("Google Maps links or coordinates") }, maxLines = 5)
                        Button({ val input = text; load { parseImport(ImportRequest(input)) } }, enabled = !busy && text.isNotBlank()) { Text("Preview stops") }
                        OutlinedButton({ picker.launch(arrayOf("*/*")) }, enabled = !busy) { Text("Open exported file") }
                        Text("Google lists (CSV, GeoJSON), My Maps (KML, KMZ) or GPX")
                        AutomaticResolution()
                    } else {
                        item {
                            PlannerChips(listOf("Existing", "New trip", "Later", "Your places"), destination) { destination = it; overrides = emptyMap() }
                            when (destination) {
                                "Existing" -> Box {
                                    OutlinedButton({ expanded = true }) { Text("${plan?.title ?: "Select trip"} · ${target?.state.orEmpty()} ▾") }
                                    DropdownMenu(expanded, { expanded = false }) {
                                        trips.forEach { row ->
                                            DropdownMenuItem({ Text("${row.plan().title} · ${row.state}") }, {
                                                tripId = row.id; expanded = false; overrides = emptyMap()
                                            })
                                        }
                                    }
                                }
                                "Your places" -> {
                                    Text("Save privately in Explore. You can add these places to a trip later.")
                                    if (!places.ready || places.busy) Text(places.message ?: "Opening notebook…")
                                }
                                "New trip" -> PlanField(title, "New draft name") { title = it }
                                else -> Text("Keep in a Saved for later draft on this phone.")
                            }
                            if (target == library.active && library.trusted) Text("The active trip syncs with your paired Cabin.")
                            if (short) {
                                Text("Expand short links with Google to look for names, directions and GPS. This refreshes the preview.")
                                AutomaticResolution()
                                if (attempted && !busy) Text("Some links still lack GPS. Save them as links or try again.")
                                OutlinedButton({ load(true) { items } }, enabled = !busy) { Text("Resolve with Google") }
                            }
                            Text(if (checked == null) "Checking for duplicates…" else "${selected.size} of ${items.size} selected · ${countLabel(duplicates.size, "possible duplicate")}", style = MaterialTheme.typography.titleSmall)
                            if (!savePlaces && items.any { it.note != null || it.campInfo != null }) Text("Notes and campsite details will also be copied. Review before adding to a synced trip.")
                            TextButton({ items = emptyList(); error = null }, enabled = !busy) { Text("Change source") }
                        }
                        itemsIndexed(items) { i, place ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(included(i), { overrides = overrides + (i to it) }, enabled = !busy && checked != null)
                                Column(Modifier.weight(1f)) {
                                    Text("${i + 1}. ${place.name}", style = MaterialTheme.typography.titleMedium)
                                    if (i in duplicates) Text("Possible duplicate", color = MaterialTheme.colorScheme.tertiary)
                                    place.dayLabel?.let { Text(it) }
                                    place.note?.let { Text(it) }
                                    place.campInfo?.let { Text(it) }
                                    Text(if (place.hasCoordinates) "${place.latitude}, ${place.longitude}" else "GPS missing · Edit after import")
                                    place.url?.let { Text(it, maxLines = 2, style = MaterialTheme.typography.bodySmall) }
                                }
                            }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(close) { Text("Cancel") }
                    Button({
                        if (savePlaces) {
                            val now = System.currentTimeMillis()
                            runCatching { selected.map { it.asSavedPlace(now) } }
                                .onSuccess { pins ->
                                    places.save(places.book.copy(places = pins + places.book.places),
                                        failed = { error = it }) { onSavedPlaces(pins.size) }
                                }.onFailure { error = it.message ?: "Check the selected places." }
                            return@Button
                        }
                        val row = target ?: newTrip(if (destination == "Later") "Saved for later" else title.trim())
                        val updated = row.edit(row.plan().insertStops(selected))
                        if (updated.json.toByteArray().size > 512 * 1024) {
                            error = "Trip too large. Select fewer stops or create a new draft."
                            return@Button
                        }
                        if (target == null) library.add(updated) else {
                            library.update(updated)
                            library.selected = row.id
                        }
                        if (destination == "Later") prefs.edit { putString("later_id", row.id) }
                        done("Added ${countLabel(selected.size, "stop")} to ${updated.plan().title}")
                    }, enabled = !busy && selected.isNotEmpty() && when (destination) {
                        "Your places" -> places.ready && !places.busy
                        "Existing" -> target != null
                        "New trip" -> title.isNotBlank()
                        else -> true
                    }) { Text(if (savePlaces) "Save ${countLabel(selected.size, "place")}" else "Add ${countLabel(selected.size, "stop")}") }
                }
            }
        }
    }
}
