package com.michael.roam.engine

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.display.DisplayManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Display
import android.view.Surface
import com.michael.roam.model.Fix
import com.michael.roam.model.GeoPoint
import com.michael.roam.model.LocationPace
import com.michael.roam.model.LocationProblem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.math.abs
import kotlin.math.roundToInt

/** The phone's own GPS and compass, without Google Play services. All work happens on the main thread. */
class LocationFeed(private val context: Context) : LocationSource {
    override val fix = MutableStateFlow<Fix?>(null)
    override val problem = MutableStateFlow<LocationProblem?>(null)
    override val heading = MutableStateFlow<Float?>(null)

    private val main = Handler(Looper.getMainLooper())
    private val locations = context.getSystemService(LocationManager::class.java)
    private val sensors = context.getSystemService(SensorManager::class.java)
    private val displays = context.getSystemService(DisplayManager::class.java)

    private var inFront = false
    private var inService = false
    private var pace = LocationPace.NORMAL
    private var urgent = false
    private var sharing = true
    private var compass = false

    /** What the system was last asked for. Null when nothing is running. */
    private var running: Pair<List<String>, Long>? = null

    fun setActive(inFront: Boolean, inService: Boolean) = onMain {
        this.inFront = inFront
        this.inService = inService
        apply()
    }

    override fun setPace(pace: LocationPace, urgent: Boolean, sharing: Boolean) = onMain {
        this.pace = pace
        this.sharing = sharing
        this.urgent = urgent
        apply()
    }

    override fun refresh() = onMain {
        // A permission granted after the last request isn't used by it.
        stop()
        apply()
    }

    private fun onMain(block: () -> Unit) { if (Looper.myLooper() == Looper.getMainLooper()) block() else main.post(block) }

    private fun allowed() = context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun intervalMs(): Long = when {
        inFront -> 3 * SECOND
        urgent -> 10 * SECOND
        // Twice as often as positions may go out, so movement is noticed in time.
        else -> pace.minSeconds * SECOND / 2
    }

    private fun apply() {
        main.removeCallbacks(check)
        if (locations == null || !(inFront || (inService && (sharing || urgent)))) return stop()
        main.postDelayed(check, 5 * SECOND)
        if (!allowed()) { stop(); updateProblem(); return }
        val providers = buildList {
            add(LocationManager.GPS_PROVIDER)
            if (Build.VERSION.SDK_INT >= 31) add(LocationManager.FUSED_PROVIDER)
        }.filter { it in locations.allProviders }
        val want = providers to intervalMs()
        if (want != running) {
            val fresh = running == null
            stop()
            try {
                for (p in providers) {
                    if (fresh) locations.getLastKnownLocation(p)?.let(::take)
                    locations.requestLocationUpdates(p, want.second, 0f, listener, Looper.getMainLooper())
                }
                running = want
            } catch (e: SecurityException) {
                stop()
            } catch (e: IllegalArgumentException) {
                stop()
            }
        }
        updateProblem()
    }

    private fun stop() {
        locations?.removeUpdates(listener)
        running = null
    }

    /** Location can be switched off, and permission taken away, without telling anyone. */
    private val check = Runnable { apply() }

    private fun updateProblem() {
        val lm = locations ?: return
        val on = running?.first.orEmpty().any { it in lm.getProviders(true) }
        val age = fix.value?.let { System.currentTimeMillis() - it.timeMs } ?: Long.MAX_VALUE
        problem.value = when {
            !allowed() -> LocationProblem.NO_PERMISSION
            !on -> LocationProblem.TURNED_OFF
            age > maxOf(2 * MINUTE, 3 * intervalMs()) -> LocationProblem.SEARCHING
            else -> null
        }
    }

    private fun take(l: Location) {
        // The phone's clock may be wrong or may have changed. How long ago the fix was made is certain.
        val ageMs = (SystemClock.elapsedRealtimeNanos() - l.elapsedRealtimeNanos) / 1_000_000
        val new = Fix(
            GeoPoint(l.latitude, l.longitude), System.currentTimeMillis() - ageMs.coerceAtLeast(0),
            if (l.hasAccuracy()) l.accuracy else null, if (l.hasAltitude()) l.altitude.roundToInt() else null,
        )
        // A fix "from the future" means the clock was moved back, and it would block every new one.
        val old = fix.value?.takeIf { it.timeMs <= System.currentTimeMillis() + SECOND }
        if (new.point.isSane() && betterFix(old, new)) {
            fix.value = new
            updateProblem()
        }
    }

    // Every method is written out: before Android 11 they had no default, and a missing one is a crash.
    private val listener = object : LocationListener {
        override fun onLocationChanged(location: Location) = take(location)
        override fun onProviderEnabled(provider: String) = updateProblem()
        override fun onProviderDisabled(provider: String) = updateProblem()
        @Deprecated("Only called before Android 10")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
    }

    // ---- Compass

    override fun setCompass(on: Boolean) = onMain {
        if (on != compass) {
            compass = on
            val sensor = sensors?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
            if (on && sensor != null) sensors?.registerListener(turned, sensor, SensorManager.SENSOR_DELAY_UI)
            else {
                sensors?.unregisterListener(turned)
                heading.value = null
            }
        }
    }

    private val turned = object : SensorEventListener {
        private val raw = FloatArray(9)
        private val upright = FloatArray(9)
        private val angles = FloatArray(3)

        override fun onSensorChanged(event: SensorEvent) {
            SensorManager.getRotationMatrixFromVector(raw, event.values)
            val (x, y) = when (displays?.getDisplay(Display.DEFAULT_DISPLAY)?.rotation) {
                Surface.ROTATION_90 -> SensorManager.AXIS_Y to SensorManager.AXIS_MINUS_X
                Surface.ROTATION_180 -> SensorManager.AXIS_MINUS_X to SensorManager.AXIS_MINUS_Y
                Surface.ROTATION_270 -> SensorManager.AXIS_MINUS_Y to SensorManager.AXIS_X
                else -> SensorManager.AXIS_X to SensorManager.AXIS_Y
            }
            SensorManager.remapCoordinateSystem(raw, x, y, upright)
            SensorManager.getOrientation(upright, angles)
            val magnetic = Math.toDegrees(angles[0].toDouble()).toFloat()
            val north = ((magnetic + declination()) % 360 + 360) % 360
            val old = heading.value
            if (old == null || abs((north - old + 540) % 360 - 180) >= 2) heading.value = north
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    private fun declination(): Float {
        val f = fix.value ?: return 0f
        return GeomagneticField(f.point.lat.toFloat(), f.point.lon.toFloat(), (f.altitudeM ?: 0).toFloat(), System.currentTimeMillis()).declination
    }
}
