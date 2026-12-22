package com.michael.roam.engine

import com.michael.roam.model.*
import com.michael.roam.radio.*
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The whole engine against a pretend radio, on pretend time. */
class RoamEngineTest {
    private val time = FakeTime()
    private val ana = Phone(time, "Ana", 0xA1)
    private val bo = Phone(time, "Bo", 0xB2)

    @After fun `nothing threw`() { assertEquals(emptyList<Throwable>(), ana.errors + bo.errors) }

    private fun crew() {
        mesh(ana, bo)
        ana.engine.setProfile("Ana", 1); bo.engine.setProfile("Bo", 2)
        ana.engine.createCrew("Ridge")
        time.settle()
        ana.connect(); ana.engine.setUpRadio(); time.settle()
        assertTrue(ana.engine.radio.value.crewChannelActive)
        assertTrue(bo.engine.joinCrew(ana.engine.crew.value!!.inviteLink))
        bo.connect(); bo.engine.setUpRadio(); time.settle()
        // Someone has to talk before anyone is known.
        ana.engine.setStatus("here")
        time.advance(10 * SECOND)
    }

    private fun clear() { ana.radio.sent.clear(); bo.radio.sent.clear() }

    @Test fun `joining, chatting and reacting`() {
        crew()
        assertEquals("Ridge", bo.engine.crew.value?.name)
        assertEquals(listOf("Ana"), bo.engine.members.value.map { it.name })
        assertEquals("here", bo.engine.members.value.single().status)
        ana.engine.send(GROUP, "hello"); time.settle()
        val got = bo.texts().single()
        assertEquals("hello", got.text); assertEquals("Ana", got.fromName); assertFalse(got.mine)
        assertEquals(1, bo.engine.threads.value.single().unread)
        assertEquals(1, bo.alerts.buzzed.size)
        bo.engine.markRead(GROUP); bo.engine.react(got, "👍"); time.settle()
        assertEquals(0, bo.engine.threads.value.single().unread)
        assertEquals(mapOf("👍" to listOf("Bo")), ana.texts().single().reactions)
        bo.engine.send(ana.radio.node, "psst"); time.settle()
        assertEquals("psst", ana.texts(bo.radio.node).single().text)
        assertEquals(1, ana.texts().size)
    }

    @Test fun `a thread on screen doesn't notify`() {
        crew()
        bo.host.front = true
        ana.engine.send(GROUP, "one"); time.settle()
        bo.engine.markRead(GROUP); time.advance(2 * SECOND)
        assertEquals(0, bo.alerts.buzzed.size)
        ana.engine.send(GROUP, "two"); time.advance(2 * SECOND)
        assertEquals(1, bo.alerts.buzzed.size)
    }

    @Test fun `messages wait for the radio, in order, through a restart`() {
        crew()
        ana.radio.down(); time.settle(); clear()
        ana.engine.send(GROUP, "one"); time.advance(1000)
        ana.engine.send(GROUP, "two"); time.settle()
        assertEquals(listOf(Delivery.WAITING, Delivery.WAITING), ana.texts().map { it.delivery })
        ana.restart()
        assertEquals("Ridge", ana.engine.crew.value?.name)
        assertEquals(0, ana.radio.sent(Port.TEXT).size)
        ana.radio.up(); time.advance(MINUTE)
        assertEquals(listOf("one", "two"), ana.radio.sent(Port.TEXT).map { String(it.payload) })
        val id = ana.texts()[0].packetId
        ana.radio.emit(RadioEvent.Sending(id)); ana.radio.emit(RadioEvent.Relayed(id)); ana.radio.emit(RadioEvent.Failed(id, "x", true)); time.settle()
        assertEquals(Delivery.RELAYED, ana.texts()[0].delivery)
        val second = ana.texts()[1]
        ana.radio.emit(RadioEvent.Failed(second.packetId, "Too fast.", false)); time.settle()
        assertEquals("Too fast.", ana.texts()[1].problem)
        ana.engine.retry(second); time.settle()
        assertNotEquals(second.packetId, ana.texts()[1].packetId)
        assertEquals(3, ana.radio.sent(Port.TEXT).size)
        assertEquals(2, ana.texts().size)
    }

