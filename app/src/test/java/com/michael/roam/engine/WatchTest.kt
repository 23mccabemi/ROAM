package com.michael.roam.engine

import com.michael.roam.model.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchTest {
    private val t0 = 1_790_000_000_000L
    private val home = GeoPoint(34.05, -77.9)
    private fun north(m: Double) = GeoPoint(home.lat + m / 111_195, home.lon)
    private fun fix(m: Double, at: Long, acc: Float? = 8f) = Fix(north(m), at, acc)

    @Test fun `moving is judged from two positions`() {
        assertNull(wasMoving(null, fix(0.0, t0)))
        assertEquals(true, wasMoving(fix(0.0, t0), fix(60.0, t0 + MINUTE)))
        assertEquals(false, wasMoving(fix(0.0, t0), fix(6.0, t0 + MINUTE)))
        assertEquals("inside the error", false, wasMoving(fix(0.0, t0, 50f), fix(45.0, t0 + MINUTE, 50f)))
        assertNull("too long ago to say", wasMoving(fix(0.0, t0), fix(900.0, t0 + HOUR)))
        assertEquals("still in the same place an hour later", false, wasMoving(fix(0.0, t0), fix(5.0, t0 + HOUR)))
        assertNull(wasMoving(fix(0.0, t0), fix(60.0, t0 + SECOND)))
    }

    @Test fun `find asks at once, unless the position is brand new`() {
        assertTrue(FindPlan(1).due(t0, fix(0.0, t0), null))
        assertTrue(FindPlan(1).due(t0, fix(0.0, t0), fix(50.0, t0 - MINUTE)))
        assertFalse(FindPlan(1).due(t0, fix(0.0, t0), fix(50.0, t0 - 10 * SECOND)))
    }

    @Test fun `find keeps asking while someone moves, with a gap`() {
        val p = FindPlan(1)
        p.asked(t0, fix(0.0, t0))
        val them = fix(200.0, t0 + 5 * SECOND)
        assertEquals(FindStep.ASKING, p.step(t0 + SECOND, null, null))
        p.heard(true)
        assertEquals(FindStep.FRESH, p.step(t0 + 6 * SECOND, fix(0.0, t0), them))
        assertFalse(p.due(t0 + 44 * SECOND, fix(0.0, t0), them))
        assertTrue(p.due(t0 + 45 * SECOND, fix(0.0, t0), them))
    }

    @Test fun `find is silent while both stand still, and starts again when I walk`() {
        val p = FindPlan(1)
        p.asked(t0, fix(0.0, t0))
        p.heard(false)
        val them = fix(200.0, t0)
        assertEquals(FindStep.STILL, p.step(t0 + 5 * MINUTE, fix(3.0, t0), them))
        assertFalse(p.due(t0 + 5 * MINUTE, fix(3.0, t0), them))
        assertTrue(p.due(t0 + 5 * MINUTE, fix(40.0, t0), them))
        assertTrue("their regular position was missed", p.due(t0 + 17 * MINUTE, fix(3.0, t0), them))
    }

    @Test fun `find backs off without an answer`() {
        val p = FindPlan(1)
        var asks = 0
        var now = t0
        while (now < t0 + HOUR) {
            p.step(now, null, null)
            if (p.due(now, null, null)) { asks++; p.asked(now, null) }
            now += 5 * SECOND
        }
        assertTrue("$asks", asks in 8..12)
        assertEquals(FindPlan.MAX_GAP_MS, p.gap)
        p.heard(null)
        assertEquals(FindPlan.GAP_MS, p.gap)
    }

    @Test fun `a check-in reads the same from the text as from the packet`() {
        for (id in listOf(1, 0x2a, 4095)) assertEquals(id, CheckText.idOf(CheckText.ask(id)))
        assertNull(CheckText.idOf("Everyone OK?"))
        assertTrue(CheckText.ask(4095).toByteArray().size < 60)
    }

    @Test fun `only a plain yes is a yes`() {
        listOf("ok", "OK!", "Okay.", "I'm ok", "I\u2019m good", "yep", "👍", "👍🏽", "all good").forEach { assertTrue(it, CheckText.isYes(it)) }
        listOf("not ok", "ok but my foot hurts", "no", "where are you", "", "okra", "I'm not good").forEach { assertFalse(it, CheckText.isYes(it)) }
    }

    private fun member(node: Long, m: Double, at: Long, heard: Long = at, moving: Boolean = false, acc: Float? = 8f) =
        Member(node, "P$node", fix = fix(m, at, acc), lastHeardMs = heard, moving = moving)

    /** Runs the watch every 5 seconds and collects who was named. */
    private fun ApartWatch.run(from: Long, to: Long, far: Int = 0, quiet: Int = 0, listening: Long? = t0, who: (Long) -> Member): List<String> {
        val out = mutableListOf<String>()
        var now = from
        while (now < to) {
            val a = step(now, fix(0.0, now), listOf(who(now)), far, quiet, listening)
            a.far.forEach { out += "far ${it.first.name}" }; a.quiet.forEach { out += "quiet ${it.first.name}" }
            now += 5 * SECOND
        }
        return out
    }

    @Test fun `far is said once, after they were near`() {
        val w = ApartWatch()
        assertEquals(emptyList<String>(), w.run(t0, t0 + MINUTE, far = 300) { member(1, 100.0, it) })
        assertEquals(listOf("far P1"), w.run(t0 + MINUTE, t0 + 20 * MINUTE, far = 300) { member(1, 500.0, it) })
        assertEquals(emptyList<String>(), w.run(t0 + 20 * MINUTE, t0 + 21 * MINUTE, far = 300) { member(1, 100.0, it) })
        assertEquals(listOf("far P1"), w.run(t0 + 21 * MINUTE, t0 + 30 * MINUTE, far = 300) { member(1, 500.0, it) })
    }

    @Test fun `going back and forth over the line doesn't nag`() {
        val w = ApartWatch()
        val said = w.run(t0, t0 + 14 * MINUTE, far = 300) { member(1, if ((it - t0) / MINUTE % 2 == 0L) 100.0 else 500.0, it) }
        assertEquals(1, said.size)
    }

    @Test fun `far needs positions that can prove it`() {
        fun after(who: (Long) -> Member): List<String> { val w = ApartWatch(); w.run(t0, t0 + MINUTE, far = 300) { member(1, 100.0, it) }; return w.run(t0 + MINUTE, t0 + 10 * MINUTE, far = 300, who = who) }
        assertEquals("inside the error", 0, after { member(1, 340.0, it, acc = 60f) }.size)
        assertEquals("too old", 0, after { member(1, 500.0, it - 20 * MINUTE) }.size)
        assertEquals("one bad position", 0, ApartWatch().let { w -> w.run(t0, t0 + 10 * MINUTE, far = 300) { member(1, if (it == t0 + 5 * MINUTE) 5000.0 else 100.0, it) } }.size)
        assertEquals("never near", 0, ApartWatch().run(t0, t0 + 10 * MINUTE, far = 300) { member(1, 5000.0, it) }.size)
    }

    @Test fun `quiet is said once per silence`() {
        val w = ApartWatch()
        assertEquals(listOf("quiet P1"), w.run(t0, t0 + 2 * HOUR, quiet = 30) { member(1, 0.0, t0) })
        assertEquals(listOf("quiet P1"), w.run(t0 + 2 * HOUR, t0 + 4 * HOUR, quiet = 30) { member(1, 0.0, t0 + 2 * HOUR) })
        assertEquals("not heard since the watch began", 0, ApartWatch().run(t0, t0 + HOUR, quiet = 30) { member(1, 0.0, t0 - 5 * HOUR) }.size)
    }

    @Test fun `my own radio being away isn't their silence`() {
        val w = ApartWatch()
        assertEquals(0, w.run(t0, t0 + 20 * MINUTE, quiet = 30) { member(1, 0.0, t0) }.size)
        assertEquals(0, w.run(t0 + 20 * MINUTE, t0 + HOUR, quiet = 30, listening = null) { member(1, 0.0, t0) }.size)
        val back = t0 + HOUR
        assertEquals(0, w.run(back, back + 29 * MINUTE, quiet = 30, listening = back) { member(1, 0.0, t0) }.size)
        assertEquals(1, w.run(back + 29 * MINUTE, back + 40 * MINUTE, quiet = 30, listening = back) { member(1, 0.0, t0) }.size)
        assertEquals("said already, and the radio came back again", 0, w.run(back + HOUR, back + 3 * HOUR, quiet = 30, listening = back + HOUR) { member(1, 0.0, t0) }.size)
    }

    @Test fun `range squares add up and forget the oldest`() {
        val log = ReachLog(emptyList())
        val a = log.mark(north(0.0), true, t0)!!
        assertEquals(Reach.GOOD, a.reach)
        assertTrue(metersBetween(a.point, north(0.0)) < 20)
        assertNull("the same minute", log.mark(north(0.0), true, t0 + SECOND))
        assertEquals(Reach.MIXED, log.mark(north(0.0), false, t0 + 2 * SECOND)?.reach)
        assertEquals(Reach.NONE, log.mark(north(100.0), false, t0)?.reach)
        assertEquals(2, log.list.size)
        for (i in 1..ReachLog.MAX) log.mark(north(1000.0 + i * 30), true, t0 + MINUTE + i)
        assertEquals(ReachLog.MAX, log.list.size)
        assertFalse(log.list.any { it.id == a.id && it.none == 0 })
        assertNotEquals(null, log.dropped)
    }

    @Test fun `range squares are square anywhere`() {
        for (lat in listOf(-60.0, 0.0, 34.0, 65.0)) for (lon in listOf(-179.9, -77.9, 0.1, 120.0)) {
            val p = GeoPoint(lat, lon)
            val middle = ReachLog.cellMiddle(p)
            assertEquals(ReachLog.cellId(p), ReachLog.cellId(middle))
            assertTrue(metersBetween(p, middle) < 19)
        }
    }
}
