package com.michael.roam.map

import com.michael.roam.model.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OverlayTest {
    private val now = 1_800_000_000_000L
    private val here = GeoPoint(34.2257, -77.9447)
    private fun fix(p: GeoPoint, minAgo: Int = 0) = Fix(p, now - minAgo * 60_000L, 20f)
    private fun member(n: Long, name: String, p: GeoPoint?, minAgo: Int = 0) = Member(n, name, fix = p?.let { fix(it, minAgo) })
    private fun draw(members: List<Member>, sos: List<CrewSos> = emptyList(), places: List<Place> = emptyList(), me: Me = Me()) = overlay(me, members, places, sos, 14.0, now)

    @Test fun jsonIsEscaped() {
        assertEquals("\"a\\\"b\\\\c\\u000ad\"", quote("a\"b\\c\nd"))
        assertEquals("\"?x\"", quote("\uD83Dx"))
        assertEquals("\"\uD83C\uDFD5\"", quote("\uD83C\uDFD5"))
        val j = GeoJson().apply { point(GeoPoint(1.5, -2.25), "n" to 3, "s" to "x\"y") }.toString()
        assertEquals("""{"type":"FeatureCollection","features":[{"type":"Feature","geometry":{"type":"Point","coordinates":[-2.2500000,1.5000000]},"properties":{"n":3,"s":"x\"y"}}]}""", j)
        assertEquals("""{"type":"FeatureCollection","features":[]}""", GeoJson().toString())
    }

    @Test fun onlyOldPositionsShowTheirAge() {
        val o = draw(listOf(member(1, "Ana", here), member(2, "Dev", GeoPoint(34.3, -77.9), 12), member(3, "Luis", GeoPoint(34.1, -77.8), 45), member(4, "Theo", null)))
        val labels = o.art.filterIsInstance<Art.Label>().associate { it.name to it.age }
        assertEquals(mapOf("Ana" to null, "Dev" to null, "Luis" to "45 min ago"), labels)
        assertEquals(setOf(Freshness.FRESH, Freshness.AGING, Freshness.OLD), o.art.filterIsInstance<Art.Person>().map { it.freshness }.toSet())
        assertEquals(Target.Person(3), o.targets["p3"])
    }

    @Test fun sosReplacesThePin() {
        val ana = member(1, "Ana", here, 8)
        val o = draw(listOf(ana), listOf(CrewSos(1, "Ana", now, now, null)))
        assertTrue(o.sosShown)
        assertFalse(o.targets.containsKey("p1"))
        assertEquals(Target.Person(1), o.targets["s1"])
        assertTrue(Art.Label("Ana", "8 min ago") in o.art)
        // Nowhere to draw it, so nothing is made up.
        assertFalse(draw(emptyList(), listOf(CrewSos(1, "Ana", now, now, null))).sosShown)
    }

    @Test fun crowdBecomesOneTap() {
        val o = draw((1L..8L).map { member(it, "P$it", here) })
        assertTrue(Art.Count(8) in o.art)
        assertEquals(8, (o.targets.values.single() as Target.Group).points.size)
    }

    @Test fun meAndPlaces() {
        val o = draw(emptyList(), me = Me(fix = fix(here), headingDeg = 90f), places = listOf(Place(-7, PlaceKind.CAMP, "  ", here, 1, "Ana", now)))
        assertTrue(Art.Heading in o.art && Art.MyDot(false) in o.art && Art.Spot(PlaceKind.CAMP) in o.art)
        assertEquals(Target.Spot(-7), o.targets["m-7"])
        assertTrue(o.accuracy.contains("Polygon"))
        // An old position says nothing about which way I'm facing there.
        assertFalse(Art.Heading in draw(emptyList(), me = Me(fix = fix(here, 20), headingDeg = 90f)).art)
    }

    @Test fun longNames() {
        assertEquals("No name", shortName(" "))
        assertEquals("Bartholomew the…", shortName("Bartholomew the Third"))
        assertEquals("Exactly sixteen!", shortName("Exactly sixteen!"))
    }
}