    @Test fun `sharing off means off`() {
        crew()
        ana.engine.setSharing(false); time.settle(); clear()
        ana.at(34.0, -77.0)
        time.advance(20 * MINUTE)
        bo.engine.askEveryone(); time.advance(MINUTE)
        ana.at(35.0, -77.0); time.advance(MINUTE)
        assertEquals(0, ana.radio.sent(Port.POSITION).size)
        ana.engine.setSharing(true); time.settle()
        assertEquals(1, ana.radio.sent(Port.POSITION).size)
        ana.engine.setSharing(false); time.settle(); ana.restart()
        assertFalse("remembered", ana.engine.me.value.sharing)
    }

    @Test fun `one answer, a little later, and it's counted`() {
        crew()
        ana.at(34.0, -77.0); time.advance(MINUTE); clear()
        bo.engine.askEveryone(); time.settle()
        assertEquals(LocationRequest(time.ms, 1, emptySet()), bo.engine.request.value)
        time.advance(5 * SECOND)
        assertEquals(1, ana.radio.sent(Port.POSITION).size)
        assertEquals(setOf(ana.radio.node), bo.engine.request.value?.answered)
        ana.receive(bo.radio.node, Port.PRIVATE, RoamPacket.AskLocation.encode()); time.advance(10 * SECOND)
        assertEquals(1, ana.radio.sent(Port.POSITION).size)
        time.advance(MINUTE)
        ana.receive(bo.radio.node, Port.PRIVATE, RoamPacket.AskLocation.encode(), rx = time.ms - 10 * MINUTE); time.advance(10 * SECOND)
        assertEquals("an old question", 1, ana.radio.sent(Port.POSITION).size)
    }

    @Test fun `standing still costs one keepalive per 15 minutes`() {
        crew()
        ana.at(34.0, -77.0); clear()
        time.advance(HOUR)
        assertEquals(4, ana.radio.sent(Port.POSITION).size)
        assertEquals(0, ana.radio.sent(Port.PRIVATE).size)
    }

    @Test fun `sos from press to safe`() {
        crew()
        ana.engine.setSharing(false)
        ana.at(34.0, -77.0, time = time.ms - 2 * HOUR); clear()
        bo.engine.setMuted(GROUP, true)
        ana.engine.startSos(); time.settle()
        assertEquals(7, ana.radio.sent(Port.ALERT).single().hopLimit)
        assertTrue(bo.alerts.alarm)
        val call = bo.engine.crewSos.value.single()
        assertEquals("Ana", call.name)
        assertEquals("honest age", time.ms - 2 * HOUR, call.fix!!.timeMs)
        time.advance(95 * SECOND)
        assertEquals(4, ana.radio.sent(Port.ALERT).size)
        assertEquals("one call, one message", 1, bo.texts().count { it.kind == MessageKind.SOS })
        bo.engine.silenceSos(ana.radio.node); time.settle()
        assertFalse(bo.alerts.alarm)
        assertEquals(listOf("Bo"), ana.engine.mySos.value?.seenBy)
        assertEquals(emptyList<String>(), ana.engine.mySos.value?.coming)
        bo.engine.respondToSos(ana.radio.node); time.settle()
        assertEquals(listOf("Bo"), ana.engine.mySos.value?.coming)
        clear(); time.advance(10 * MINUTE)
        assertEquals("slower once seen", 5, ana.radio.sent(Port.ALERT).size)
        assertFalse("stays silenced", bo.alerts.alarm)
        ana.engine.endSos(); time.advance(5 * MINUTE)
        assertNull(ana.engine.mySos.value)
        assertEquals(emptyList<CrewSos>(), bo.engine.crewSos.value)
        assertEquals(1, bo.texts().count { it.kind == MessageKind.SAFE })
        clear(); time.advance(10 * MINUTE)
        assertEquals(0, ana.radio.sent(Port.ALERT).size)
        assertEquals("sharing is still off", 0, ana.radio.sent(Port.POSITION).size)
    }

