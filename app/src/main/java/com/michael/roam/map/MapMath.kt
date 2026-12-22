package com.michael.roam.map

import com.michael.roam.model.GeoPoint
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.tan

// Web Mercator sums, with the world as a 0..1 square. No Android types, covered by MapMathTest.

private const val MAX_LAT = 85.051128
private const val WORLD_DP = 512.0
private const val EQUATOR_M = 40_075_016.7

internal fun worldX(lon: Double) = (lon + 180.0) / 360.0
internal fun worldY(lat: Double): Double {
    val r = Math.toRadians(lat.coerceIn(-MAX_LAT, MAX_LAT))
    return (1 - ln(tan(r) + 1 / cos(r)) / PI) / 2
}
internal fun fromWorld(x: Double, y: Double) =
    GeoPoint(Math.toDegrees(2 * atan(exp(PI * (1 - 2 * y))) - PI / 2), x * 360.0 - 180.0)

/** Width of the whole world on screen, in dp. */
internal fun worldDp(zoom: Double) = WORLD_DP * 2.0.pow(zoom)

/** How long a meter on the ground is on screen, in dp. */
internal fun dpPerMeter(lat: Double, zoom: Double) = worldDp(zoom) / (EQUATOR_M * cos(Math.toRadians(lat.coerceIn(-MAX_LAT, MAX_LAT))))

data class Bounds(val south: Double, val west: Double, val north: Double, val east: Double)

/** How many map tiles cover [box] at one zoom. Counts the way MapLibre does, so the total matches the download. */
internal fun tileCount(box: Bounds, z: Int): Long {
    if (z == 0) return 1
    val n = 2.0.pow(z)
    val x1 = floor(worldX(box.west) * n)
    val x2 = ceil(worldX(box.east) * n) - 1
    val y1 = floor(worldY(box.south) * n).coerceIn(0.0, n - 1)
    val y2 = floor(worldY(box.north) * n).coerceIn(0.0, n - 1)
    return ((max(x2, x1) - x1 + 1) * (y1 - y2 + 1)).toLong()
}

data class View(val center: GeoPoint, val zoom: Double)

/** The view that shows all [points] in a space of [widthDp] by [heightDp], or null without points. */
internal fun fitView(points: List<GeoPoint>, widthDp: Double, heightDp: Double, maxZoom: Double = 16.0): View? {
    if (points.isEmpty()) return null
    val xs = points.map { worldX(it.lon) }
    val ys = points.map { worldY(it.lat) }
    val x0 = xs.min(); val x1 = xs.max(); val y0 = ys.min(); val y1 = ys.max()
    fun zoomFor(span: Double, space: Double) = if (span <= 0) maxZoom else log2(max(space, 40.0) / (span * WORLD_DP))
    val zoom = min(zoomFor(x1 - x0, widthDp), zoomFor(y1 - y0, heightDp)).coerceIn(1.0, maxZoom)
    return View(fromWorld((x0 + x1) / 2, (y0 + y1) / 2), zoom)
}

/** How much a position can still be trusted. */
enum class Freshness { FRESH, AGING, OLD }

/** Someone who was walking is somewhere else within minutes, so for them it runs out much sooner. */
internal fun freshness(timeMs: Long, now: Long, moving: Boolean = false): Freshness {
    val min = (now - timeMs) / 60_000
    if (moving) return if (min < 2) Freshness.FRESH else if (min < 6) Freshness.AGING else Freshness.OLD
    return if (min < 5) Freshness.FRESH else if (min < 30) Freshness.AGING else Freshness.OLD
}
