package com.michael.roam.map

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.michael.roam.model.GeoPoint
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap

/** The middle of the continental US, wide enough to show all of it. */
internal val WIDE = View(GeoPoint(39.5, -98.35), 3.0)

@Stable
class MapCamera internal constructor(private val prefs: SharedPreferences?, private val keep: Boolean = true) {
    /** Keeps the map centered on me. A pan by the user turns it off. */
    var following by mutableStateOf(false)

    /** The middle of the part of the map that isn't covered. */
    var center: GeoPoint? by mutableStateOf(null)
        private set

    private var map: MapLibreMap? = null
    private var padding = DoubleArray(4)
    private var widthDp = 0.0
    private var heightDp = 0.0
    private var density = 1.0

    /** Asked for before the map was ready. Later requests replace earlier ones. */
    private var pending: ((MapCamera) -> View?)? = null
    /** Where a running animation will end, so that a second move keeps what the first one asked for. */
    private var headingFor: View? = null
    private var turning = false
    private var lastWrite = 0L

    fun goTo(point: GeoPoint, zoom: Double = 15.0) {
        following = false
        request { View(point, zoom) }
    }

    fun fit(points: List<GeoPoint>) { fit(points, 16.0) }

    /** Closer than [fit] goes, to part people who stand in one spot. */
    internal fun partCrowd(points: List<GeoPoint>) { fit(points, 18.5) }

    private fun fit(points: List<GeoPoint>, maxZoom: Double) {
        if (points.isEmpty()) return
        following = false
        request { c ->
            val w = c.widthDp - (padding[0] + padding[2]) / density - 2 * MARGIN_DP
            val h = c.heightDp - (padding[1] + padding[3]) / density - 2 * MARGIN_DP
            fitView(points, w, h, maxZoom)
        }
    }

    /** Turns the map so that north is up. */
    internal fun north() {
        val now = map?.cameraPosition ?: return
        val target = now.target ?: return
        move(View(GeoPoint(target.latitude, target.longitude), headingFor?.zoom ?: now.zoom), animate = true, turn = true)
    }

    /** For following: keeps the zoom. */
    internal fun recenter(point: GeoPoint) {
        val m = map ?: return
        move(View(point, headingFor?.zoom ?: m.cameraPosition.zoom), animate = true, turn = false)
    }

    internal val ready get() = map != null
    internal val zoom get() = map?.cameraPosition?.zoom ?: WIDE.zoom

    internal fun lastSeen(): View? {
        val p = prefs ?: return null
        if (!p.contains("zoom")) return null
        return View(GeoPoint(p.getFloat("lat", 0f).toDouble(), p.getFloat("lon", 0f).toDouble()), p.getFloat("zoom", 3f).toDouble())
    }

    /** [start] is used when nothing was asked for yet. */
    internal fun attach(m: MapLibreMap, start: View) {
        map = m
        val asked = pending?.invoke(this)
        pending = null
        move(asked ?: start, animate = false, turn = true)
        moved(force = true)
    }

    internal fun detach() {
        save()
        map = null
        headingFor = null
    }

    internal fun size(widthPx: Int, heightPx: Int, density: Float) {
        this.density = density.toDouble()
        widthDp = widthPx / this.density
        heightDp = heightPx / this.density
    }

    internal fun pad(left: Double, top: Double, right: Double, bottom: Double) {
        val next = doubleArrayOf(left, top, right, bottom)
        if (next.contentEquals(padding)) return
        padding = next
        val m = map ?: return
        // Someone was tapped, and their card is sliding up while the map is on its way to them. It still has to get there.
        headingFor?.let { return move(it, animate = true, turn = turning) }
        val now = m.cameraPosition
        val target = now.target ?: return
        move(View(GeoPoint(target.latitude, target.longitude), now.zoom), animate = false, turn = false)
    }

    internal fun moved(force: Boolean = false) {
        val now = System.nanoTime() / 1_000_000
        // Whoever reads [center] doesn't need sixty updates a second.
        if (!force && now - lastWrite < 80) return
        lastWrite = now
        val t = map?.cameraPosition?.target ?: return
        center = GeoPoint(t.latitude, t.longitude)
    }

    internal fun settled() {
        headingFor = null
        moved(force = true)
        save()
    }

    internal fun touched() { headingFor = null }

    private fun request(where: (MapCamera) -> View?) {
        if (map == null) pending = where else where(this)?.let { move(it, animate = true, turn = true) }
    }

    /** [turn]: put north up. */
    private fun move(v: View, animate: Boolean, turn: Boolean) {
        val m = map ?: return
        val to = CameraPosition.Builder()
            .target(LatLng(v.center.lat, v.center.lon)).zoom(v.zoom).tilt(0.0)
            .bearing(if (turn) 0.0 else m.cameraPosition.bearing)
            .padding(padding[0], padding[1], padding[2], padding[3])
            .build()
        val update = CameraUpdateFactory.newCameraPosition(to)
        if (animate) {
            headingFor = v
            turning = turn
            m.easeCamera(update, 450)
        } else m.moveCamera(update)
    }

    private fun save() {
        if (!keep) return
        val p = map?.cameraPosition ?: return
        val t = p.target ?: return
        prefs?.edit()?.putFloat("lat", t.latitude.toFloat())?.putFloat("lon", t.longitude.toFloat())?.putFloat("zoom", p.zoom.toFloat())?.apply()
    }

    private companion object { const val MARGIN_DP = 44.0 }
}

@Composable
fun rememberMapCamera(): MapCamera = rememberMapCamera(keep = true)

/** [keep]: the next time the app opens, start where this camera was last. */
@Composable
internal fun rememberMapCamera(keep: Boolean): MapCamera {
    val context = LocalContext.current.applicationContext
    return remember { MapCamera(context.getSharedPreferences("map_view", Context.MODE_PRIVATE), keep) }
}