    @Test fun `sos without radio or position, through a restart`() {
        crew()
        ana.radio.down(); time.settle(); clear()
        ana.engine.startSos(); time.settle()
        assertEquals(0, ana.engine.mySos.value?.timesSent)
        assertNotEquals(null, ana.alerts.stuck)
        ana.restart(); time.advance(2 * HOUR)
        assertEquals(0, ana.radio.sent.size)
        ana.radio.up(); time.settle()
        assertEquals("SOS Ana no location yet \u0007", String(ana.radio.sent(Port.ALERT).single().payload))
        assertNull(ana.alerts.stuck)
        ana.radio.emit(RadioEvent.Relayed(ana.radio.sent.first { it.second.port == Port.ALERT }.first)); time.settle()
        assertTrue(ana.engine.mySos.value!!.relayed)
        assertEquals(Delivery.RELAYED, ana.texts().single { it.kind == MessageKind.SOS }.delivery)
        ana.at(34.0, -77.0); time.advance(2 * MINUTE + 5 * SECOND)
        assertTrue(String(ana.radio.sent(Port.ALERT).last().payload).contains("34.000000,-77.000000"))
    }

    @Test fun `other channels and strangers`() {
        crew()
        val before = ana.engine.members.value
        ana.receive(0x99, Port.TEXT, "ad".toByteArray(), channel = 1)
        ana.radio.emit(RadioEvent.NodeKnown(0x98, "Neighbour", "NB", true, time.ms, 1, 50, null)); time.settle()
        assertEquals(before, ana.engine.members.value)
        assertEquals(0, ana.texts().size)
        ana.receive(0x98, Port.TEXT, "hi, stranger".toByteArray(), to = ana.radio.node, pki = true)
        assertEquals("Neighbour", ana.engine.threads.value.last().title)
        ana.receive(0x98, Port.ALERT, "SOS X no location yet".toByteArray(), to = ana.radio.node, pki = true)
        assertEquals(0, ana.engine.crewSos.value.size)
        assertEquals(before, ana.engine.members.value)
        ana.receive(0x97, Port.TEXT, "on the crew's key".toByteArray())
        assertEquals(before.size + 1, ana.engine.members.value.size)
        ana.receive(0x97, Port.TEXT, "twice".toByteArray(), id = 5); ana.receive(0x97, Port.TEXT, "twice".toByteArray(), id = 5)
        assertEquals(1, ana.texts().count { it.text == "twice" })
        ana.restart(); ana.radio.up(); time.settle()
        ana.receive(0x97, Port.TEXT, "twice".toByteArray(), id = 5)
        assertEquals("known after a restart too", 1, ana.texts().count { it.text == "twice" })
        val buzzes = ana.alerts.buzzed.size
        ana.receive(0x97, Port.TEXT, "yesterday".toByteArray(), rx = time.ms - 24 * HOUR)
        ana.receive(0x97, Port.TEXT, "no clock".toByteArray(), rx = null)
        assertEquals(buzzes + 1, ana.alerts.buzzed.size)
        assertEquals("no clock", ana.texts().last().text)
        assertEquals("yesterday", ana.texts().first().text)
    }

    @Test fun `places appear, warn and vanish`() {
        crew()
        bo.engine.setMuted(GROUP, true)
        ana.engine.addPlace(PlaceKind.WARNING, "Bridge out", GeoPoint(34.0, -77.0), 2); time.settle()
        val p = bo.engine.places.value.single()
        assertEquals(PlaceKind.WARNING, p.kind); assertEquals("Bridge out", p.name); assertEquals("Ana", p.byName)
        assertEquals(listOf(p), bo.alerts.placed)
        ana.engine.removePlace(p.id); time.settle()
        assertEquals(0, bo.engine.places.value.size)
        ana.engine.addPlace(PlaceKind.CAMP, "", GeoPoint(34.0, -77.0), 1); time.settle()
        assertEquals("Camp", bo.engine.places.value.single().name)
        time.advance(HOUR + 10 * SECOND)
        assertEquals(0, bo.engine.places.value.size); assertEquals(0, ana.engine.places.value.size)
    }

