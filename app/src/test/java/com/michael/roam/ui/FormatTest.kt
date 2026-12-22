package com.michael.roam.ui

import com.michael.roam.model.*
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class FormatTest {
    private val zone = ZoneId.of("America/New_York")
    private fun ms(y: Int, mo: Int, d: Int, h: Int, mi: Int = 0) = LocalDateTime.of(y, mo, d, h, mi).atZone(zone).toInstant().toEpochMilli()
    private val now = ms(2026, 12, 21, 14, 0)
    private val here = GeoPoint(34.0, -77.9)

    @Before fun locale() = Locale.setDefault(Locale.US)

    @Test fun distances() {
        fun ft(m: Double) = distance(m, Units.FEET_MILES).toString()
        fun met(m: Double) = distance(m, Units.METRIC).toString()
        assertEquals("10 ft", ft(0.0))
        assertEquals("330 ft", ft(100.0))
        assertEquals("990 ft", ft(303.0))
        assertEquals("0.19 mi", ft(304.8))
        assertEquals("1.0 mi", ft(1609.344))
        assertEquals("1.0 mi", ft(1602.0))
        assertEquals("10 mi", ft(16_050.0))
        assertEquals("1,243 mi", ft(2_000_000.0))
        assertEquals("5 m", met(0.0))
        assertEquals("85 m", met(86.0))
        assertEquals("990 m", met(994.0))
        assertEquals("1.0 km", met(996.0))
        assertEquals("12 km", met(12_400.0))
    }

    @Test fun haversineMatchesOneMinuteOfLatitude() = assertEquals(1853.2, distanceM(here, GeoPoint(34.0 + 1 / 60.0, -77.9)), 1.0)

    @Test fun directions() {
        assertEquals(0.0, bearingDeg(here, GeoPoint(34.1, -77.9)), 0.01)
        assertEquals(90.0, bearingDeg(here, GeoPoint(34.0, -77.89)), 0.1)
        assertEquals("N", compassShort(359.0)); assertEquals("N", compassShort(22.0)); assertEquals("NE", compassShort(23.0))
        assertEquals("northwest", compassWord(315.0))
        assertEquals(20.0, relativeDeg(10.0, 350.0), 0.0)
        assertEquals(-20.0, relativeDeg(350.0, 10.0), 0.0)
        assertEquals(-180.0, relativeDeg(0.0, 180.0), 0.0)
        assertEquals(-10.0, relativeDeg(-370.0, 0.0), 0.0)
        assertEquals("straight ahead", turnWords(-29.0)); assertEquals("to your right", turnWords(90.0))
        assertEquals("to your left", turnWords(-90.0)); assertEquals("behind you", turnWords(-180.0))
    }

    @Test fun whereNeedsBothEndsAndAdmitsDoubt() {
        val me = Fix(here, now, 5f)
        assertNull(whereIs(null, me, Units.METRIC)); assertNull(whereIs(me, null, Units.METRIC))
        val near = GeoPoint(34.0002, -77.9)
        assertFalse(whereIs(me, Fix(near, now, 5f), Units.METRIC)!!.close)
        assertTrue(whereIs(me, Fix(near, now, 50f), Units.METRIC)!!.close)
        // A useless fix must not turn a mile into "close by".
        assertEquals("1.1 km N", whereIs(me, Fix(GeoPoint(34.01, -77.9), now, 5000f), Units.METRIC)!!.short)
    }

    @Test fun ages() {
        fun a(t: Long) = age(t, now, zone)
        assertEquals("now", a(now + 60_000)); assertEquals("now", a(now - 59_000))
        assertEquals("1 min ago", a(now - 60_000)); assertEquals("59 min ago", a(now - 59 * 60_000))
        assertEquals("13 hr ago", a(ms(2026, 12, 21, 0, 30)))
        assertEquals("yesterday", a(ms(2026, 12, 20, 23, 0)))
        assertEquals("2 hr ago", age(ms(2026, 12, 20, 23, 0), ms(2026, 12, 21, 1, 0), zone))
        assertEquals("3 days ago", a(ms(2026, 12, 18, 20, 0))); assertEquals("Dec 3", a(ms(2026, 12, 3, 9, 0)))
        assertEquals("just now", ageInSentence(now, now, zone))
        assertEquals("20 min", remaining(now + 20 * 60_000, now)); assertEquals("3 hr", remaining(now + 170 * 60_000, now)); assertEquals("7 days", remaining(now + 7 * 24 * 3_600_000L, now))
    }

    @Test fun days() {
        assertEquals("Today", dayLabel(now, now, zone)); assertEquals("Yesterday", dayLabel(ms(2026, 12, 20, 1), now, zone))
        assertEquals("Friday", dayLabel(ms(2026, 12, 18, 1), now, zone)); assertEquals("December 1", dayLabel(ms(2026, 12, 1, 1), now, zone))
        assertEquals("December 1, 2025", dayLabel(ms(2025, 12, 1, 1), now, zone))
        assertEquals("14:00", clockTime(now, true, zone))
    }

    @Test fun bytes() {
        assertEquals(200, utf8Size("é".repeat(100)))
        assertEquals("ab", fitBytes("abcd", 2)); assertEquals("a", fitBytes("aé", 2)); assertEquals("", fitBytes("👍", 3)); assertEquals("👍", fitBytes("👍👍", 7))
        assertNull(roomLeft("a".repeat(160), 200)); assertEquals("About 39 characters left", roomLeft("a".repeat(161), 200))
        assertEquals("About 0 characters left", roomLeft("a".repeat(200), 200)); assertEquals("Too long by about 1 character", roomLeft("a".repeat(201), 200))
    }

    @Test fun names() {
        assertEquals("Ana, Ben and 3 others", joinNames(listOf("Ana", "Ben", "Cy", "Di", "Ed"))); assertEquals("Ana, Ben and Cy", joinNames(listOf("Ana", "Ben", "Cy")))
        assertEquals("AW", initials("ana whitfield")); assertEquals("J", initials(" Jo ")); assertEquals("?", initials("  ")); assertEquals("👍", initials("👍x"))
        assertEquals("911", emergencyNumber("US")); assertEquals("112", emergencyNumber("DE")); assertEquals("112", emergencyNumber(""))
    }

    @Test fun routesSurviveEncoding() {
        val all = listOf(
            Route.Messages, Route.Chat(GROUP), Route.Person(5), Route.You, Route.Mark(null), Route.Mark(GeoPoint(-34.05, -77.9)), Route.PlaceInfo(7), Route.SosSend,
            Route.MySos, Route.SosFrom(9), Route.Group, Route.Radio, Route.Settings, Route.OfflineMaps, Route.About,
        )
        all.forEach { assertEquals(it, Route.decode(it.encode())) }
        listOf("", "thread:", "thread:x", "nope:1", "sos").forEach { assertNull(it, Route.decode(it)) }
    }

    private fun msg(id: Long, from: Long, t: Long, mine: Boolean = false, d: Delivery = Delivery.SENT) = Message(id, id, GROUP, from, "n$from", 0, mine, "x", t, delivery = d)

    @Test fun threadsGroupBySenderAndDay() {
        val rows = threadRows(
            listOf(
                msg(1, 1, ms(2026, 12, 20, 23, 59)), msg(2, 1, ms(2026, 12, 21, 0, 1)), msg(3, 1, ms(2026, 12, 21, 0, 2)),
                msg(4, 2, ms(2026, 12, 21, 0, 3)), msg(5, 2, ms(2026, 12, 21, 0, 30)),
                msg(6, 9, now - 5000, true, Delivery.WAITING), msg(7, 9, now - 4000, true, Delivery.RELAYED), msg(8, 9, now, true),
            ), now, zone,
        )
        assertEquals(listOf("Yesterday", "Today"), rows.filterIsInstance<ThreadRow.Day>().map { it.label })
        val items = rows.filterIsInstance<ThreadRow.Item>()
        assertEquals(listOf(1L, 2, 4, 5, 6), items.filter { it.first }.map { it.message.id })
        assertEquals(listOf(1L, 3, 4, 5, 8), items.filter { it.last }.map { it.message.id })
        assertEquals("newest of mine, and anything unsettled", listOf(6L, 8), items.filter { it.showDelivery }.map { it.message.id })
        assertEquals(rows.size, rows.map { it.key }.toSet().size)
    }

    @Test fun stripIsQuietOnlyWhenHealthy() {
        val ok = RadioStatus(LinkState.READY, battery = 82, crewChannelActive = true)
        val m = listOf(Member(1, "A", lastHeardMs = now - 120_000))
        assertEquals(Strip("Radio 82%", "Group heard 2 min ago"), stripFor(ok, m, 0, now))
        assertEquals("3 messages waiting", stripFor(ok, m, 3, now).detail)
        assertTrue(stripFor(ok.copy(battery = 12), m, 0, now).attention)
        assertFalse(stripFor(ok.copy(battery = 12, charging = true), m, 0, now).attention)
        assertEquals(StripAction.SET_UP, stripFor(ok.copy(crewChannelActive = false), m, 0, now).action)
        assertEquals(StripAction.SET_REGION, stripFor(ok.copy(regionNeeded = true), m, 0, now).action)
        LinkState.entries.forEach { stripFor(RadioStatus(it), emptyList(), 0, now) }
    }

    @Test fun sosClaimsOnlyWhatHappened() {
        val none = MySos(now)
        assertEquals("Waiting for your radio", sosReport(none, false, now).headline)
        assertTrue(sosReport(none, false, now).steps.none { it.done })
        assertEquals("Sent, no answer yet", sosReport(none.copy(timesSent = 2, lastSentMs = now), true, now).headline)
        val relayed = sosReport(none.copy(timesSent = 2, lastSentMs = now, relayed = true), true, now)
        assertEquals("Passed on by another radio", relayed.headline)
        assertEquals(listOf(true, true, false, false), relayed.steps.map { it.done })
        assertEquals("Seen by Ana", sosReport(none.copy(timesSent = 1, seenBy = listOf("Ana")), true, now).headline)
        assertEquals("Ana and Ben are coming", sosReport(none.copy(timesSent = 1, coming = listOf("Ana", "Ben")), true, now).headline)
    }

    @Test fun peopleSortByDistanceThenRecency() {
        fun m(n: Long, lat: Double?, heard: Long) = Member(n, "$n", fix = lat?.let { Fix(GeoPoint(it, -77.9), now) }, lastHeardMs = heard)
        val list = listOf(m(1, null, 5), m(2, 34.2, 1), m(3, 34.1, 1), m(4, null, 9))
        assertEquals(listOf(3L, 2, 4, 1), byDistance(list, Fix(here, now)).map { it.node })
        assertEquals(listOf(4L, 1, 2, 3), byDistance(list, null).map { it.node })
    }
}
