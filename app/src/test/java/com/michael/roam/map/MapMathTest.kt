package com.michael.roam.map

import com.michael.roam.model.GeoPoint
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MapMathTest {
    private val town = GeoPoint(34.2257, -77.9447)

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

    @Test fun lengthOnScreen() {
        // The same step measured through the projection.
        val north = GeoPoint(34.2267, -77.9447)
        val dp = (worldY(town.lat) - worldY(north.lat)) * worldDp(16.0)
        assertEquals(dp, com.michael.roam.ui.distanceM(town, north) * dpPerMeter(town.lat, 16.0), dp * 0.01)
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
}