    @Test fun `new radio, same person`() {
        crew()
        val me = RoamPacket.Profile(77, 4, 50, "Cy", "")
        ana.receive(0xC1, Port.TEXT, "hi".toByteArray(), to = ana.radio.node, pki = false)
        ana.receive(0xC1, Port.PRIVATE, me.encode())
        time.advance(MINUTE)
        ana.receive(0xC2, Port.PRIVATE, me.encode())
        assertEquals(0xC1L to 0xC2L, ana.engine.samePerson.value?.let { it.first.node to it.second.node })
        ana.engine.mergeMembers(0xC1, 0xC2); time.settle()
        assertNull(ana.engine.samePerson.value)
        assertEquals("hi", ana.texts(0xC2).single().text)
        assertEquals(0, ana.texts(0xC1).size)
        assertFalse(ana.engine.members.value.any { it.node == 0xC1L })
    }

    @Test fun `leaving puts the old channel back`() {
        crew()
        ana.engine.send(GROUP, "bye"); time.settle()
        ana.engine.leaveCrew(); time.settle()
        assertNull(ana.engine.crew.value)
        assertEquals(ana.radio.oldChannel, ana.radio.channels.value.single())
        assertTrue(ana.radio.channels.value.single().settingsRaw.contentEquals(ana.radio.oldChannel.settingsRaw))
        assertEquals(0, ana.engine.members.value.size); assertEquals(0, ana.texts().size)
        assertFalse(ana.host.running)
        bo.radio.down(); bo.engine.leaveCrew(); time.settle()
        assertNotEquals(bo.radio.oldChannel, bo.radio.channels.value.single())
        bo.radio.up(); time.settle()
        assertEquals("put back later", bo.radio.oldChannel, bo.radio.channels.value.single())
        assertEquals(emptyMap<String, SavedChannel>(), bo.store.saved.backups)
        clear(); ana.at(34.0, -77.0); time.advance(HOUR)
        assertEquals("nothing goes out without a crew", 0, ana.radio.sent.size)
    }

    @Test fun `nothing goes out before the radio is set up`() {
        ana.engine.setProfile("Ana", 1); ana.engine.createCrew("Ridge"); time.settle()
        ana.connect(); ana.at(34.0, -77.0)
        ana.engine.send(GROUP, "secret"); ana.engine.startSos(); time.advance(5 * MINUTE)
        assertEquals(emptyList<Any>(), ana.radio.sent)
        assertNotEquals(null, ana.alerts.stuck)
        ana.engine.setUpRadio(); time.settle()
        assertEquals(Port.ALERT, ana.radio.sent.first().second.port)
        assertEquals(1, ana.radio.sent(Port.TEXT).size)
    }

    @Test fun `joining matches the crew's radio settings`() {
        val link = Codec.invite("Ridge", ByteArray(32) { it.toByte() }, LoraInfo(true, 3, 1, 3, 20))
        assertTrue(ana.engine.joinCrew("Join us: $link")); assertFalse(ana.engine.joinCrew("hello"))
        ana.connect(); ana.engine.setUpRadio(); time.settle()
        assertEquals(20, ana.radio.lora.value?.channelNum)
        assertEquals(link, ana.engine.crew.value?.inviteLink)
        ana.engine.leaveCrew(); time.settle()
        assertEquals(0, ana.radio.lora.value?.channelNum)
    }

    private val Phone.precision get() = radio.channels.value.first { it.index == 0 }.positionPrecision
    private val routine = OutPacket(Port.POSITION, ByteArray(0), lane = Lane.BACKGROUND)
    private val urgent = OutPacket(Port.POSITION, ByteArray(0), lane = Lane.SOS)
    private val chat = OutPacket(Port.TEXT, ByteArray(0))

