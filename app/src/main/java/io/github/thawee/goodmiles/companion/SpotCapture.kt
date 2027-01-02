package io.github.thawee.goodmiles.companion

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.*
import kotlin.coroutines.resume

internal fun usableSpotFix(ageMs: Long, accuracyM: Float, lat: Double, lon: Double) =
    ageMs in 0..10_000 && accuracyM > 0 && accuracyM <= 100 &&
        lat in -90.0..90.0 && lon in -180.0..180.0 && (lat != 0.0 || lon != 0.0)

@SuppressLint("MissingPermission")
private suspend fun freshSpot(manager: LocationManager): Location = suspendCancellableCoroutine { task ->
    val listener = object : LocationListener {
        override fun onLocationChanged(fix: Location) {
            val elapsed = SystemClock.elapsedRealtimeNanos()
            if (fix.elapsedRealtimeNanos !in 1..elapsed) return
            val age = (elapsed - fix.elapsedRealtimeNanos) / 1_000_000
            if (task.isActive && usableSpotFix(age, fix.accuracy, fix.latitude, fix.longitude)) {
                manager.removeUpdates(this)
                task.resume(fix)
            }
        }
        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {}
        @Deprecated("Unused on Android 10+")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
    }
    manager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, listener, Looper.getMainLooper())
    task.invokeOnCancellation { manager.removeUpdates(listener) }
}

@Composable
internal fun SaveSpotButton(controller: PlacesController, onSaved: () -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val scope = rememberCoroutineScope()
    var locating by remember { mutableStateOf(false) }
    fun capture() {
        if (locating) return
        locating = true
        controller.message = "Waiting for a fresh GPS fix…"
        scope.launch {
            try {
                val manager = context.getSystemService(LocationManager::class.java)
                if (manager == null || !manager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                    controller.message = "Turn on GPS or drop a pin on the map."
                    return@launch
                }
                val fix = withTimeoutOrNull(20_000) { freshSpot(manager) }
                if (fix == null || !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                    controller.message = "No fresh GPS fix. Try outdoors or drop a pin on the map."
                    return@launch
                }
                val place = newSpot(fix.latitude, fix.longitude, fix.accuracy.toDouble())
                val nearby = controller.book.places.firstOrNull {
                    it.latitude != null && it.longitude != null &&
                        TripForecaster.haversineKm(it.latitude, it.longitude, fix.latitude, fix.longitude) <= 0.025
                }
                when {
                    controller.busy -> controller.message = "Notebook is busy. Tap Save this spot again."
                    nearby != null -> {
                        controller.message = "Already saved nearby · ${nearby.name}. Edit it or drop a separate pin."
                        controller.editor = nearby
                    }
                    else -> controller.save(controller.book.copy(places = listOf(place) + controller.book.places)) {
                        controller.message = "Spot saved · GPS ±${fix.accuracy.toInt()} m. Tap Edit to add details."
                        onSaved()
                    }
                }
            } catch (e: CancellationException) {
                controller.message = null
                throw e
            } catch (_: Exception) {
                controller.message = "GPS unavailable. Check precise location or save a pin manually."
            } finally {
                locating = false
            }
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        if (grants[Manifest.permission.ACCESS_FINE_LOCATION] == true) capture()
        else controller.message = "Precise location is needed for GPS capture. You can still drop a map pin."
    }
    Button(onClick = {
        if (context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) capture()
        else permission.launch(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION))
    }, enabled = !locating && controller.ready && !controller.busy) { Text(if (locating) "Finding GPS…" else "Save this spot") }
}
