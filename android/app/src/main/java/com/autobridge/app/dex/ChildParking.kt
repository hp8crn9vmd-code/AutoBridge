package com.autobridge.app.dex

import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.util.Log

/**
 * Car-window displays parked between car sessions (ADR 0144). Lives in the :delegated process, longer than one
 * [DexUserService] (one per session): the next session's service takes a display back by slot name. If Android kills
 * the process, the parked displays go with it (a VirtualDevice display through its owner's death), and the apps start
 * cold, as before.
 */
internal object ChildParking {
    class Parked(val slot: String, val display: OwnedDisplay, val width: Int, val height: Int, val density: Int,
        val launchedPackage: String, val parkedAt: Long)

    private const val TAG = "AutoBridgePark"
    private val parked = HashMap<String, Parked>()
    private val expiry = Handler(Looper.getMainLooper())
    private val startedAt = SystemClock.elapsedRealtime()
    @Volatile var parks = 0
        private set

    @Volatile private var memoryWatched = false

    /** Once per process: release parked displays when Android is short of memory (ADR 0144). */
    fun watchMemory(context: android.content.Context) {
        if (memoryWatched) return
        memoryWatched = true
        context.applicationContext.registerComponentCallbacks(object : android.content.ComponentCallbacks2 {
            override fun onTrimMemory(level: Int) { if (ChildParkPolicy.releaseOnTrim(level)) releaseAll("нехватка памяти ($level)") }
            override fun onLowMemory() = releaseAll("нехватка памяти")
            override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {}
        })
    }

    @Synchronized fun put(entry: Parked) {
        parked.remove(entry.slot)?.let { releaseQuietly(it, "заменён") }
        parked[entry.slot] = entry
        parks++
        Log.i(TAG, "parked slot=${entry.slot} display=${entry.display.display.displayId} pkg=${entry.launchedPackage}")
        expiry.postDelayed({ expire(entry) }, ChildParkPolicy.PARK_MS)
    }

    /** The display parked for [slot], removed from the store; null - none (never parked, expired or the process restarted). */
    @Synchronized fun take(slot: String): Parked? = parked.remove(slot)

    @Synchronized private fun expire(entry: Parked) {
        if (parked[entry.slot] !== entry) return
        parked.remove(entry.slot)
        releaseQuietly(entry, "истёк срок")
    }

    @Synchronized fun releaseAll(why: String) {
        if (parked.isEmpty()) return
        for (entry in parked.values.toList()) releaseQuietly(entry, why)
        parked.clear()
    }

    /** For the log line: pid and age of this process, so the client sees whether the store survived the disconnect. */
    fun processInfo(): String = "pid=${Process.myPid()} up=${(SystemClock.elapsedRealtime() - startedAt) / 1000}s parks=$parks"

    fun releaseQuietly(entry: Parked, why: String) {
        runCatching { entry.display.release() }
            .onFailure { Log.w(TAG, "parked display release failed slot=${entry.slot}", it) }
        Log.i(TAG, "released parked slot=${entry.slot} ($why)")
    }
}