    @Test fun `sharing off also silences the radio`() {
        crew()
        val link = ana.engine.crew.value!!.inviteLink
        assertEquals(32, ana.precision)
        ana.radio.cleared.clear()
        ana.engine.setSharing(false); time.settle()
        assertEquals(0, ana.precision)
        assertTrue(ana.engine.radio.value.crewChannelActive)
        assertEquals("invites always carry 32", link, ana.engine.crew.value!!.inviteLink)
        val drop = ana.radio.cleared.single()
        assertEquals(listOf(true, false, false), listOf(routine, urgent, chat).map(drop))
        // The official app put it back while we were away.
        ana.radio.down(); time.settle()
        ana.radio.channels.value = listOf(ana.radio.channels.value[0].copy(positionPrecision = 13)); time.settle()
        assertEquals(13, ana.precision)
        ana.radio.up(); time.settle()
        assertEquals(0, ana.precision)
        ana.at(34.0, -77.0); clear()
        ana.engine.setSharing(true); time.settle()
        assertEquals(32, ana.precision)
        assertEquals(1, ana.radio.sent(Port.POSITION).size)
    }

    @Test fun `a radio that won't change is asked again, not constantly`() {
        crew()
        var tries = 0
        ana.radio.stubborn = true
        ana.radio.writing = { tries++ }
        ana.engine.setSharing(false); time.advance(3 * MINUTE - SECOND)
        assertEquals(32, ana.precision)
        assertTrue("$tries", tries in 2..3)
        ana.radio.stubborn = false; time.advance(MINUTE + 5 * SECOND)
        assertEquals(0, ana.precision)
    }

    @Test fun `an sos opens the channel for its position and closes it again`() {
        crew()
        ana.engine.setSharing(false); ana.at(34.0, -77.0); clear()
        ana.radio.writing = { time.sleep(2 * SECOND) }
        ana.engine.startSos(); time.settle()
        assertEquals("the call doesn't wait", 1, ana.radio.sent(Port.ALERT).size)
        assertEquals("the coordinates would be stripped", 0, ana.radio.sent(Port.POSITION).size)
        time.advance(3 * SECOND)
        assertEquals(32, ana.precision)
        assertEquals(1, ana.radio.sent(Port.POSITION).size)
        assertEquals(1, ana.radio.sent(Port.ALERT).size)
        ana.engine.endSos(); time.advance(3 * SECOND)
        assertEquals(0, ana.precision)
    }

    @Test fun `setting up with sharing off never opens it`() {
        ana.engine.createCrew("Ridge"); ana.engine.setSharing(false); time.settle()
        ana.connect(); ana.engine.setUpRadio(); time.settle()
        assertTrue(ana.engine.radio.value.crewChannelActive)
        assertEquals(0, ana.precision)
    }

    @Test fun `another channel that still shares is pointed out`() {
        crew()
        ana.radio.channels.value += ChannelInfo(1, 2, "Club", ByteArray(32), 13)
        time.settle()
        assertNull(ana.engine.radio.value.note)
        ana.engine.setSharing(false); time.settle()
        assertTrue(ana.engine.radio.value.note!!.contains("Club"))
    }

    @Test fun `leaving drops everything that waits`() {
        crew()
        ana.radio.cleared.clear()
        ana.engine.leaveCrew(); time.settle()
        assertEquals(listOf(true, true, true), listOf(routine, urgent, chat).map(ana.radio.cleared.single()))
    }

    @Test fun `the updater knows about an sos`() {
        crew()
        assertFalse(ana.host.sos || bo.host.sos)
        ana.engine.startSos(); time.settle()
        assertTrue(ana.host.sos && bo.host.sos)
        bo.engine.silenceSos(ana.radio.node); time.settle()
        assertFalse(bo.host.sos)
        ana.host.sos = false; ana.restart()
        assertTrue("after a restart too", ana.host.sos)
        ana.engine.endSos(); time.settle()
        assertFalse(ana.host.sos)
    }
}
