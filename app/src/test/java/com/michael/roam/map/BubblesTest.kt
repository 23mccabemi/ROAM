package com.michael.roam.map

import com.michael.roam.model.*
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BubblesTest {
    private val now = 1_800_000_000_000L
    private val here = GeoPoint(34.2257, -77.9447)
    private fun fix(p: GeoPoint, minAgo: Int = 0) = Fix(p, now - minAgo * 60_000L, 20f)
    private fun member(n: Long, p: GeoPoint? = here, minAgo: Int = 0, heardAgo: Int = minAgo) =
        Member(n, "Person $n", color = n.toInt(), fix = p?.let { fix(it, minAgo) }, lastHeardMs = now - heardAgo * 60_000L)

    /** North up, one screen dp per 1e-5 degrees at zoom 15. */
    private class Flat(override var zoom: Double = 15.0, var x: Double = 0.0, override var bearing: Double = 0.0) : Projector {
        val dp get() = 1e5 * Math.pow(2.0, zoom - 15)
        override fun project(geo: DoubleArray, out: DoubleArray) {
            for (i in geo.indices step 2) { out[i] = (geo[i + 1] + 77.9447) * dp + 200 + x; out[i + 1] = -(geo[i] - 34.2257) * dp + 400 }
        }
    }
    private fun at(x: Double, y: Double) = GeoPoint(34.2257 - y * 1e-5, -77.9447 + x * 1e-5)

    private class Solved(val n: Int, val tipX: FloatArray, val tipY: FloatArray, val rest: FloatArray, val radius: FloatArray, val ox: FloatArray, val oy: FloatArray) {
        fun x(i: Int) = tipX[i] + ox[i]
        fun y(i: Int) = tipY[i] - rest[i] + oy[i]
        fun tail(i: Int) = hypot(ox[i], oy[i] - rest[i])
        /** The least air between any two circles. Negative when they overlap. */
        fun air() = (0 until n).flatMap { i -> (0 until i).map { j -> hypot(x(i) - x(j), y(i) - y(j)) - radius[i] - radius[j] } }.minOrNull() ?: 99f
    }

    private fun solved(tips: List<Pair<Double, Double>>, kinds: List<Kind> = tips.map { Kind.PERSON }): Solved {
        val n = tips.size
        val s = Solved(n, FloatArray(n) { tips[it].first.toFloat() }, FloatArray(n) { tips[it].second.toFloat() }, FloatArray(n) { rest(kinds[it]) }, FloatArray(n) { radius(kinds[it]) + RIM }, FloatArray(n), FloatArray(n))
        solve(n, s.tipX, s.tipY, s.radius, s.rest, FloatArray(n) { weightOf(kinds[it]) }, s.ox, s.oy)
        return s
    }

    @Test fun aloneStandsUpright() {
        val s = solved(listOf(0.0 to 0.0, 300.0 to 0.0))
        assertTrue(s.ox.all { it == 0f } && s.oy.all { it == 0f })
    }

    @Test fun noOverlap() {
        for (n in 2..8) assertTrue("$n in one spot: ${solved(List(n) { 0.0 to 0.0 }).air()}", solved(List(n) { 0.0 to 0.0 }).air() > 0)
        for (n in 2..8) solved(List(n) { 0.0 to it * 9.0 }).let { assertTrue("$n in a column: ${it.air()}", it.air() > 0) }
        for (n in 2..8) solved(List(n) { it * 9.0 to 0.0 }).let { assertTrue("$n in a row: ${it.air()}", it.air() > 0) }
        val random = Random(4)
        repeat(300) { k ->
            val n = random.nextInt(2, 8)
            val s = solved(List(n) { random.nextDouble(60.0) to random.nextDouble(60.0) }, List(n) { if (random.nextInt(4) == 0) Kind.PLACE else Kind.PERSON })
            assertTrue("crowd $k of $n: ${s.air()}", s.air() > 0)
        }
    }

    @Test fun thirtyPeopleAtAFestival() {
        val random = Random(7)
        val tips = List(30) { random.nextDouble(380.0) to random.nextDouble(600.0) }
        val s = solved(tips)
        assertTrue("${s.air()}", s.air() > 0)
        val begin = System.nanoTime()
        repeat(200) { solved(tips) }
        val ms = (System.nanoTime() - begin) / 200 / 1e6
        assertTrue("$ms ms", ms < 8)
    }

    @Test fun tailsKeepTheirLength() {
        val random = Random(9)
        repeat(200) {
            val s = solved(List(30) { random.nextDouble(200.0) to random.nextDouble(200.0) })
            for (i in 0 until s.n) assertTrue("${s.tail(i)}", s.tail(i) in rest(Kind.PERSON) - 0.01f..MAX_TAIL + 0.01f)
        }
    }

    @Test fun sameEveryTime() {
        val tips = List(7) { it * 3.0 to it * 2.0 }
        val a = solved(tips); val b = solved(tips)
        assertTrue(a.ox.contentEquals(b.ox) && a.oy.contentEquals(b.oy))
    }

    @Test fun aPlaceMovesMoreThanAPerson() {
        val s = solved(listOf(0.0 to 0.0, 10.0 to 0.0), listOf(Kind.PERSON, Kind.PLACE))
        assertTrue(s.air() > 0)
        assertTrue("${s.ox[0]} against ${s.ox[1]}", abs(s.ox[1]) > 2 * abs(s.ox[0]))
    }

    @Test fun tailIsWeldedAndEven() {
        val t = FloatArray(6)
        for (deg in 0..350 step 25) {
            val a = Math.toRadians(deg.toDouble())
            tail((60 * cos(a)).toFloat(), (60 * sin(a)).toFloat(), 26f, t)
            assertEquals(hypot(t[0] - t[4], t[1] - t[5]), hypot(t[2] - t[4], t[3] - t[5]), 0.01f)
            assertTrue("base under the circle", hypot(t[0], t[1]) < 26 && hypot(t[2], t[3]) < 26)
            assertEquals(60f, hypot(t[4], t[5]), 0.01f)
        }
    }

    @Test fun springsSettleAndTheTipStays() {
        val f = BubbleField()
        val p = Flat()
        fun show(a: GeoPoint, b: GeoPoint) = f.show(bubbles(Me(), listOf(member(1, a), member(2, b)), emptyList(), emptyList(), emptySet(), null, now), null, false, now)
        show(at(0.0, 0.0), at(300.0, 0.0)); f.place(p)
        rest(f)
        show(at(0.0, 0.0), at(10.0, 0.0)); f.place(p)
        assertTrue(f.moving)
        val from = f.drawn.map { it.armX }
        var furthest = 0f
        var steps = 0
        while (f.moving) {
            f.step(1 / 60f); f.place(p); steps++
            for (b in f.drawn) {
                assertTrue("never shorter than at rest", hypot(b.armX, b.armY) >= rest(Kind.PERSON) - 0.01f)
                assertEquals(if (b.b.id == 1L) 200f else 210f, b.tipX, 0.01f)
                furthest = maxOf(furthest, abs(b.armX))
            }
            assertTrue("still moving", steps < 150)
        }
        assertNotEquals(from, f.drawn.map { it.armX })
        val (a, b) = f.drawn
        assertTrue(hypot(a.x - b.x, a.y - b.y) > 2 * (PERSON_R + RIM))
        assertTrue("a soft spring goes a little too far first", furthest > abs(a.armX))
    }

    private fun rest(f: BubbleField): Int { var n = 0; while (f.restless) { f.step(1 / 60f); n++; check(n < 2000) }; return n }

    @Test fun growsInOnce() {
        val f = BubbleField(); val p = Flat()
        val list = bubbles(Me(), listOf(member(1)), emptyList(), emptyList(), emptySet(), null, now)
        f.show(list, null, false, now); f.place(p)
        assertEquals(0.6f, f.drawn.single().scale, 0f)
        rest(f)
        assertEquals(1f, f.drawn.single().scale, 0f)
        assertFalse(f.show(list, null, false, now)); f.place(p)
        assertFalse(f.moving)
        // Sliding the camera moves the bubble without waking anything.
        p.x = 50.0; f.place(p)
        assertFalse(f.moving)
        assertEquals(250f, f.drawn.single().tipX, 0.01f)
    }

    @Test fun stillShowsTheEnd() {
        val f = BubbleField()
        f.show(bubbles(Me(fix = fix(here)), listOf(member(1), member(2)), emptyList(), listOf(CrewSos(1, "Person 1", now, now, null)), setOf(2), 2, now), 90f, true, now)
        f.place(Flat())
        assertFalse(f.moving)
        assertEquals(90f, f.facing, 0f)
        assertEquals(1.15f, f.drawn.last().scale, 0f)
        f.sent(GROUP)
        assertFalse(f.moving)
    }

    @Test fun beamTakesTheShortWay() {
        assertEquals(20f, turn(350f, 10f), 0.01f)
        assertEquals(-20f, turn(10f, 350f), 0.01f)
        assertEquals(-180f, turn(0f, 180f), 0.01f)
        assertEquals(5f, turn(-3f, 722f), 0.01f)
        val f = BubbleField()
        val list = bubbles(Me(fix = fix(here)), emptyList(), emptyList(), emptyList(), emptySet(), null, now)
        f.show(list, 350f, false, now); f.place(Flat()); rest(f)
        f.show(list, 10f, false, now)
        while (f.moving) { f.step(1 / 60f); assertTrue("${f.facing}", f.facing >= 349.9 || f.facing <= 10.1) }
        assertEquals(10f, f.facing, 0f)
        assertFalse("a twitch isn't worth a frame", f.show(list, 11f, false, now))
        assertTrue(f.show(list, null, false, now))
        assertTrue(f.facing.isNaN())
    }

    @Test fun tapsGoToWhereTheBubbleIs() {
        val f = BubbleField(); val p = Flat()
        f.show(bubbles(Me(), listOf(member(1), member(2)), listOf(Place(-7, PlaceKind.CAMP, "Camp", at(120.0, 0.0), 1, "A", now)), emptyList(), emptySet(), null, now), null, true, now)
        f.place(p)
        for (b in f.drawn) assertEquals(b.b.key, f.pick(b.x, b.y)!!.b.key)
        val camp = f.drawn.first()
        assertEquals("places lie lowest", Kind.PLACE, camp.b.kind)
        assertEquals("a small bubble still has a full target", camp, f.pick(camp.x, camp.y + 23))
        assertNull("the tip isn't the bubble", f.pick(200f, 400f))
        assertNull(f.pick(20f, 20f))
        // Two bubbles that couldn't part: the upper one is what the finger sees.
        f.drawn[1].armX = 0f; f.drawn[1].armY = -41f; f.drawn[2].armX = 6f; f.drawn[2].armY = -41f
        assertEquals(f.drawn[2], f.pick(200f, 359f))
    }

    @Test fun aCrowdBecomesOneBubble() {
        val f = BubbleField(); val p = Flat()
        fun show(n: Int, selected: Long? = null, unread: Set<Long> = emptySet()) =
            f.show(bubbles(Me(fix = fix(here)), (1L..n).map { member(it, at(it.toDouble(), 0.0)) }, emptyList(), emptyList(), unread, selected, now), null, true, now)
        show(8); f.place(p)
        assertEquals("eight still fit", 9, f.drawn.size)
        show(12); f.place(p)
        assertEquals(listOf(Kind.GROUP, Kind.ME), f.drawn.map { it.b.kind })
        assertEquals("12", f.drawn[0].b.letters)
        assertEquals(12, f.drawn[0].members.size)
        assertEquals(206.5f, f.drawn[0].tipX, 0.01f)
        show(12, selected = 3, unread = setOf(5)); f.place(p)
        assertEquals("the chosen one stays visible", listOf("11", "?", "P3"), f.drawn.map { it.b.letters.ifEmpty { "?" } })
        assertTrue(f.drawn[0].b.unread)
        p.zoom = 20.0; f.place(p)
        assertEquals(13, f.drawn.size)
    }

    @Test fun ringsAndFlights() {
        val f = BubbleField(); val p = Flat()
        fun show(heardAgo: Long) = f.show(bubbles(Me(fix = fix(here)), listOf(member(1, at(200.0, 0.0)).copy(lastHeardMs = now - heardAgo), member(2, at(-200.0, 0.0))), emptyList(), emptyList(), emptySet(), null, now), null, false, now)
        fun body(key: String) = f.drawn.first { it.b.key == key }
        show(600_000); f.place(p); rest(f)
        show(2_000); f.place(p)
        assertTrue(body("p1").ring == 0f && !body("p1").ringOut && body("p2").ring < 0)
        rest(f)
        f.sent(2)
        assertTrue(body("me").ringOut && f.moving)
        assertEquals(listOf("p2"), f.drawn.filter { f.isFor(0, it) }.map { it.b.key })
        f.step(0.1f)
        assertTrue(f.progress(0) in 0.2f..0.35f)
        rest(f)
        assertEquals(-1f, f.progress(0), 0f)
        f.sent(GROUP)
        assertEquals(setOf("p1", "p2"), f.drawn.filter { f.isFor(0, it) }.map { it.b.key }.toSet())
    }

    @Test fun whatEachBubbleSays() {
        val list = bubbles(
            Me("Michael", 3, fix = fix(here)),
            listOf(member(1), member(2, minAgo = 45, heardAgo = 12), member(3, null), member(4, minAgo = 50, heardAgo = 50)),
            listOf(Place(9, PlaceKind.MEET, " ", here, 1, "Ana", now)), listOf(CrewSos(4, "Person 4", now, now, null), CrewSos(8, "Theo", now, now, fix(here))), setOf(2), null, now,
        ).associateBy { it.key }
        assertEquals(setOf("me", "p1", "p2", "p4", "p8", "m9"), list.keys)
        assertEquals("Person 1, last heard just now", list["p1"]!!.words)
        assertEquals("Person 2, last heard 12 min ago, unread message", list["p2"]!!.words)
        assertTrue(list["p2"]!!.faint && list["p2"]!!.health == Freshness.AGING)
        assertTrue("an SOS is never faint", list["p4"]!!.let { it.sos && !it.faint })
        assertEquals("Theo, needs help, last heard just now", list["p8"]!!.words)
        assertEquals("Meeting point", list["m9"]!!.words)
        assertEquals("M", list["me"]!!.letters)
        assertEquals("Bartholomew the…", shortName("Bartholomew the Third"))
        assertEquals("No name", shortName(" "))
    }

    @Test fun someoneWhoWasWalkingFadesSooner() {
        fun one(minAgo: Int, moving: Boolean, selected: Long? = null) =
            bubbles(Me(), listOf(member(1, here, minAgo).copy(moving = moving)), emptyList(), emptyList(), emptySet(), selected, now).single()
        assertEquals(false, one(7, false).faint)
        assertEquals(true, one(7, true).faint)
        assertEquals(false, one(3, true).faint)
        assertEquals("a circle only for whoever is looked at", null, one(1, false).accuracyM)
        assertEquals(20f, one(1, false, selected = 1).accuracyM)
    }
}
