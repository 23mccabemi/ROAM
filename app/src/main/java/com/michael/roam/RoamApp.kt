package com.michael.roam

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.BatteryManager
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import com.michael.roam.engine.BleNearby
import com.michael.roam.engine.Clock
import com.michael.roam.engine.Host
import com.michael.roam.engine.KeyVault
import com.michael.roam.engine.LocationFeed
import com.michael.roam.engine.Notifications
import com.michael.roam.engine.PracticeRoam
import com.michael.roam.engine.RoamApi
import com.michael.roam.engine.RoamEngine
import com.michael.roam.engine.RoamService
import com.michael.roam.engine.Store
import com.michael.roam.radio.BleRadio
import com.michael.roam.update.Updates
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import java.util.concurrent.Executors

class RoamApp : Application() {
    private val front = MutableStateFlow(false)
    /** True while a ROAM screen is visible. */
    val inFront: StateFlow<Boolean> = front

    /** There's a crew and a chosen radio, so the background service should run. */
    @Volatile var wantsService = false
        private set

    private var replacement: RoamApi? = null
    private val real: Lazy<RoamApi> = lazy { build() }

    /** Built on first use, so starting the app for an update check or a test touches neither Bluetooth nor storage. */
    var engine: RoamApi
        get() = replacement ?: real.value
        /** For tests and screenshots. */
        set(value) { replacement = value }

    /** The pretend group while practicing. It never takes [engine]'s place: the service and its alarms stay with the user's own group. */
    val practice: StateFlow<PracticeRoam?> get() = practicing
    private val practicing = MutableStateFlow<PracticeRoam?>(null)
    private var practiceScope: CoroutineScope? = null

    fun startPractice() {
        // Nobody should be looking at a pretend map during an emergency.
        if (practicing.value != null || engine.mySos.value != null || engine.crewSos.value.isNotEmpty()) return
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        practiceScope = scope
        practicing.value = PracticeRoam(engine.me, engine.settings.value, Clock.System, scope, engine::setCompass)
    }

    fun leavePractice() {
        practicing.value = null
        practiceScope?.cancel()
        practiceScope = null
    }

    override fun onCreate() {
        super.onCreate()
        registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            private var visible = 0
            override fun onActivityStarted(activity: Activity) {
                visible++
                front.value = true
            }
            override fun onActivityStopped(activity: Activity) {
                visible--
                // A rotation stops one screen and starts the next. That isn't leaving.
                front.value = visible > 0 || activity.isChangingConfigurations
            }
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityResumed(activity: Activity) {
                // Android only lets the service start, or use location, from an app that's in front.
                if (wantsService) RoamService.sync(this@RoamApp, true)
            }
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
        try {
            Updates.schedule(this)
        } catch (e: Exception) {
            Log.e("ROAM", "Update checks couldn't be scheduled", e)
        }
    }

    private fun build(): RoamApi {
        val errors = CoroutineExceptionHandler { _, e -> Log.e("ROAM", "Unexpected", e) }
        // One thread, which the engine counts on.
        val scope = CoroutineScope(SupervisorJob() + Executors.newSingleThreadExecutor().asCoroutineDispatcher() + errors)
        val location = LocationFeed(this)
        CoroutineScope(SupervisorJob() + Dispatchers.Main + errors).launch {
            combine(front, RoamService.isRunning) { f, s -> f to s }.collect { (f, s) -> location.setActive(f, s) }
        }
        val host = object : Host {
            private var lock: PowerManager.WakeLock? = null
            private var renewAt = 0L

            override fun keepAwake(on: Boolean) {
                val now = SystemClock.elapsedRealtime()
                if (on && now >= renewAt) {
                    val l = lock ?: getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "roam:sos")
                        .apply { setReferenceCounted(false) }.also { lock = it }
                    // Renewed while needed, so a crash can't leave it on for long.
                    l.acquire(10 * 60_000L)
                    renewAt = now + 60_000
                } else if (!on && renewAt > 0) {
                    lock?.let { if (it.isHeld) it.release() }
                    renewAt = 0
                }
            }
            override fun inFront() = front.value
            override fun phoneBattery() = (getSystemService(Context.BATTERY_SERVICE) as? BatteryManager)
                ?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)?.takeIf { it in 0..100 }
            override fun sosActive(on: Boolean) {
                // Written to disk at once: the updater may look from a fresh process.
                val guard = getSharedPreferences("guard", Context.MODE_PRIVATE)
                if (guard.getBoolean("sos_active", false) != on) guard.edit().putBoolean("sos_active", on).commit()
            }
            override fun keepRunning(on: Boolean) {
                wantsService = on
                RoamService.sync(this@RoamApp, on)
            }
        }
        return RoamEngine(
            BleRadio(this, scope), Store(this), KeyVault(), location, Notifications(this), host, Clock.System, scope,
            onError = { Log.e("ROAM", "Something went wrong", it) }, nearby = BleNearby(this),
        )
    }
}
