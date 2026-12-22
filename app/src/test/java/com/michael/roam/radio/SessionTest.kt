package com.michael.roam.radio

import com.michael.roam.model.*
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SessionTest {
    private val wall0 = 1_766_000_000_000L
    private val friend = 0xfedcba98L
    private val psk = ByteArray(32) { it.toByte() }

    private inner class Rig(val test: TestScope) {
        val now = { test.testScheduler.currentTime }
        var radio = FakeRadio(now)
        val session = Session(test.backgroundScope, now, { wall0 + now() })
        val events = ArrayList<RadioEvent>()
        var links = 0
        /** Set to keep the radio out of reach. */
        var away = false

        suspend fun start() {
            test.backgroundScope.launch { session.events.collect { events += it } }
            test.backgroundScope.launch {
                while (true) {
                    if (!away) try { links++; session.run(radio.connect()) } catch (e: LinkLost) { session.status.value = session.status.value.copy(state = LinkState.LOST) }
                    delay(2_000)
                }
            }
            if (!away) ready()
        }

        suspend fun ready() = until { session.status.value.state == LinkState.READY }

        suspend fun until(seconds: Int = 300, done: () -> Boolean) {
            val end = now() + seconds * 1000
            while (!done()) { assertTrue("waited too long; events: $events", now() < end); delay(5) }
        }

        fun text(s: String, to: Long = BROADCAST, ack: Boolean = true) = session.send(OutPacket(Port.TEXT, s.encodeToByteArray(), to, ack))
        fun aired() = radio.aired.map { it.text }
        fun about(id: Long) = events.mapNotNull {
            when (it) {
                is RadioEvent.Sending -> if (it.id == id) "sending" else null
                is RadioEvent.Relayed -> if (it.id == id) "relayed" else null
                is RadioEvent.Delivered -> if (it.id == id) "delivered" else null
                is RadioEvent.Failed -> if (it.id == id) (if (it.heardNoRelay) "no relay" else "failed") else null
                else -> null
            }
        }
    }

    private fun check(body: suspend Rig.() -> Unit) = runTest {
        val rig = Rig(this)
        rig.body()
        assertEquals("the radio was sent the same bytes twice in a row", 0, rig.radio.repeats)
    }

    // Sync

    @Test fun `syncs in two stages and sets the clock`() = check {
        radio.others += proto { message(4) { int(1, friend); message(2) { string(2, "Jake"); string(3, "JK"); bytes(8, psk) }; int(9, 1) } }
        start()
        assertEquals(listOf(69420L, 69421L), radio.nonces)
        assertEquals(wall0 / 1000, radio.clock)
        assertEquals(8, session.channels.value.size)
        assertEquals(LoraInfo(true, 0, 1, 4, 0), session.lora.value)
        assertEquals(RadioStatus(LinkState.READY, firmware = radio.firmware, node = radio.node), session.status.value)
        delay(10)
        assertEquals(listOf(RadioEvent.NodeKnown(friend, "Jake", "JK", true, null, 1, null, null), RadioEvent.Ready(radio.node)), events)
    }

    @Test fun `a radio that goes quiet during sync is given up on`() = check {
        radio.frozen = true
        away = true
        start()
        away = false
        until { links == 2 }
        assertTrue(now() in 25_000..35_000)
        radio.frozen = false
        ready()
    }

    @Test fun `says when the firmware is too old`() = check {
        radio.firmware = "2.7.15.567b8ea"
        start()
        assertTrue(session.status.value.note!!.contains("2.7.15"))
    }

    // Sending

    @Test fun `texts keep to the radio's limit`() = check {
        start()
        repeat(5) { text("$it") }
        until { radio.aired.size == 5 }
        assertEquals(0, radio.refused)
        assertEquals(listOf("0", "1", "2", "3", "4"), aired())
        assertTrue(radio.aired.zipWithNext { a, b -> b.at - a.at }.all { it in 2_000..2_600 })
    }

    @Test fun `alerts, places and private packets are held back, and one port doesn't block another`() = check {
        start()
        val from = now()
        for (port in listOf(Port.ALERT, Port.WAYPOINT, Port.PRIVATE)) repeat(2) { session.send(OutPacket(port, byteArrayOf(it.toByte()))) }
        text("quick")
        until { radio.aired.size == 7 }
        assertEquals(0, radio.refused)
        assertTrue(radio.aired.first { it.port == Port.TEXT }.at - from < 500)
        for ((port, gap) in listOf(Port.ALERT to 10_000L, Port.WAYPOINT to 10_000L, Port.PRIVATE to 1_990L))
            radio.aired.filter { it.port == port }.let { (a, b) -> assertTrue("$port", b.at - a.at in gap..gap + 1_000) }
    }

    @Test fun `limits carry over a reconnect`() = check {
        start()
        text("a")
        until { radio.aired.size == 1 }
        radio.drop()
        text("b")
        until { radio.aired.size == 2 }
        assertEquals(0, radio.refused)
    }

    @Test fun `an SOS jumps the queue`() = check {
        start()
        radio.hideStatus = true
        repeat(6) { text("$it") }
        until { radio.aired.size == 1 }
        // The radio still owes an answer for the first text.
        val at = now()
        session.send(OutPacket(Port.ALERT, "SOS".encodeToByteArray(), wantAck = true, hopLimit = 7, lane = Lane.SOS))
        until { radio.aired.size == 2 }
        assertEquals("SOS", aired().last())
        assertTrue(now() - at < 100)
        radio.aired.last().let { assertEquals(7, it.hopLimit); assertEquals(110, it.priority) }
        assertEquals(4, radio.aired.first().hopLimit)
    }

    @Test fun `background goes last`() = check {
        away = true
        start()
        session.send(OutPacket(Port.WAYPOINT, byteArrayOf(1), lane = Lane.BACKGROUND))
        text("hello")
        session.send(OutPacket(Port.ALERT, byteArrayOf(2), lane = Lane.SOS))
        away = false
        until { radio.aired.size == 3 }
        assertEquals(listOf(Port.ALERT, Port.TEXT, Port.WAYPOINT), radio.aired.map { it.port })
    }

    @Test fun `cleared packets never go out`() = check {
        away = true
        start()
        text("old")
        session.send(OutPacket(Port.POSITION, byteArrayOf(1), lane = Lane.BACKGROUND))
        session.clearQueue { it.port == Port.POSITION }
        text("new")
        away = false
        until { radio.aired.size == 2 }
        delay(30_000)
        assertEquals(listOf("old", "new"), aired())
    }

    @Test fun `a cleared packet isn't tried again`() = check {
        start()
        // Turned away by the radio, waiting for its second try.
        radio.refuseNext = 1
        text("refused")
        until { radio.heard.size == 1 }
        delay(100)
        session.clearQueue { true }
        delay(60_000)
        assertEquals(1, radio.heard.size)
        // Lost on the way, with no answer yet.
        radio.loseNext = 1
        text("lost")
        until { radio.heard.size == 2 }
        session.clearQueue { true }
        delay(60_000)
        assertEquals(2, radio.heard.size)
        // Unanswered when the link drops.
        radio.loseNext = 1
        text("dropped")
        until { radio.heard.size == 3 }
        session.clearQueue { true }
        radio.drop()
        until { links == 2 }
        ready()
        delay(60_000)
        assertEquals(3, radio.heard.size)
        assertTrue(radio.aired.isEmpty())
        text("still works")
        until { aired() == listOf("still works") }
    }

    @Test fun `only the newest waiting position is kept`() = check {
        away = true
        start()
        repeat(5) { session.send(OutPacket(Port.POSITION, byteArrayOf(it.toByte()), lane = Lane.BACKGROUND)) }
        session.send(OutPacket(Port.POSITION, byteArrayOf(9), to = friend, lane = Lane.BACKGROUND))
        away = false
        until { radio.aired.size == 2 }
        delay(30_000)
        assertEquals(listOf(4, 9), radio.aired.map { it.payload[0].toInt() })
    }

    @Test fun `a refused packet goes again under a new id and keeps its name in the app`() = check {
        start()
        radio.refuseNext = 2
        val id = text("hi")
        until { radio.aired.size == 1 }
        assertEquals(3, radio.heard.map { it.id }.toSet().size)
        val airId = radio.aired.single().id
        assertNotEquals(id, airId)
        radio.answer(airId)
        until { "relayed" in about(id) }
        assertFalse("failed" in about(id))
        // Someone replies to the id they saw, and we reply to the id we know.
        radio.packet(friend, Port.TEXT, "yo".encodeToByteArray(), replyId = airId)
        until { events.last() is RadioEvent.Packet }
        assertEquals(id, (events.last() as RadioEvent.Packet).replyId)
        session.send(OutPacket(Port.TEXT, "ok".encodeToByteArray(), replyId = id))
        until { radio.aired.size == 2 }
        assertEquals(airId, radio.aired.last().replyId)
    }

    @Test fun `a packet the radio lost is sent again with the same id`() = check {
        start()
        radio.loseNext = 1
        val id = text("hi")
        until { radio.aired.size == 1 }
        assertEquals(listOf(id, id), radio.heard.map { it.id })
        assertTrue(radio.heartbeats > 0)
        until { about(id) == listOf("sending") }
    }

    @Test fun `without any confirmation it says so`() = check {
        start()
        radio.hideStatus = true
        val id = text("hi")
        until { about(id) == listOf("failed") }
        assertEquals(1, radio.aired.size)
        // Later proof still counts.
        radio.answer(id)
        until { about(id) == listOf("failed", "relayed") }
    }

    @Test fun `a full radio is tried again, a transmitter that's off is not`() = check {
        start()
        radio.queueResult = Err.QUEUE_FULL
        val a = text("a")
        until { radio.heard.size == 1 }
        radio.queueResult = 0
        until { about(a) == listOf("sending") }
        radio.queueResult = Err.TX_OFF
        val b = text("b")
        until { about(b) == listOf("failed") }
        assertEquals("This radio's transmitter is turned off.", events.filterIsInstance<RadioEvent.Failed>().single().reason)
    }

    @Test fun `too long a message fails at once`() = check {
        start()
        val id = text("x".repeat(234))
        until { about(id) == listOf("failed") }
        assertTrue(radio.heard.isEmpty())
    }

    // Answers

    @Test fun `relayed and delivered mean different things and never go back`() = check {
        start()
        val dm = text("psst", friend)
        until { about(dm) == listOf("sending") }
        radio.answer(dm)
        until { about(dm) == listOf("sending", "relayed") }
        radio.answer(dm, from = friend)
        until { about(dm).last() == "delivered" }
        radio.answer(dm)
        radio.answer(dm, Err.MAX_RETRANSMIT)
        delay(200_000)
        assertEquals(listOf("sending", "relayed", "delivered"), about(dm))
        assertEquals(friend, events.filterIsInstance<RadioEvent.Delivered>().single().by)
    }

    @Test fun `no relay heard is not the same as failed`() = check {
        start()
        val group = text("all")
        until { about(group).isNotEmpty() }
        radio.answer(group, Err.MAX_RETRANSMIT)
        val dm = text("you", friend)
        until { about(dm).isNotEmpty() }
        radio.answer(dm, 39)
        until { about(dm).size == 2 }
        assertEquals(listOf("sending", "no relay"), about(group))
        assertEquals(listOf("sending", "failed"), about(dm))
        assertEquals("Your radio doesn't have their key yet. It arrives when their radio is next heard.", events.filterIsInstance<RadioEvent.Failed>().last().reason)
    }

    @Test fun `an answer that never comes ends as no relay`() = check {
        start()
        val a = text("a")
        val quiet = text("b", ack = false)
        until { about(a).size == 2 }
        assertEquals("no relay", about(a).last())
        assertEquals(listOf("sending"), about(quiet))
    }

    @Test fun `a reply to a request proves it arrived`() = check {
        start()
        val id = session.send(OutPacket(Port.POSITION, ByteArray(0), friend, wantResponse = true))
        until { about(id) == listOf("sending") }
        radio.packet(friend, Port.POSITION, byteArrayOf(1), to = radio.node, requestId = id)
        until { about(id).last() == "delivered" }
        assertTrue(events.any { it is RadioEvent.Packet && it.port == Port.POSITION })
    }

    // Dropped links

    @Test fun `a drop mid-queue loses nothing and repeats nothing`() = check {
        start()
        radio.hideStatus = true
        val ids = (0..4).map { text("$it") }
        until { radio.aired.size == 1 }
        radio.drop()
        radio.hideStatus = false
        until { ids.all { "sending" in about(it) } }
        assertEquals(2, links)
        // The first may have gone out already, so it reuses its id and others ignore the copy.
        assertEquals(listOf(ids[0]) + ids, radio.aired.map { it.id })
        assertEquals(0, radio.refused)
    }

    @Test fun `messages written while away go out in order`() = check {
        away = true
        start()
        repeat(3) { text("$it") }
        delay(600_000)
        away = false
        until { radio.aired.size == 3 }
        assertEquals(listOf("0", "1", "2"), aired())
    }

    @Test fun `a lost notification is caught by the slow check`() = check {
        start()
        delay(1_000)
        radio.silentNews = true
        radio.packet(friend, Port.TEXT, byteArrayOf(1))
        until(50) { events.any { it is RadioEvent.Packet } }
    }

    // Which key a packet may use

    private fun Rig.groupText(s: String, lane: Lane = Lane.NORMAL, port: Int = Port.TEXT) =
        session.send(OutPacket(port, s.encodeToByteArray(), wantAck = true, lane = lane, channelKey = psk.copyOf()))

    @Test fun `group messages never reach another radio's public channel`() = check {
        start()
        assertTrue(session.writeChannel(Codec.crewChannel(psk)))
        radio.hideStatus = true
        val ids = (1..3).map { groupText("secret $it") }
        groupText("SOS", Lane.SOS, Port.ALERT)
        groupText("place", Lane.BACKGROUND, Port.POSITION)
        until { radio.aired.isNotEmpty() }
        away = true
        radio.drop()
        until { session.status.value.state == LinkState.LOST }
        // What choosing a different radio does.
        val old = radio
        radio = FakeRadio(now).also { it.node = 0x55667788 }
        session.forgetRadio()
        away = false
        ready()
        session.send(OutPacket(Port.WAYPOINT, byteArrayOf(1)))
        delay(120_000)
        assertEquals(listOf(Port.WAYPOINT), radio.aired.map { it.port })
        // They go out once this radio has the group's channel. The old position doesn't.
        assertTrue(session.writeChannel(Codec.crewChannel(psk)))
        until { ids.all { "sending" in about(it) } }
        delay(60_000)
        assertTrue(radio.aired.drop(1).all { it.key.contentEquals(psk) } && old.aired.all { it.key.contentEquals(psk) })
        assertTrue(radio.aired.none { it.port == Port.POSITION })
        assertTrue(radio.aired.any { it.port == Port.ALERT })
    }

    @Test fun `group messages wait when the radio was reset while away`() = check {
        start()
        assertTrue(session.writeChannel(Codec.crewChannel(psk)))
        away = true
        radio.drop()
        groupText("secret")
        val before = FakeRadio(now)
        radio.channels[0] = before.channels[0]
        delay(5_000)
        away = false
        ready()
        delay(60_000)
        assertTrue(radio.heard.isEmpty())
        // The rest of the queue isn't held up by it.
        text("open")
        until { aired() == listOf("open") }
    }

    @Test fun `nothing slips out while the channel is being changed back`() {
        for (head in 0L..60L step 3) check {
            start()
            val public = session.channels.value[0]
            assertTrue(session.writeChannel(Codec.crewChannel(psk)))
            repeat(8) { n -> groupText("t$n"); session.send(OutPacket(Port.PRIVATE, byteArrayOf(1), channelKey = psk)); groupText("w", port = Port.WAYPOINT) }
            delay(4_580 + head)
            assertTrue(session.writeChannel(public))
            delay(60_000)
            assertTrue(radio.heard.isNotEmpty())
            assertTrue("$head", radio.heard.all { it.key.contentEquals(psk) })
        }
    }

    @Test fun `a refused or unanswered channel change doesn't block the group for good`() = check {
        start()
        assertTrue(session.writeChannel(Codec.crewChannel(psk)))
        val other = Codec.crewChannel(ByteArray(32) { 9 })
        radio.refuseChannel = true
        assertFalse(session.writeChannel(other))
        groupText("a")
        until(5) { aired() == listOf("a") }
        radio.ignoreAdmin = true
        assertFalse(session.writeChannel(other))
        groupText("b")
        delay(20_000)
        assertEquals(listOf("a"), aired())
        radio.ignoreAdmin = false
        until(60) { aired() == listOf("a", "b") }
    }

    @Test fun `a packet called off while it waits its turn isn't written`() = check {
        start()
        delay(1_000)
        // Asking for a setting keeps the radio busy for a few milliseconds.
        test.backgroundScope.launch { session.setScreenSeconds(600) }
        delay(2)
        text("no")
        delay(2)
        session.clearQueue { it.port == Port.TEXT }
        text("yes")
        until { radio.heard.isNotEmpty() }
        delay(5_000)
        assertEquals(listOf("yes"), radio.heard.map { it.text })
    }

    @Test fun `packets compare by content`() {
        assertEquals(OutPacket(1, byteArrayOf(1), channelKey = byteArrayOf(2)), OutPacket(1, byteArrayOf(1), channelKey = byteArrayOf(2)))
        assertNotEquals(OutPacket(1, byteArrayOf(1), channelKey = byteArrayOf(2)), OutPacket(1, byteArrayOf(1)))
    }

    // Receiving

    @Test fun `each packet is handed out once, even after a resync`() = check {
        start()
        radio.packet(friend, Port.TEXT, "hi".encodeToByteArray(), id = 5)
        radio.packet(friend, Port.TEXT, "hi".encodeToByteArray(), id = 5)
        delay(1_000)
        radio.drop()
        until { links == 2 }
        ready()
        radio.packet(friend, Port.TEXT, "hi".encodeToByteArray(), id = 5)
        radio.packet(77, Port.TEXT, "hi".encodeToByteArray(), id = 5)
        radio.packet(radio.node, Port.TEXT, "mine".encodeToByteArray(), id = 6)
        delay(1_000)
        val got = events.filterIsInstance<RadioEvent.Packet>()
        assertEquals(listOf(friend, 77L), got.map { it.from })
        assertEquals(1, got[0].hops)
        assertNull(got[0].rxTimeMs)
    }

    @Test fun `own telemetry is the radio's battery`() = check {
        start()
        radio.packet(radio.node, Port.TELEMETRY, proto { message(2) { int(1, 101) } })
        until { session.status.value.charging }
        assertEquals(100, session.status.value.battery)
        radio.packet(radio.node, Port.TELEMETRY, proto { message(2) { int(1, 63) } })
        until { session.status.value.battery == 63 }
        assertFalse(session.status.value.charging)
        assertTrue(events.none { it is RadioEvent.Packet })
    }

    @Test fun `a new name brings its key along`() = check {
        start()
        radio.packet(friend, Port.NODEINFO, proto { string(2, "Jake"); string(3, "JK"); bytes(8, psk) })
        until { events.any { it is RadioEvent.NodeKnown && it.hasKey && it.longName == "Jake" } }
    }

    // Settings

    @Test fun `the crew channel is written and read back`() = check {
        start()
        val before = session.channels.value[0]
        assertTrue(session.writeChannel(Codec.crewChannel(psk)))
        assertEquals(Codec.crewChannel(psk), radio.channels[0])
        assertEquals(Codec.crewChannel(psk), session.channels.value[0])
        assertEquals(1, radio.admin.count { it.has(33) })
        assertTrue(session.writeChannel(before))
        assertArrayEquals(before.settingsRaw, radio.channels[0].settingsRaw)
        assertEquals(1, links)
    }

    @Test fun `precision changes without a restart`() = check {
        start()
        assertTrue(session.writeChannel(Codec.crewChannel(psk)))
        for (p in listOf(Codec.HIDDEN, Codec.EXACT)) {
            assertTrue(session.writeChannel(session.channels.value[0].copy(positionPrecision = p)))
            assertEquals(Codec.crewChannel(psk, precision = p), radio.channels[0])
            assertEquals(p, session.channels.value[0].positionPrecision)
        }
        assertEquals(1, links)
    }

    @Test fun `roles that don't suit a crew are pointed out`() = check {
        radio.config[ConfigPart.DEVICE] = proto { int(1, 2) }
        start()
        for ((role, word) in listOf(2 to "router", 11 to "late router", 1 to "client mute")) {
            radio.config[ConfigPart.DEVICE] = proto { int(1, role) }
            val before = links
            radio.drop()
            until { links == before + 1 }
            ready()
            assertTrue(session.status.value.note!!.contains(word))
        }
        radio.config[ConfigPart.DEVICE] = proto { int(1, 0); int(7, 900) }
        radio.drop()
        until { links == 5 }
        ready()
        assertNull(session.status.value.note)
    }

    private val Rig.channelWrites get() = radio.admin.count { it.has(33) }

    @Test fun `a channel that's already there isn't written again`() = check {
        start()
        val original = session.channels.value[0]
        repeat(3) { assertTrue(session.writeChannel(original)) }
        assertEquals(0, channelWrites)
        repeat(3) { assertTrue(session.writeChannel(Codec.crewChannel(psk))) }
        assertEquals(1, channelWrites)
        // A setting the app doesn't show still matters: this one would copy messages to the internet.
        radio.channels[0] = Wire.readSettings(0, 1, patch(radio.channels[0].settingsRaw!!, 5) { bool(5, true) })
        repeat(2) { assertTrue(session.writeChannel(Codec.crewChannel(psk))) }
        assertEquals(2, channelWrites)
        assertFalse(ProtoIn(radio.channels[0].settingsRaw!!).bool(5))
    }

    @Test fun `a backup the radio changes a little isn't rewritten forever`() = check {
        radio.blurs = true
        start()
        val backup = ChannelInfo(0, 1, "", byteArrayOf(1), 32)
        repeat(4) {
            assertTrue(session.writeChannel(backup))
            radio.drop()
            delay(100)
            ready()
        }
        assertEquals(1, channelWrites)
        assertEquals(15, radio.channels[0].positionPrecision)
    }

    @Test fun `an unreadable setting doesn't end the connection`() = check {
        radio.config[ConfigPart.LORA] = byteArrayOf(8)
        start()
        assertNull(session.lora.value)
        assertFalse(session.setRegion(1))
        assertEquals(1, links)
    }

    @Test fun `a radio that ignores the channel is not believed`() = check {
        start()
        radio.ignoreAdmin = true
        assertFalse(session.writeChannel(Codec.crewChannel(psk)))
        assertEquals(1, session.channels.value[0].psk.size)
    }

    @Test fun `a managed radio is left alone`() = check {
        radio.config[ConfigPart.SECURITY] = proto { bool(4, true) }
        start()
        assertFalse(session.writeChannel(Codec.crewChannel(psk)))
        assertTrue(session.status.value.note!!.startsWith("This radio is locked"))
        assertTrue(radio.admin.isEmpty())
        until { events.any { it is RadioEvent.Notice } }
    }

    @Test fun `screen time survives the restart and keeps the other settings`() = check {
        start()
        assertTrue(session.setScreenSeconds(30))
        assertEquals(2, links)
        assertArrayEquals(proto { int(1, 30); bool(5, true); int(6, 1); int(888, 9) }, radio.config[ConfigPart.DISPLAY])
        // Already right, so no second restart.
        assertTrue(session.setScreenSeconds(30))
        assertEquals(1, radio.admin.count { it.has(34) })
    }

    @Test fun `setting a region keeps the rest and lets waiting messages go`() = check {
        radio.config[ConfigPart.LORA] = proto { bool(1, true); int(3, 250); int(8, 4); int(10, 27); int(777, 5) }
        start()
        assertTrue(session.status.value.regionNeeded)
        val id = text("waiting")
        delay(30_000)
        assertTrue(radio.heard.isEmpty())
        assertTrue(session.setRegion(1))
        assertFalse(session.status.value.regionNeeded)
        assertArrayEquals(proto { bool(1, true); int(3, 250); int(8, 4); int(10, 27); int(777, 5); int(7, 1); bool(9, true) }, radio.config[ConfigPart.LORA])
        // The channel is written while the radio is about to restart.
        assertTrue(session.restarting)
        assertTrue(session.writeChannel(Codec.crewChannel(psk)))
        until { links == 2 && "sending" in about(id) }
        assertEquals(Codec.crewChannel(psk), radio.channels[0])
    }

    @Test fun `the radio's number can change without a reconnect`() = check {
        radio.restartsOnLora = false
        radio.config[ConfigPart.LORA] = proto { bool(1, true) }
        start()
        assertTrue(session.setRegion(1))
        until { events.last() == RadioEvent.Ready(0x11223344) }
        assertEquals(0x11223344L, session.status.value.node)
        assertTrue(session.writeChannel(Codec.crewChannel(psk)))
        assertEquals(1, links)
    }

    @Test fun `a new name keeps the rest of the owner`() = check {
        start()
        assertTrue(session.setOwner("Jake on the long long trail", "JAKES"))
        assertEquals("Jake on the long long tr" to "JAKE", Codec.readUserName(radio.owner))
        assertEquals(43, ProtoIn(radio.owner).int(5))
        assertEquals(32, ProtoIn(radio.owner).bytes(8).size)
        until { links == 2 }
    }

    @Test fun `matching an invite changes preset, region and slot only`() = check {
        start()
        assertTrue(session.writeLora(LoraInfo(true, 4, 3, 6, 9)))
        assertEquals(LoraInfo(true, 4, 3, 4, 9), Wire.readLora(radio.config.getValue(ConfigPart.LORA)))
        assertEquals(5, ProtoIn(radio.config.getValue(ConfigPart.LORA)).int(777))
        assertFalse(session.writeLora(LoraInfo(false, 0, 1, 3, 0)))
    }

    @Test fun `settings fail politely with no radio around`() = check {
        away = true
        start()
        assertFalse(session.setScreenSeconds(30))
        assertTrue(now() <= 21_000)
    }
}
