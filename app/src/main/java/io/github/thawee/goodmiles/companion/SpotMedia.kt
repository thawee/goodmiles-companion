package io.github.thawee.goodmiles.companion

import android.Manifest
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/** Only app-created files can be attached. Unreferenced attachments are pruned when the notebook loads. */
@Composable
internal fun SpotMedia(store: PlacesStore, spot: SpotDetails, update: (SpotDetails) -> Unit,
    setBusy: (Boolean) -> Unit, saving: Boolean) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val current by rememberUpdatedState(spot)
    var copying by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var recorder by remember { mutableStateOf<MediaRecorder?>(null) }
    var recording by remember { mutableStateOf<File?>(null) }
    var player by remember { mutableStateOf<MediaPlayer?>(null) }
    val blocked = copying || recorder != null || saving
    fun stopPlayback() {
        player?.release()
        player = null
    }
    fun finishRecording() {
        val audio = recorder ?: return
        val file = recording ?: return
        recorder = null
        recording = null
        val ok = runCatching { audio.stop() }.isSuccess
        audio.release()
        if (ok && file.length() > 0) update(current.copy(voice = file.name))
        else {
            file.delete()
            error = "No audio recorded. Hold the recording for a moment before stopping."
        }
        setBusy(false)
    }
    @Suppress("DEPRECATION")
    fun record() {
        if (recorder != null) return
        error = null
        stopPlayback()
        val file = store.spotFile("${UUID.randomUUID()}.m4a")
        runCatching {
            val audio = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(context) else MediaRecorder()
            recorder = audio
            recording = file
            audio.setAudioSource(MediaRecorder.AudioSource.MIC)
            audio.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            audio.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            audio.setOutputFile(file.absolutePath)
            audio.prepare()
            audio.start()
            setBusy(true)
        }.onFailure {
            recorder?.release()
            recorder = null
            recording = null
            file.delete()
            error = "Cannot start the microphone. Check permission and try again."
        }
    }
    val mic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) record() else error = "Allow microphone access to record a voice note."
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            copying = true
            setBusy(true)
            runCatching { withContext(Dispatchers.IO) { store.importPhoto(uri, spot = true) } }
                .onSuccess { update(current.copy(photos = current.photos + it)); error = null }
                .onFailure { error = "Could not add photo. Choose an image under 12 MB." }
            copying = false
            setBusy(false)
        }
    }
    LaunchedEffect(recorder) {
        if (recorder != null) {
            delay(60_000)
            finishRecording()
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        finishRecording()
        stopPlayback()
    }
    DisposableEffect(Unit) {
        onDispose {
            recorder?.release()
            recording?.delete()
            stopPlayback()
        }
    }
    Text("Private attachments · up to 6 photos and 1 minute of audio", style = MaterialTheme.typography.bodySmall)
    spot.photos.forEach { name ->
        PlacesPhotos(listOf(name), store, spot = true)
        TextButton({ update(spot.copy(photos = spot.photos - name)) }, enabled = !blocked) { Text("Remove photo") }
    }
    OutlinedButton({
        runCatching { picker.launch(arrayOf("image/*")) }.onFailure { error = "No photo picker available." }
    }, enabled = !blocked && spot.photos.size < 6) { Text(if (copying) "Adding photo…" else "Add photo") }
    if (recorder != null) Button(::finishRecording) { Text("Stop recording") }
    else if (spot.voice.isBlank()) OutlinedButton({
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) record()
        else mic.launch(Manifest.permission.RECORD_AUDIO)
    }, enabled = !blocked) { Text("Record voice note") }
    else Row {
        OutlinedButton({
            if (player != null) stopPlayback()
            else runCatching {
                val audio = MediaPlayer()
                player = audio
                audio.setDataSource(store.spotFile(spot.voice).absolutePath)
                audio.setOnCompletionListener { stopPlayback() }
                audio.setOnErrorListener { _, _, _ -> stopPlayback(); error = "Voice note unavailable."; true }
                audio.setOnPreparedListener { if (player === it) it.start() }
                audio.prepareAsync()
            }.onFailure { stopPlayback(); error = "Voice note unavailable on this phone." }
        }, enabled = !blocked) { Text(if (player == null) "Play note" else "Stop") }
        TextButton({ stopPlayback(); update(spot.copy(voice = "")) }, enabled = !blocked) { Text("Remove audio") }
    }
    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
}
