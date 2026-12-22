package com.michael.roam.engine

import com.michael.roam.model.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RulesTest {
    private val t0 = 1_790_000_000_000L
    private fun fix(metersNorth: Double, accuracy: Float? = 5f, time: Long = t0) = Fix(GeoPoint(34.0 + metersNorth / 111_195.0, -77.0), time, accuracy)

    @Test fun `distance and time must both pass`() {
        val p = PositionPacer()
        assertTrue(p.due(fix(0.0), LocationPace.NORMAL, t0))
        p.sent(fix(0.0), t0)
        assertFalse("far but soon", p.due(fix(500.0), LocationPace.NORMAL, t0 + 59 * SECOND))
        assertFalse("late but near", p.due(fix(20.0), LocationPace.NORMAL, t0 + 5 * MINUTE))
        assertTrue(p.due(fix(30.0), LocationPace.NORMAL, t0 + 60 * SECOND))
        assertFalse(p.due(fix(30.0), LocationPace.SAVER, t0 + 5 * MINUTE))
        assertTrue("keepalive", p.due(fix(0.0), LocationPace.SAVER, t0 + 15 * MINUTE))
        assertTrue("clock moved back", p.due(fix(0.0), LocationPace.NORMAL, t0 - HOUR))
    }

    @Test fun `vague fixes stay home`() {
        val p = PositionPacer()
        assertFalse(p.due(fix(0.0, 101f), LocationPace.CLOSE, t0))
        p.sent(fix(0.0), t0)
        assertFalse("within its own error", p.due(fix(50.0, 80f), LocationPace.CLOSE, t0 + 5 * MINUTE))
        assertTrue(p.due(fix(90.0, 80f), LocationPace.CLOSE, t0 + 5 * MINUTE))
    }

    @Test fun `the sharing switch only yields to my own sos`() {
        for (why in Why.entries) for (sos in listOf(true, false)) {
            assertEquals(why == Why.SOS && sos, mayTransmitPosition(why, sharing = false, sosActive = sos))
        }
        assertFalse(mayTransmitPosition(Why.SOS, sharing = true, sosActive = false))
        assertTrue(mayTransmitPosition(Why.ROUTINE, sharing = true, sosActive = false))
    }

    @Test fun `the radio's own reports follow the switch`() {
        assertEquals(0, wantedPrecision(sharing = false, sosActive = false))
        assertEquals(32, wantedPrecision(sharing = true, sosActive = false))
        assertEquals(32, wantedPrecision(sharing = false, sosActive = true))
    }

    @Test fun `one answer per 30 seconds`() {
        val a = AnswerLimiter()
        assertTrue(a.allow(t0)); assertFalse(a.allow(t0 + 29 * SECOND)); assertTrue(a.allow(t0 + 30 * SECOND))
    }

    @Test fun `absurd radio clocks lose to the phone`() {
        assertEquals(t0, messageTime(null, t0))
        assertEquals(t0, messageTime(0, t0))
        assertEquals(t0, messageTime(90_000, t0))
        assertEquals(t0, messageTime(t0 + HOUR, t0))
        assertEquals(t0, messageTime(t0 + SECOND, t0))
        assertEquals(t0 - HOUR, messageTime(t0 - HOUR, t0))
    }

    @Test fun `delivery is never taken back`() {
        for (a in Delivery.entries) for (b in Delivery.entries) for (c in Delivery.entries) {
            val ab = DeliveryRules.merge(a, b)
            assertEquals("order of reports doesn't matter", DeliveryRules.merge(ab, c), DeliveryRules.merge(DeliveryRules.merge(a, c), b))
        }
        assertEquals(Delivery.DELIVERED, DeliveryRules.merge(Delivery.DELIVERED, Delivery.RELAYED))
        assertEquals(Delivery.RELAYED, DeliveryRules.merge(Delivery.RELAYED, Delivery.FAILED))
        assertEquals(Delivery.DELIVERED, DeliveryRules.merge(Delivery.FAILED, Delivery.DELIVERED))
        assertEquals(Delivery.SENT, DeliveryRules.onFailed(group = true, heardNoRelay = true))
        assertEquals(Delivery.FAILED, DeliveryRules.onFailed(group = false, heardNoRelay = true))
        assertEquals(Delivery.FAILED, DeliveryRules.onFailed(group = true, heardNoRelay = false))
    }

    /** Send times when nothing else happens, in seconds after the first. */
    private fun sends(relayedAfter: Int?): List<Long> {
        var sos = MySos(t0)
        var now = t0
        val out = mutableListOf<Long>()
        while (true) {
            now = maxOf(now, SosPlan.nextAt(sos, t0, now) ?: return out)
            out += (now - t0) / SECOND
            sos = sos.copy(lastSentMs = now, timesSent = sos.timesSent + 1)
            if (sos.timesSent == relayedAfter) sos = sos.copy(relayed = true)
        }
    }

    @Test fun `sos schedule`() {
        val alone = sends(null)
        assertEquals(listOf(0L, 30L, 60L), alone.take(3))
        assertEquals(120, alone.size)
        assertTrue(alone.last() < 3600)
        val heard = sends(2)
        assertEquals(listOf(0L, 30L, 150L, 270L), heard.take(4))
        assertTrue(heard.last() in 3400L..3750L)
        assertEquals("never sent: due however long ago it was pressed", t0 + 9 * HOUR, SosPlan.nextAt(MySos(t0), null, t0 + 9 * HOUR))
    }

    @Test fun `repeated sos is one sos`() {
        val b = SosBook()
        val here = GeoPoint(34.0, -77.0)
        assertEquals(SosBook.Result.RAISED, b.incoming(7, "Ana", null, t0, t0))
        b.change(7) { it.copy(silenced = true) }
        assertEquals(SosBook.Result.UPDATED, b.incoming(7, "Ana", here, t0 + 9 * MINUTE, t0 + 9 * MINUTE))
        assertEquals(here, b[7]?.fix?.point)
        assertTrue("silenced stays silenced", b[7]!!.silenced)
        assertEquals(t0, b[7]!!.startedMs)
        assertEquals(SosBook.Result.RAISED, b.incoming(7, "Ana", null, t0 + 20 * MINUTE, t0 + 20 * MINUTE))
        assertFalse(b[7]!!.silenced)
        assertEquals("the place isn't forgotten", here, b[7]?.fix?.point)
        assertEquals(1, b.list.size)
    }

    @Test fun `closed and ended calls stay down, new ones never do`() {
        val b = SosBook()
        fun call(minute: Int, number: Long?) = (t0 + minute * MINUTE).let { b.incoming(7, "Ana", null, it, it, number) }
        assertEquals(SosBook.Result.RAISED, call(0, 1))
        b.close(7)
        for (i in 1..90) assertEquals(SosBook.Result.IGNORED, call(i, 1))
        assertEquals("a new call right after", SosBook.Result.RAISED, call(90, 2))
        b.change(7) { it.copy(silenced = true) }
        assertEquals("the same call after a long gap", SosBook.Result.UPDATED, call(120, 2))
        assertTrue(b[7]!!.silenced)
        assertEquals("another call while one is open", SosBook.Result.RAISED, call(121, 3))
        assertFalse(b[7]!!.silenced)
        b.safe(7, t0 + 122 * MINUTE)
        assertEquals("an echo", SosBook.Result.IGNORED, call(123, 3))
        val again = SosBook(emptyList(), b.closed, b.calls)
        assertEquals("remembered", SosBook.Result.IGNORED, again.incoming(7, "Ana", null, t0, t0, 3))
        assertEquals("no number to go by", SosBook.Result.RAISED, call(124, null))
        b.close(7)
        assertEquals(SosBook.Result.RAISED, call(125, null))
        b.safe(7, t0 + 126 * MINUTE)
        assertEquals(SosBook.Result.IGNORED, call(126, null))
        assertTrue("found hours later: shown, not sounded", SosBook().run { incoming(7, "Ana", null, t0, t0 + 7 * HOUR); this[7]!!.silenced })
    }

    @Test fun `the position after an sos carries its true age`() {
        val b = SosBook()
        b.incoming(7, "Ana", GeoPoint(34.0, -77.0), t0, t0)
        assertTrue(b.position(7, fix(0.0, time = t0 - HOUR)))
        assertEquals(t0 - HOUR, b[7]?.fix?.timeMs)
        assertFalse(b.position(7, fix(0.0, time = t0 - 2 * HOUR)))
        assertFalse(b.position(8, fix(0.0)))
    }

    @Test fun `same person is offered once per pair`() {
        val old = Member(1, "Ana", userId = 5, lastHeardMs = 10)
        val new = Member(2, "Ana", userId = 5, lastHeardMs = 20)
        val other = Member(3, "Bo", userId = 6, lastHeardMs = 5)
        assertEquals(old to new, findSamePerson(listOf(old, new, other), new, emptySet()))
        assertNull(findSamePerson(listOf(old, new, other), new, setOf(1L to 2L)))
        assertNull(findSamePerson(listOf(old, new, other), other, emptySet()))
        assertNull(findSamePerson(listOf(old, new.copy(userId = null)), new.copy(userId = null), emptySet()))
    }

    @Test fun `battery warning rearms`() {
        val b = LowBattery()
        assertNull(b.step(null, false)); assertNull(b.step(16, false))
        assertEquals(true, b.step(15, false)); assertNull(b.step(14, false)); assertNull(b.step(20, false)); assertNull(b.step(14, false))
        assertEquals(false, b.step(26, true)); assertEquals(true, b.step(10, false))
    }

    @Test fun `place kinds survive the trip through an icon`() {
        for (k in PlaceKind.entries) assertEquals(k, placeKind(k.icon))
        assertEquals(PlaceKind.NOTE, placeKind(0x1F600))
    }
}
