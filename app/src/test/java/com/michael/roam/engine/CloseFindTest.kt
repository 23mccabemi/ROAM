package com.michael.roam.engine

import com.michael.roam.model.*
import com.michael.roam.radio.*
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CloseFindTest {
    private val time = FakeTime()
    private val ana = Phone(time, "Ana", 0xA1)
    private val bo = Phone(time, "Bo", 0xB2)

    @After fun `nothing threw`() { assertEquals(emptyList<Throwable>(), ana.errors + bo.errors) }

    /** Both know each other and stand about 55 meters apart. */
    private fun crew() {
        mesh(ana, bo)
        ana.engine.setProfile("Ana", 1); bo.engine.setProfile("Bo", 2)
        ana.engine.createCrew("Ridge"); time.settle()
        ana.connect(); ana.engine.setUpRadio(); time.settle()
        assertTrue(bo.engine.joinCrew(ana.engine.crew.value!!.inviteLink))
        bo.connect(); bo.engine.setUpRadio(); time.settle()
        ana.at(34.0, -77.0); bo.at(34.0005, -77.0)
        ana.engine.setStatus("here"); bo.engine.setStatus("there"); time.advance(2 * MINUTE)
        // The first private packet each way is what shows the radios have each other's keys.
        ana.radio.emit(RadioEvent.NodeKnown(bo.radio.node, "Bo", "BO", true, null, null, null, null)); bo.radio.emit(RadioEvent.NodeKnown(ana.radio.node, "Ana", "AN", true, null, null, null, null)); time.settle()
        assertTrue(ana.engine.members.value.single().canMessagePrivately)
        ana.radio.sent.clear(); bo.radio.sent.clear()
    }

    private fun Phone.roam() = radio.sent(Port.PRIVATE).mapNotNull { RoamPacket.decode(it.payload) }
    private fun Phone.state() = engine.closeBy.value?.light

    @Test fun `asking rings, yes lights up, found ends it`() {
        crew()
        ana.engine.seek(bo.radio.node); ana.engine.askLight(bo.radio.node); time.settle()
        assertEquals(LightState.ASKED, ana.state())
        assertTrue(bo.alerts.ringing)
        assertEquals("Ana", bo.engine.lightRequest.value?.name)
        bo.engine.answerLight(true); time.settle()
        assertFalse(bo.alerts.ringing); assertNull(bo.alerts.light)
        assertTrue(bo.engine.lightRequest.value!!.accepted)
        assertEquals(LightState.LIT, ana.state())
        ana.engine.stopLight(); time.settle()
        assertNull(bo.engine.lightRequest.value); assertNull(ana.state())
    }

    @Test fun `no is an answer, and silence is told apart from it`() {
        crew()
        ana.engine.seek(bo.radio.node); ana.engine.askLight(bo.radio.node); time.settle()
        bo.engine.answerLight(false); time.settle()
        assertEquals(LightState.DECLINED, ana.state()); assertNull(bo.engine.lightRequest.value)
        time.advance(2 * MINUTE)
        ana.engine.askLight(bo.radio.node); time.settle()
        assertTrue(bo.alerts.ringing)
        time.advance(50 * SECOND)
        assertFalse("rings for a while only", bo.alerts.ringing); assertNotNull(bo.alerts.light)
        time.advance(3 * MINUTE)
        assertEquals(LightState.NO_ANSWER, ana.state()); assertNull(bo.engine.lightRequest.value)
    }

    @Test fun `asking again and again rings once a minute`() {
        crew()
        ana.engine.seek(bo.radio.node); ana.engine.askLight(bo.radio.node); time.settle()
        ana.engine.stopLight(); time.settle()
        assertFalse(bo.alerts.ringing)
        ana.engine.askLight(bo.radio.node); time.settle()
        assertNotNull(bo.alerts.light); assertFalse(bo.alerts.ringing)
    }

    @Test fun `someone muted, or the switch off, asks quietly`() {
        crew()
        bo.engine.setMuted(ana.radio.node, true); ana.engine.askLight(bo.radio.node); time.settle()
        assertNotNull(bo.alerts.light); assertFalse(bo.alerts.ringing)
        ana.engine.stopLight(); bo.engine.setMuted(ana.radio.node, false); bo.engine.changeSettings { it.copy(loudLight = false) }; time.advance(2 * MINUTE)
        ana.engine.askLight(bo.radio.node); time.settle()
        assertNotNull(bo.alerts.light); assertFalse(bo.alerts.ringing)
    }

    @Test fun `a request the radio kept for a while, or one to the whole group, does nothing`() {
        crew()
        val ask = RoamPacket.Light(7, RoamPacket.Light.ASK).encode()
        bo.receive(ana.radio.node, Port.PRIVATE, ask, to = bo.radio.node, rx = time.ms - 10 * MINUTE, pki = true)
        bo.receive(ana.radio.node, Port.PRIVATE, ask)
        assertNull(bo.engine.lightRequest.value)
    }

    @Test fun `a light goes out by itself`() {
        crew()
        ana.engine.askLight(bo.radio.node); time.settle(); bo.engine.answerLight(true)
        time.advance(6 * MINUTE)
        assertNull(bo.engine.lightRequest.value); assertNull(bo.nearby.shouting)
    }

    @Test fun `finding turns their signal on, and leaving turns it off`() {
        crew()
        ana.engine.seek(bo.radio.node); time.settle()
        assertEquals(listOf(RoamPacket.Beacon(true)), ana.roam())
        val code = bo.nearby.shouting!!()
        ana.nearby.heard!!(code, -60); time.settle()
        assertTrue(ana.engine.closeBy.value!!.strength!! > 0.5f)
        time.advance(20 * SECOND)
        assertNull("too long ago", ana.engine.closeBy.value!!.strength)
        time.advance(5 * MINUTE)
        assertEquals("one is enough", 1, ana.roam().size)
        ana.engine.seek(null); time.settle()
        assertNull(bo.nearby.shouting); assertNull(ana.nearby.heard); assertNull(ana.engine.closeBy.value)
    }

    @Test fun `a phone that vanishes doesn't keep the signal on`() {
        crew()
        ana.engine.seek(bo.radio.node); time.settle(); ana.radio.down()
        time.advance(11 * MINUTE)
        assertNull(bo.nearby.shouting)
    }

    @Test fun `far away nothing is sent or listened for`() {
        crew()
        bo.at(34.02, -77.0); time.advance(2 * MINUTE); ana.radio.sent.clear()
        ana.engine.seek(bo.radio.node); time.advance(MINUTE)
        assertEquals(emptyList<RoamPacket>(), ana.roam().filterIsInstance<RoamPacket.Beacon>()); assertNull(ana.nearby.heard)
    }

    @Test fun `sharing off means no signal, unless I light up myself`() {
        crew()
        bo.engine.setSharing(false); time.settle()
        ana.engine.seek(bo.radio.node); time.settle()
        assertNull(bo.nearby.shouting)
        ana.engine.askLight(bo.radio.node); time.settle(); bo.engine.answerLight(true); time.settle()
        assertNotNull(bo.nearby.shouting)
        bo.engine.answerLight(false); time.settle()
        assertNull(bo.nearby.shouting)
    }

    @Test fun `only the group can read a code, and only for the right person`() {
        val key = ByteArray(32) { it.toByte() }
        val code = FindCode(key).make(5, ByteArray(6) { 9 })
        assertEquals(FindCode.SIZE, code.size)
        assertTrue(FindCode(key).isFrom(5, code))
        assertFalse(FindCode(key).isFrom(6, code))
        assertFalse(FindCode(ByteArray(32)).isFrom(5, code))
        assertFalse(FindCode(key).isFrom(5, code.copyOf(5)))
    }

    @Test fun `warmer, colder and steady`() {
        val w = Warmth()
        assertNull(w.strength(0))
        fun walk(from: Int, to: Int, start: Long) { for (i in 0..50) w.add(from + (to - from) * i / 50 + if (i % 2 == 0) 3 else -3, start + i * 200) }
        walk(-85, -60, 0); assertEquals(Trend.WARMER, w.trend(10_000))
        walk(-60, -60, 10_200); assertEquals(Trend.STEADY, w.trend(20_200))
        walk(-60, -85, 20_400); assertEquals(Trend.COLDER, w.trend(30_400))
        assertNull(w.strength(45_000))
        w.add(127, 45_000); assertNull("not a reading", w.strength(45_000))
    }

    @Test fun `one blocked packet changes nothing`() {
        val w = Warmth()
        for (i in 0..40) w.add(if (i == 38) -95 else -60, i * 200L)
        assertEquals(Trend.STEADY, w.trend(8_000))
    }

    @Test fun `packets survive the trip`() {
        for (p in listOf(RoamPacket.Light(-5, RoamPacket.Light.YES), RoamPacket.Light(77, RoamPacket.Light.END), RoamPacket.Beacon(true), RoamPacket.Beacon(false)))
            assertEquals(p, RoamPacket.decode(p.encode()))
        assertArrayEquals(byteArrayOf('R'.code.toByte(), 'M'.code.toByte(), 1, 10, 1, 0, 0, 0, 1), RoamPacket.Light(1, 1).encode())
        assertNull(RoamPacket.decode(RoamPacket.Light(1, 1).encode().copyOf(6)))
    }
}
