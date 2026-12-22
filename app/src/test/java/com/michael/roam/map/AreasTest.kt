package com.michael.roam.map

import com.michael.roam.model.BaseMap
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AreasTest {
    /** About [km] on each side, around Wilmington. */
    private fun square(km: Double) = Bounds(34.2, -77.9, 34.2 + km / 111.2, -77.9 + km / (111.2 * 0.827))

    @Test fun estimatesGrowWithSizeAndDetail() {
        for (m in BaseMap.entries) {
            val small = estimate(square(5.0), m, Detail.MEDIUM)
            val large = estimate(square(20.0), m, Detail.MEDIUM)
            val deep = estimate(square(20.0), m, Detail.HIGH)
            assertTrue(small.tiles < large.tiles && large.tiles < deep.tiles)
            assertTrue(small.megabytes <= large.megabytes && large.megabytes < deep.megabytes)
            assertTrue(small.fits)
        }
    }

    @Test fun aDayOutFitsAndAStateDoesNot() {
        for (m in BaseMap.entries) {
            assertTrue("$m ${estimate(square(24.0), m, Detail.HIGH)}", estimate(square(24.0), m, Detail.HIGH).fits)
            assertFalse(estimate(square(400.0), m, Detail.HIGH).fits)
        }
    }

    @Test fun streetsStayInsideOpenFreeMapsTerms() {
        val l = BaseMap.STREETS.limits()
        assertEquals(3000, l.tiles)
        assertEquals(50, l.megabytes)
        assertEquals(AreaState.TOO_BIG, judge(BaseMap.STREETS, 900, 1000, true, 850, 50_000_001))
        assertEquals(AreaState.SAVING, judge(BaseMap.TOPO, 900, 1000, true, 850, 50_000_001))
    }

    @Test fun neverCallsAnEmptyAreaSaved() {
        assertEquals(AreaState.STOPPED, judge(BaseMap.TOPO, 0, 0, true, 0, 0))
        assertEquals(AreaState.SAVING, judge(BaseMap.TOPO, 0, 1, false, 0, 0))
        assertEquals(AreaState.SAVING, judge(BaseMap.TOPO, 5, 5, false, 5, 10))
        assertEquals(AreaState.SAVED, judge(BaseMap.TOPO, 5, 5, true, 5, 10))
    }

    @Test fun rasterZoomIsOneLower() {
        assertEquals(15.0, BaseMap.TOPO.regionZoom(Detail.HIGH), 0.0)
        assertEquals(14.0, BaseMap.STREETS.regionZoom(Detail.HIGH), 0.0)
    }

    @Test fun savedTilesMayBeShownWhenStale() {
        assertEquals("public, max-age=60", usableOffline("public, must-revalidate, max-age=60"))
        assertNull(usableOffline("no-cache"))
        assertNull(usableOffline(null))
    }

    @Test fun names() {
        assertEquals("Area 1", nextName(emptyList()))
        assertEquals("Area 2", nextName(listOf("Area 1", "Area 3")))
        assertEquals("under 1 MB", megabytes(400_000))
        assertEquals("13 MB", megabytes(12_300_000))
    }

    /** What's saved must be what's shown: same addresses in the app's style and in the file the download reads. */
    @Test fun hostedStylesMatchTheApp() {
        val dir = listOf(File("../map"), File("map")).first { it.isDirectory }
        for (m in BaseMap.entries) {
            assertEquals("Write styleJson($m, false) to map/${m.fileName()}", styleJson(m, false), File(dir, m.fileName()).readText().trim())
            val tiles = Regex("\"tiles\":\\[\"([^\"]+)\"]")
            val glyphs = Regex("\"glyphs\":\"([^\"]+)\"")
            val night = styleJson(m, true)
            assertEquals(tiles.find(styleJson(m, false))!!.value, tiles.find(night)!!.value)
            assertEquals(glyphs.find(styleJson(m, false))?.value, glyphs.find(night)?.value)
            assertFalse("Sprites would have to be saved too", night.contains("sprite"))
        }
        assertEquals(1, Regex("\"text-font\":(\\[[^]]*])").findAll(styleJson(BaseMap.STREETS, true)).map { it.value }.toSet().size)
    }
}
