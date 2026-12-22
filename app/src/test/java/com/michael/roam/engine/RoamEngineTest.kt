package com.michael.roam.engine

import com.michael.roam.model.*
import com.michael.roam.radio.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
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
        assertTrue(String(ana.radio.sent(Port.ALERT).single().payload).startsWith("SOS Ana no location yet #"))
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
        assertEquals("strangers can't write to us", listOf("Ridge"), ana.engine.threads.value.map { it.title })
        assertEquals(0, ana.alerts.buzzed.size)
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

    @Test fun `everything for the group carries its key`() {
        crew(); clear()
        ana.at(34.0, -77.0)
        ana.engine.send(GROUP, "hi"); ana.engine.setStatus("busy"); ana.engine.askEveryone()
        ana.engine.addPlace(PlaceKind.CAMP, "", GeoPoint(34.0, -77.0), 1); time.settle()
        ana.engine.removePlace(ana.engine.places.value.single().id)
        ana.engine.react(bo.texts().first().let { ana.texts().first() }, "👍")
        ana.engine.startSos(); time.advance(5 * SECOND)
        bo.engine.respondToSos(ana.radio.node); time.settle()
        ana.engine.endSos(); time.advance(5 * SECOND)
        val key = ana.radio.channels.value[0].psk
        val all = (ana.radio.sent + bo.radio.sent).map { it.second }
        assertTrue(all.map { it.port }.toSet().containsAll(listOf(Port.TEXT, Port.POSITION, Port.WAYPOINT, Port.ALERT, Port.PRIVATE)))
        for (p in all) assertTrue("${p.port}", p.to == BROADCAST && p.channelKey.contentEquals(key))
        ana.engine.send(bo.radio.node, "psst"); time.settle()
        assertNull("the recipient's own key protects this", ana.radio.sent.last().second.channelKey)
    }

    @Test fun `a radio on another channel gets nothing, and everything goes out later`() {
        crew()
        ana.radio.down(); time.settle(); clear()
        ana.engine.send(GROUP, "secret"); ana.engine.startSos(); ana.at(34.0, -77.0)
        val group = ana.radio.channels.value
        ana.radio.channels.value = listOf(ana.radio.oldChannel)
        ana.radio.up(); time.advance(5 * MINUTE)
        assertEquals(emptyList<Any>(), ana.radio.sent)
        assertTrue(ana.engine.mySos.value!!.problem!!.contains("channel"))
        ana.radio.channels.value = group; time.advance(MINUTE)
        assertEquals(1, ana.radio.sent(Port.TEXT).size)
        assertTrue(ana.engine.mySos.value!!.timesSent > 0)
        assertNull(ana.engine.mySos.value!!.problem)
    }

    @Test fun `only the group's key or a member's own proves who sent it`() {
        crew()
        ana.engine.startSos(); time.settle()
        val before = ana.engine.members.value
        val bosNode = bo.radio.node
        fun forge(port: Int, payload: ByteArray) {
            ana.receive(bosNode, port, payload, to = ana.radio.node, channel = 1)
            ana.receive(0x66, port, payload, to = ana.radio.node, pki = true)
            ana.receive(bosNode, port, payload, channel = 1)
        }
        forge(Port.ALERT, AlertText.sos("Bo", null, 1).toByteArray())
        forge(Port.PRIVATE, RoamPacket.SosSeen(ana.radio.node, true).encode())
        forge(Port.PRIVATE, RoamPacket.Profile(9, 1, 1, "Evil", "").encode())
        forge(Port.POSITION, Codec.position(Fix(GeoPoint(1.0, 1.0), time.ms)))
        forge(Port.TEXT, "hi".toByteArray())
        assertEquals(0, ana.engine.crewSos.value.size)
        assertEquals(emptyList<String>(), ana.engine.mySos.value!!.coming)
        assertEquals(before, ana.engine.members.value)
        assertEquals(0, ana.alerts.buzzed.size)
        ana.receive(bosNode, Port.PRIVATE, RoamPacket.SosSeen(ana.radio.node, true).encode(), to = ana.radio.node, pki = true)
        assertEquals(listOf("Bo"), ana.engine.mySos.value!!.coming)
        // A false "safe" mustn't end a real SOS.
        bo.engine.startSos(); time.settle()
        forge(Port.ALERT, AlertText.safe("Bo").toByteArray())
        assertEquals(1, ana.engine.crewSos.value.size)
    }

    @Test fun `an sos counts as sent only when the radio took it`() {
        crew()
        ana.radio.refusal = "This radio's transmitter is turned off."
        ana.engine.startSos(); time.advance(2 * MINUTE)
        val sos = ana.engine.mySos.value!!
        assertEquals(0, sos.timesSent); assertNull(sos.lastSentMs)
        assertEquals("This radio's transmitter is turned off.", sos.problem)
        assertEquals(sos.problem, ana.alerts.stuck)
        assertTrue("keeps trying, calmly", ana.radio.sent(Port.ALERT).size in 6..9)
        ana.radio.refusal = null; time.advance(20 * SECOND)
        assertEquals(1, ana.engine.mySos.value!!.timesSent)
        assertNull(ana.engine.mySos.value!!.problem); assertNull(ana.alerts.stuck)
    }

    @Test fun `an sos waits for a region and says so`() {
        crew()
        val lora = ana.radio.lora.value!!
        ana.radio.lora.value = lora.copy(region = 0); time.settle(); clear()
        ana.engine.startSos(); time.advance(MINUTE)
        assertEquals(0, ana.radio.sent(Port.ALERT).size)
        assertTrue(ana.engine.mySos.value!!.problem!!.contains("region"))
        ana.radio.lora.value = lora; time.settle()
        assertEquals(1, ana.engine.mySos.value!!.timesSent)
    }

    @Test fun `an unconfirmed sos isn't left behind when I'm safe`() {
        crew()
        ana.radio.silent = true
        ana.engine.startSos(); time.settle()
        assertEquals(0, ana.engine.mySos.value!!.timesSent)
        ana.radio.down(); time.settle()
        ana.radio.cleared.clear()
        ana.engine.endSos(); time.settle()
        val alert = OutPacket(Port.ALERT, ByteArray(0), lane = Lane.SOS)
        assertTrue("dropped before safe", ana.radio.cleared.any { it(alert) })
        assertTrue(ana.host.awake)
        clear(); ana.radio.silent = false; ana.radio.up(); time.advance(5 * MINUTE)
        val said = ana.radio.sent(Port.ALERT).map { String(it.payload) }
        assertEquals("it may have been heard, so they're told", List(5) { "SAFE Ana" }, said)
        assertFalse(ana.host.awake)
    }

    @Test fun `a late confirmation of an old sos doesn't count for a new one`() {
        crew()
        ana.radio.silent = true
        ana.engine.startSos(); time.settle()
        val old = ana.radio.sent.last { it.second.port == Port.ALERT }.first
        ana.engine.endSos(); ana.engine.startSos(); time.settle()
        ana.radio.emit(RadioEvent.Sending(old)); ana.radio.emit(RadioEvent.Relayed(old)); time.settle()
        assertEquals(0, ana.engine.mySos.value!!.timesSent)
        assertFalse(ana.engine.mySos.value!!.relayed)
    }

    @Test fun `it says when my sos stops repeating`() {
        crew()
        ana.engine.startSos(); time.advance(59 * MINUTE)
        assertFalse(ana.alerts.stopped)
        time.advance(5 * MINUTE)
        assertTrue(ana.alerts.stopped)
        assertTrue(ana.engine.mySos.value!!.problem!!.contains("stopped"))
        assertFalse(ana.host.awake)
        val sent = ana.radio.sent(Port.ALERT).size
        time.advance(10 * MINUTE)
        assertEquals(sent, ana.radio.sent(Port.ALERT).size)
        ana.engine.endSos(); time.settle()
        assertFalse(ana.alerts.stopped)
    }

    @Test fun `closing an sos never hides the next one`() {
        crew()
        bo.engine.startSos(); time.settle()
        ana.engine.closeSos(bo.radio.node); time.advance(5 * MINUTE)
        assertEquals("repeats of it stay away", 0, ana.engine.crewSos.value.size)
        // Bo is safe, but that never arrives.
        ana.radio.down(); bo.engine.endSos(); time.advance(3 * MINUTE)
        ana.radio.up(); bo.engine.startSos(); time.settle()
        assertEquals(1, ana.engine.crewSos.value.size)
        assertTrue(ana.alerts.alarm)
    }

    private fun invite(seed: Int, preset: Int) = Codec.invite("Two", ByteArray(32) { (it + seed).toByte() }, LoraInfo(true, preset, 1, 3, 0))

    @Test fun `the first original comes back after any number of groups`() {
        crew()
        val first = LoraInfo(true, 0, 1, 3, 0)
        ana.radio.down(); ana.engine.leaveCrew(); time.settle()
        for (preset in listOf(3, 5)) {
            assertTrue(ana.engine.joinCrew(invite(preset, preset))); time.settle()
            ana.radio.up(); time.settle(); ana.engine.setUpRadio(); time.settle()
            assertEquals(preset, ana.radio.lora.value?.preset)
        }
        ana.engine.leaveCrew(); time.settle()
        assertEquals(ana.radio.oldChannel, ana.radio.channels.value.single())
        assertEquals(first, ana.radio.lora.value)
        assertEquals(emptyMap<String, SavedChannel>(), ana.store.saved.backups)
    }

    @Test fun `lora is kept even when the radio already had the group's key`() {
        val two = Codec.readInvite(invite(1, 3))!!
        ana.engine.joinCrew(invite(1, 3)); time.settle()
        ana.radio.channels.value = listOf(Codec.crewChannel(two.psk))
        ana.connect(); ana.engine.setUpRadio(); time.settle()
        assertEquals(3, ana.radio.lora.value?.preset)
        ana.engine.leaveCrew(); time.settle()
        assertEquals(0, ana.radio.lora.value?.preset)
    }

    @Test fun `custom radio settings are left alone`() {
        ana.engine.joinCrew(invite(1, 3)); time.settle()
        val custom = LoraInfo(false, 0, 1, 3, 0)
        ana.radio.lora.value = custom
        ana.connect(); ana.engine.setUpRadio(); time.settle()
        assertEquals(custom, ana.radio.lora.value)
        assertEquals(ana.radio.oldChannel, ana.radio.channels.value.single())
        assertEquals(0, ana.radio.loraWrites + ana.radio.channelWrites)
        assertEquals(emptyMap<String, SavedChannel>(), ana.store.saved.backups)
    }

    @Test fun `putting things back doesn't write forever`() {
        crew()
        ana.radio.stubborn = true; ana.radio.channelWrites = 0
        ana.engine.leaveCrew(); time.settle()
        repeat(20) { ana.radio.down(); time.settle(); ana.radio.up(); time.settle() }
        assertEquals(5, ana.radio.channelWrites)
        assertEquals(emptyMap<String, SavedChannel>(), ana.store.saved.backups)
        // Already right: nothing to write.
        bo.radio.down(); bo.engine.leaveCrew(); time.settle()
        bo.radio.channelWrites = 0
        bo.radio.channels.value = listOf(bo.radio.oldChannel); bo.radio.up(); time.settle()
        assertEquals(0, bo.radio.channelWrites)
        assertEquals(emptyMap<String, SavedChannel>(), bo.store.saved.backups)
    }

    @Test fun `gps is needed only for sharing or my sos`() {
        crew()
        assertTrue(ana.location.needed)
        ana.engine.setSharing(false); time.settle()
        assertFalse(ana.location.needed)
        ana.restart()
        assertFalse(ana.location.needed)
        ana.engine.startSos(); time.settle()
        assertTrue(ana.location.needed)
        ana.engine.endSos(); time.settle()
        assertFalse(ana.location.needed)
    }

    @Test fun `the search is passed through`() {
        ana.radio.scanning.value = true
        assertTrue(ana.engine.scanning.value)
    }

    @Test fun `the map hears about what people sent, and about nothing else`() {
        crew()
        val out = mutableListOf<ThreadId>()
        val watching = CoroutineScope(time).launch { ana.engine.sent.collect { out += it } }
        time.settle()
        fun heard(action: () -> Unit): List<ThreadId> { out.clear(); action(); time.settle(); return out.toList() }
        assertEquals(listOf(GROUP), heard { ana.engine.send(GROUP, "hi") })
        assertEquals(listOf(bo.radio.node), heard { ana.engine.send(bo.radio.node, "psst") })
        assertEquals(listOf(GROUP), heard { ana.at(34.0, -77.0) })
        assertEquals(listOf(GROUP), heard { ana.engine.askEveryone() })
        assertEquals(listOf(GROUP), heard { ana.engine.addPlace(PlaceKind.CAMP, "Camp", GeoPoint(34.0, -77.0), null) })
        assertEquals(emptyList<ThreadId>(), heard { ana.engine.setStatus("resting"); time.advance(10 * SECOND) })
        ana.radio.silent = true
        assertEquals("not before the radio took it", emptyList<ThreadId>(), heard { ana.engine.send(GROUP, "wait") })
        val id = ana.radio.sent.last().first
        assertEquals(listOf(GROUP), heard { ana.radio.emit(RadioEvent.Sending(id)); ana.radio.emit(RadioEvent.Sending(id)) })
        ana.radio.silent = false
        assertTrue(GROUP in heard { ana.engine.startSos() })
        watching.cancel()
    }

    private fun asks(p: Phone) = p.radio.sent(Port.PRIVATE).count { RoamPacket.decode(it.payload) == RoamPacket.AskLocation }

    /** So each radio knows the other's key. */
    private fun keys() {
        ana.radio.emit(RadioEvent.NodeKnown(bo.radio.node, "Bo", "Bo", true, null, 0, null, null))
        bo.radio.emit(RadioEvent.NodeKnown(ana.radio.node, "Ana", "Ana", true, null, 0, null, null))
        bo.engine.setStatus("hi"); time.advance(10 * SECOND)
    }

    @Test fun `finding someone keeps their position fresh only while it's needed`() {
        crew(); keys()
        ana.at(34.0, -77.0); time.advance(2 * MINUTE); clear()
        bo.engine.setFinding(ana.radio.node); time.settle()
        assertEquals(1, asks(bo))
        assertEquals(FindStep.ASKING, bo.engine.finding.value?.step)
        assertNull("the ping counter belongs to asking everyone", bo.engine.request.value)
        time.advance(10 * SECOND)
        assertEquals(1, ana.radio.sent(Port.POSITION).size)
        time.advance(3 * MINUTE)
        assertEquals("standing still", FindStep.STILL, bo.engine.finding.value?.step)
        assertEquals(1, asks(bo))
        // Bo starts walking.
        bo.at(34.01, -77.0); bo.at(34.011, -77.0); time.advance(6 * SECOND)
        assertEquals(2, asks(bo))
        bo.engine.setFinding(null); time.settle(); clear()
        bo.at(34.02, -77.0); time.advance(5 * MINUTE)
        assertEquals(0, asks(bo)); assertNull(bo.engine.finding.value)
    }

    @Test fun `finding doesn't get past the other person's switch`() {
        crew(); keys()
        ana.at(34.0, -77.0); time.advance(MINUTE)
        ana.engine.setSharing(false); time.settle(); clear()
        bo.engine.setFinding(ana.radio.node); time.advance(20 * MINUTE)
        assertEquals(0, ana.radio.sent(Port.POSITION).size)
        assertEquals(FindStep.NO_ANSWER, bo.engine.finding.value?.step)
        assertTrue("${asks(bo)}", asks(bo) in 3..6)
        bo.radio.down(); time.advance(6 * SECOND)
        assertEquals(FindStep.STUCK, bo.engine.finding.value?.step)
    }

    @Test fun `someone on the move is known as such`() {
        crew()
        ana.at(34.0, -77.0); time.advance(MINUTE)
        ana.at(34.0008, -77.0); time.advance(MINUTE)
        assertTrue(bo.engine.members.value.single().moving)
        time.advance(20 * MINUTE)
        ana.at(34.0008, -77.0); time.advance(16 * MINUTE)
        assertFalse(bo.engine.members.value.single().moving)
    }

    @Test fun `everyone OK, asked and answered once each`() {
        crew(); clear()
        ana.engine.startCheckIn(); time.settle()
        assertEquals("no text when everyone has ROAM", 0, ana.radio.sent(Port.TEXT).size)
        assertEquals("Ana", bo.engine.checkIn.value?.byName)
        assertEquals(1, bo.alerts.asks.filterNotNull().size)
        bo.engine.answerCheckIn(true); bo.engine.answerCheckIn(true); time.settle()
        assertEquals(1, bo.radio.sent(Port.PRIVATE).size)
        assertTrue(bo.engine.checkIn.value!!.answerSent)
        assertEquals(true, ana.engine.checkIn.value?.answers?.get(bo.radio.node)?.ok)
        ana.engine.startCheckIn(); time.settle()
        assertEquals("too soon to ask again", 1, ana.radio.sent(Port.PRIVATE).size)
        time.advance(6 * MINUTE); ana.engine.startCheckIn(); time.settle()
        assertEquals("already answered, so not bothered again", 1, bo.alerts.asks.filterNotNull().size)
        ana.restart()
        assertEquals(1, ana.engine.checkIn.value?.answers?.size)
        time.advance(3 * HOUR)
        assertNull(ana.engine.checkIn.value)
        assertEquals("no alarm for silence or answers", 0, ana.alerts.notes.size)
    }

    @Test fun `an answer waits for the radio, and a hand is asked for out loud`() {
        crew()
        ana.engine.startCheckIn(); time.settle()
        bo.radio.down(); time.settle(); clear()
        bo.engine.answerCheckIn(false); time.advance(MINUTE)
        assertEquals(0, bo.radio.sent.size); assertFalse(bo.engine.checkIn.value!!.answerSent)
        bo.radio.up(); time.advance(10 * SECOND)
        assertEquals(false, ana.engine.checkIn.value?.answers?.get(bo.radio.node)?.ok)
        assertEquals(listOf("hand:${bo.radio.node}: Bo needs a hand"), ana.alerts.notes)
    }

    @Test fun `people on the official app are asked in words and answer in words`() {
        crew()
        ana.receive(0xC3, Port.TEXT, "hi from the other app".toByteArray()); clear()
        ana.engine.startCheckIn(); time.settle()
        val text = String(ana.radio.sent(Port.TEXT).single().payload)
        assertEquals(CheckText.ask(ana.engine.checkIn.value!!.id), text)
        assertEquals("ROAM shows one card, not a message as well", 1, bo.alerts.asks.filterNotNull().size)
        assertFalse(bo.texts().any { it.text == text })
        ana.receive(0xC3, Port.TEXT, "not ok".toByteArray())
        assertNull(ana.engine.checkIn.value!!.answers[0xC3])
        ana.receive(0xC3, Port.TEXT, "ok!".toByteArray())
        assertEquals(true, ana.engine.checkIn.value!!.answers[0xC3]?.ok)
        assertEquals("ok!", ana.texts().last().text)
    }

    @Test fun `separation and range only listen`() {
        crew()
        ana.engine.changeSettings { it.copy(farMeters = 300, quietMinutes = 30, rangeLog = true) }
        ana.at(34.0, -77.0); bo.at(34.0005, -77.0); time.advance(MINUTE); ana.at(34.0, -77.0)
        assertTrue(ana.engine.reach.value.isNotEmpty())
        clear()
        repeat(6) { bo.at(34.006 + it * 0.0001, -77.0); ana.at(34.0, -77.0); time.advance(MINUTE) }
        assertEquals(1, ana.alerts.notes.count { it.startsWith("far: Bo is about") })
        bo.radio.down()
        repeat(60) { ana.at(34.0, -77.0); time.advance(MINUTE) }
        assertEquals(1, ana.alerts.notes.count { it == "quiet: Nothing heard from Bo for 30 min" })
        assertEquals("a silent hour shows in the log", Reach.MIXED, ana.engine.reach.value.single().reach)
        val sent = ana.radio.sent.filter { it.second.port != Port.POSITION }
        assertEquals(0, sent.size)
        assertTrue("only the usual keepalives", ana.radio.sent(Port.POSITION).size <= 6)
        ana.restart(); assertEquals(1, ana.engine.reach.value.size)
        ana.engine.clearReach(); time.settle()
        assertTrue(ana.engine.reach.value.isEmpty() && ana.store.reach.isEmpty())
    }

    @Test fun `off by default`() {
        crew()
        ana.at(34.0, -77.0); bo.at(34.0005, -77.0); time.advance(MINUTE)
        bo.at(35.0, -77.0); time.advance(MINUTE); bo.radio.down(); time.advance(3 * HOUR)
        assertEquals(0, ana.alerts.notes.size); assertEquals(0, ana.engine.reach.value.size)
    }
}
