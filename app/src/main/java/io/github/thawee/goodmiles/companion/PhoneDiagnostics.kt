package io.github.thawee.goodmiles.companion

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.os.Debug
import android.os.Process
import android.os.SystemClock
import androidx.core.content.edit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class CompanionApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        PhoneDiagnostics.install(this)
    }
}

/** Local, automatic measurements. No identifiers or exception payloads are collected. */
internal object PhoneDiagnostics {
    val tracker = PhoneHealthTracker(Process.getStartElapsedRealtime())
    @Volatile private var crashCount: Int? = null
    @Volatile private var lastCrashTimes: List<Long> = emptyList()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val crashLock = Any()

    fun install(context: Context) {
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            // Only the dying thread performs a synchronous durable write. Always preserve Android's handler.
            try {
                synchronized(crashLock) {
                    val prefs = app.getSharedPreferences("pilot_health", Context.MODE_PRIVATE)
                    val now = System.currentTimeMillis()
                    val times = (recentCrashTimes(prefs.getString("crashes", "").orEmpty(), now) + now)
                        .takeLast(MAX_RETAINED_CRASHES)
                    prefs.edit(commit = true) { putString("crashes", times.joinToString(",")) }
                }
            } catch (_: Exception) {
                // Diagnostics must never replace or hide the original crash.
            } finally {
                previous?.uncaughtException(thread, error)
            }
        }
        scope.launch { loadCrashes(app) }
    }

    private fun loadCrashes(context: Context): List<Long> = synchronized(crashLock) {
        val prefs = context.getSharedPreferences("pilot_health", Context.MODE_PRIVATE)
        val times = recentCrashTimes(prefs.getString("crashes", "").orEmpty(), System.currentTimeMillis())
        lastCrashTimes = times
        crashCount = times.size
        times
    }

    fun counts(pending: Int, saveFailures: Int): PhoneHealthCounts {
        val now = System.currentTimeMillis()
        val recent = if (crashCount == null) null else lastCrashTimes.count { it <= now && now - it < 7L * 86400000 }
        return PhoneHealthCounts(pending, recent, saveFailures)
    }

    /** Call on IO: Android's process PSS sampling and preferences access may block briefly. */
    fun snapshot(context: Context): PhonePilotSnapshot {
        val now = System.currentTimeMillis()
        val crashes = loadCrashes(context)
        val runtime = Runtime.getRuntime()
        val memory = ActivityManager.MemoryInfo()
        context.getSystemService(ActivityManager::class.java)?.getMemoryInfo(memory)
        return PhonePilotSnapshot(
            tracker.snapshot(), crashes.count { now - it < 86400000 }, crashes.size,
            Debug.getPss(), runtime.totalMemory() - runtime.freeMemory(), runtime.maxMemory(),
            Debug.getNativeHeapAllocatedSize(), memory.lowMemory,
        )
    }

    fun markFirstDraw() = tracker.firstDraw(SystemClock.elapsedRealtime())
}
