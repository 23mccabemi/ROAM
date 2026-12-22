package com.michael.roam.ui

import com.michael.roam.model.*
import com.michael.roam.model.Thread
import com.michael.roam.radio.Err
import com.michael.roam.radio.Wire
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
        assertEquals(rows.size, rows.map { it.key }.toSet().size)
    }

    @Test fun anSosBreaksARun() {
        val t = ms(2026, 12, 21, 12, 0)
        val items = threadRows(listOf(msg(1, 1, t), msg(2, 1, t + 1).copy(kind = MessageKind.SOS), msg(3, 1, t + 2), msg(4, 1, t + 3)), now, zone).filterIsInstance<ThreadRow.Item>()
        assertEquals(listOf(true, true, true, false), items.map { it.first })
        assertEquals(listOf(true, true, false, true), items.map { it.last })
    }

    @Test fun ticksClaimOnlyWhatWasProved() {
        fun group(d: Delivery) = msg(1, 9, now, true, d)
        fun private(d: Delivery) = group(d).copy(thread = 5)
        assertEquals(listOf(Tick.CLOCK, Tick.CLOCK, Tick.ONE, Tick.ONE, Tick.TWO, Tick.FAILED), Delivery.entries.map { tickFor(private(it)) })
        assertFalse("never two for the group", Delivery.entries.any { tickFor(group(it)) == Tick.TWO })
        Delivery.entries.forEach { d -> listOf(group(d), private(d)).forEach { assertTrue(tickMeaning(it, null).endsWith(".")) } }
        assertEquals("This reached Ana's radio. That doesn't show whether it's been read.", tickMeaning(private(Delivery.DELIVERED), "Ana"))
    }

    @Test fun failuresDontDenyWhatMayHaveGoneOut() {
        fun line(problem: String?) = failedLine(msg(1, 9, now, true, Delivery.FAILED).copy(problem = problem))
        assertEquals("Not sent. Tap to try again", line(null))
        assertEquals("Not sent. Tap to try again", line(Wire.reason(9, false)))
        assertEquals("Not confirmed. Tap to try again", line("The radio never confirmed this. It may have gone out."))
        assertEquals("Not confirmed. Tap to try again", line(Wire.reason(Err.MAX_RETRANSMIT, false)))
        assertEquals("Not confirmed. Tap to try again", line(Wire.reason(1, false)))
        assertEquals("Not confirmed. Tap to try again", line(Wire.reason(8, false)))
        val failed = msg(1, 9, now, true, Delivery.FAILED)
        assertTrue(canRetry(failed)); assertTrue(canRetry(failed.copy(kind = MessageKind.PLACE)))
        assertFalse(canRetry(failed.copy(kind = MessageKind.SOS))); assertFalse(canRetry(failed.copy(kind = MessageKind.SAFE))); assertFalse(canRetry(failed.copy(mine = false)))
    }

    @Test fun chatListLines() {
        fun p(m: Message?, id: Long = GROUP) = preview(Thread(id, "T", m?.copy(thread = id), 0, false))
        assertEquals("Say hi to everyone", p(null)); assertEquals("Tap to say hi", p(null, 5))
        assertEquals("n1: x", p(msg(1, 1, now))); assertEquals("x", p(msg(1, 1, now), 5)); assertEquals("x", p(msg(1, 9, now, true)))
        assertEquals("n1: Marked Camp", p(msg(1, 1, now).copy(kind = MessageKind.PLACE, text = "Camp")))
        assertEquals("n1 sent an SOS", p(msg(1, 1, now).copy(kind = MessageKind.SOS))); assertEquals("You said you're safe", p(msg(1, 9, now, true).copy(kind = MessageKind.SAFE)))
        val sos = msg(1, 9, now, true).copy(kind = MessageKind.SOS)
        assertEquals("You sent an SOS", eventWords(sos)); assertEquals("not claimed before it's sent", "Your SOS", eventWords(sos.copy(delivery = Delivery.WAITING)))
        fun t(at: Long) = listTime(at, now, true, zone)
        assertEquals("13:59", t(now - 60_000)); assertEquals("Yesterday", t(ms(2026, 12, 20, 23, 0))); assertEquals("Friday", t(ms(2026, 12, 18, 1))); assertEquals("Dec 3", t(ms(2026, 12, 3, 9)))
        assertEquals("Last seen 5 min ago", lastSeen(Member(1, "A", lastHeardMs = now - 300_000), now)); assertEquals("Not heard yet", lastSeen(Member(1, "A"), now))
        assertEquals("Only you so far", peopleCount(0)); assertEquals("6 people", peopleCount(5))
    }

    @Test fun composerSaysWhenMessagesWait() {
        val ok = RadioStatus(LinkState.READY, crewChannelActive = true)
        assertNull(composerNote(ok))
        assertEquals("Radio not connected. Messages will send later.", composerNote(ok.copy(state = LinkState.LOST)))
        assertEquals("Radio not set up yet. Messages will send later.", composerNote(ok.copy(crewChannelActive = false)))
        assertEquals("Radio not set up yet. Messages will send later.", composerNote(ok.copy(regionNeeded = true)))
    }

    @Test fun sharedLocationNameFitsTheRadio() {
        assertEquals("Michael's location", myPlaceName("Michael", 29))
        val long = myPlaceName("é".repeat(12), 29)
        assertTrue(utf8Size(long) <= 29); assertTrue(long.endsWith("é's location"))
    }

    @Test fun namesReadInEveryColour() {
        for (on in listOf(0xFFFFFF, 0x26262B, 0x453B80, 0xE4DCFD)) for (r in 0..255 step 51) for (g in 0..255 step 51) for (b in 0..255 step 51) {
            assertTrue(contrast(readable(r shl 16 or (g shl 8) or b, on), on) >= 4.5)
        }
        assertEquals("left alone when it already reads", 0xFF000000.toInt(), readable(0x000000, 0xFFFFFF))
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
        assertEquals("2 times, last just now", relayed.steps[0].detail)
        assertEquals("Just now", sosReport(none.copy(timesSent = 1, lastSentMs = now), true, now).steps[0].detail)
        assertTrue("nothing pending reads as done", sosReport(none, true, now).steps.drop(1).all { it.text.startsWith("Waiting for") })
        assertEquals("Seen by Ana", sosReport(none.copy(timesSent = 1, seenBy = listOf("Ana")), true, now).headline)
        assertEquals("Ana and Ben are coming", sosReport(none.copy(timesSent = 1, coming = listOf("Ana", "Ben")), true, now).headline)
    }

    @Test fun peopleSortByDistanceThenRecency() {
        fun m(n: Long, lat: Double?, heard: Long) = Member(n, "$n", fix = lat?.let { Fix(GeoPoint(it, -77.9), now) }, lastHeardMs = heard)
        val list = listOf(m(1, null, 5), m(2, 34.2, 1), m(3, 34.1, 1), m(4, null, 9))
        assertEquals(listOf(3L, 2, 4, 1), byDistance(list, Fix(here, now)).map { it.node })
        assertEquals(listOf(4L, 1, 2, 3), byDistance(list, null).map { it.node })
    }

    @Test fun agesOfSomeoneFollowed() {
        val now = 1_790_000_000_000L
        assertEquals("just now", ageClosely(now - 4_000, now))
        assertEquals("20 sec ago", ageClosely(now - 27_000, now))
        assertEquals("3 min ago", ageClosely(now - 3 * 60_000, now))
        val fix = com.michael.roam.model.Fix(com.michael.roam.model.GeoPoint(34.0, -77.0), now - 4 * 60_000)
        assertEquals("4 min ago, while moving", fixWords(fix, true, now))
        assertEquals("4 min ago", fixWords(fix, false, now))
        assertEquals("just now", fixWords(fix.copy(timeMs = now), true, now))
    }
}
