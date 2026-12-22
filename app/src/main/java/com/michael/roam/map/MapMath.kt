package com.michael.roam.map

import com.michael.roam.model.GeoPoint
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.tan

// Web Mercator sums, with the world as a 0..1 square. No Android types, covered by MapMathTest.

private const val MAX_LAT = 85.051128
private const val WORLD_DP = 512.0
private const val EARTH_M = 6_371_000.0

internal fun worldX(lon: Double) = (lon + 180.0) / 360.0
internal fun worldY(lat: Double): Double {
    val r = Math.toRadians(lat.coerceIn(-MAX_LAT, MAX_LAT))
    return (1 - ln(tan(r) + 1 / cos(r)) / PI) / 2
}
internal fun fromWorld(x: Double, y: Double) =
    GeoPoint(Math.toDegrees(2 * atan(exp(PI * (1 - 2 * y))) - PI / 2), x * 360.0 - 180.0)

/** Width of the whole world on screen, in dp. */
internal fun worldDp(zoom: Double) = WORLD_DP * 2.0.pow(zoom)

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

/** A circle on the ground, as a closed ring. */
internal fun groundCircle(center: GeoPoint, meters: Double, steps: Int = 48): List<GeoPoint> {
    val dLat = Math.toDegrees(meters / EARTH_M)
    val dLon = dLat / max(0.01, cos(Math.toRadians(center.lat)))
    return (0..steps).map { i ->
        val a = 2 * PI * (i % steps) / steps
        GeoPoint(center.lat + dLat * cos(a), center.lon + dLon * sin(a))
    }
}

/** How much a position can still be trusted. */
enum class Freshness { FRESH, AGING, OLD }

internal fun freshness(timeMs: Long, now: Long): Freshness {
    val min = (now - timeMs) / 60_000
    return if (min < 5) Freshness.FRESH else if (min < 30) Freshness.AGING else Freshness.OLD
}

internal class Pin<K>(val key: K, val point: GeoPoint)

internal class Bunch<K>(
    val keys: List<K>,
    val points: List<GeoPoint>,
    /** Where to draw each pin. Null when there are too many, so one count is drawn at [center]. */
    val spread: List<GeoPoint>?,
    val center: GeoPoint,
)

/** Above this many in one spot, a count is clearer than a ring, until the map is zoomed right in. */
private const val RING_LIMIT = 6
private const val ALWAYS_SPREAD_ZOOM = 16.5

/**
 * Pins closer together than [gapDp] are set out in a ring around their middle, so each can be read
 * and tapped. [fixed] points (me, an SOS) keep their place and the ring goes around them.
 */
internal fun <K> bunches(pins: List<Pin<K>>, fixed: List<GeoPoint>, zoom: Double, gapDp: Double = 34.0): List<Bunch<K>> {
    val scale = worldDp(zoom)
    fun dist(a: GeoPoint, b: GeoPoint) = hypot((worldX(a.lon) - worldX(b.lon)) * scale, (worldY(a.lat) - worldY(b.lat)) * scale)
    val left = pins.toMutableList()
    val out = ArrayList<Bunch<K>>()
    while (left.isNotEmpty()) {
        val group = arrayListOf(left.removeAt(0))
        // Measured from the first pin, not hop by hop: a line of people along a trail isn't one group.
        val near = left.filter { dist(it.point, group[0].point) < gapDp }
        group += near
        left.removeAll(near.toSet())
        val anchor = fixed.filter { dist(it, group[0].point) < gapDp }.minByOrNull { dist(it, group[0].point) }
        val cx = group.map { worldX(it.point.lon) }.average()
        val cy = group.map { worldY(it.point.lat) }.average()
        val center = anchor ?: fromWorld(cx, cy)
        val spread = when {
            group.size == 1 && anchor == null -> listOf(group[0].point)
            group.size > RING_LIMIT && zoom < ALWAYS_SPREAD_ZOOM -> null
            else -> {
                // Wider than tall, because the names underneath are.
                val r = max(if (anchor != null) 40.0 else 24.0, group.size * 46.0 / (2 * PI))
                val start = if (group.size == 2) 0.0 else -PI / 2
                group.indices.map { i ->
                    val a = start + 2 * PI * i / group.size
                    fromWorld(worldX(center.lon) + r * 1.3 * cos(a) / scale, worldY(center.lat) + r * sin(a) / scale)
                }
            }
        }
        out += Bunch(group.map { it.key }, group.map { it.point }, spread, center)
    }
    return out
}
