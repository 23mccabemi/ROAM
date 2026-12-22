package com.michael.roam.map

import com.michael.roam.model.GeoPoint
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MapMathTest {
    private val town = GeoPoint(34.2257, -77.9447)

    private fun apartDp(a: GeoPoint, b: GeoPoint, zoom: Double) =
        kotlin.math.hypot((worldX(a.lon) - worldX(b.lon)) * worldDp(zoom), (worldY(a.lat) - worldY(b.lat)) * worldDp(zoom))

    @Test fun mercatorGoesBothWays() {
        for (p in listOf(town, GeoPoint(0.0, 0.0), GeoPoint(-54.8, -68.3), GeoPoint(71.2, 179.9))) {
            val q = fromWorld(worldX(p.lon), worldY(p.lat))
            assertEquals(p.lat, q.lat, 1e-9)
            assertEquals(p.lon, q.lon, 1e-9)
        }
        assertEquals(0.5, worldY(0.0), 1e-12)
        assertEquals(0.0, worldY(89.0), 1e-6)
    }

    @Test fun tileCounts() {
        val world = Bounds(-85.0511, -180.0, 85.0511, 180.0)
        assertEquals(1, tileCount(world, 0))
        assertEquals(4, tileCount(world, 1))
        assertEquals(256, tileCount(world, 4))
        // Inside one tile, however deep.
        assertEquals(1, tileCount(Bounds(34.2257, -77.9447, 34.22571, -77.94469), 14))
        // One degree of longitude at zoom 14 is 45.5 tiles.
        val wide = tileCount(Bounds(34.2257, -78.0, 34.2258, -77.0), 14)
        assertTrue("$wide", wide in 46..47)
    }

    @Test fun fitShowsEveryone() {
        assertNull(fitView(emptyList(), 300.0, 300.0))
        assertEquals(16.0, fitView(listOf(town), 300.0, 300.0)!!.zoom, 0.0)
        val ends = listOf(GeoPoint(34.0, -78.0), GeoPoint(34.4, -77.9))
        val v = fitView(ends, 300.0, 400.0)!!
        for (p in ends) {
            assertTrue(abs(worldX(p.lon) - worldX(v.center.lon)) * worldDp(v.zoom) <= 150.0001)
            assertTrue(abs(worldY(p.lat) - worldY(v.center.lat)) * worldDp(v.zoom) <= 200.0001)
        }
        // More covered than there is screen: still a sane zoom.
        assertTrue(fitView(ends, -50.0, 10.0)!!.zoom >= 1.0)
    }

    @Test fun accuracyRing() {
        val ring = groundCircle(town, 100.0)
        assertEquals(ring.first(), ring.last())
        for (p in ring) assertEquals(100.0, com.michael.roam.ui.distanceM(town, p), 0.5)
    }

    @Test fun ageing() {
        val now = 10_000_000_000L
        fun at(min: Int) = freshness(now - min * 60_000L, now)
        assertEquals(Freshness.FRESH, at(0))
        assertEquals(Freshness.FRESH, at(4))
        assertEquals(Freshness.AGING, at(5))
        assertEquals(Freshness.AGING, at(29))
        assertEquals(Freshness.OLD, at(30))
        // A sender whose clock is ahead.
        assertEquals(Freshness.FRESH, at(-3))
    }

    @Test fun apartStaysPut() {
        val b = bunches(listOf(Pin(1, town), Pin(2, GeoPoint(34.3, -77.9))), emptyList(), 12.0)
        assertEquals(2, b.size)
        assertEquals(listOf(town), b[0].spread)
    }

    @Test fun togetherSpreadsOut() {
        for (n in 2..6) {
            val b = bunches(List(n) { Pin(it, town) }, emptyList(), 15.0).single()
            val s = b.spread!!
            for (i in 0 until n) for (j in 0 until i) assertTrue("$n: ${apartDp(s[i], s[j], 15.0)}", apartDp(s[i], s[j], 15.0) >= 38)
        }
    }

    @Test fun crowdIsCountedUntilZoomedIn() {
        val crowd = List(9) { Pin(it, town) }
        assertNull(bunches(crowd, emptyList(), 13.0).single().spread)
        assertEquals(9, bunches(crowd, emptyList(), 17.0).single().spread!!.size)
    }

    @Test fun someoneAtMySpotMovesAside() {
        val b = bunches(listOf(Pin(1, town)), listOf(town), 15.0).single()
        assertNotEquals(town, b.spread!!.single())
        assertTrue(apartDp(town, b.spread!!.single(), 15.0) >= 38)
        assertEquals(town, b.points.single())
    }
}
