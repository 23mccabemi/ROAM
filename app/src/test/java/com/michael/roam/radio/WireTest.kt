package com.michael.roam.radio

import com.michael.roam.model.*
import org.junit.Assert.*
import org.junit.Test

/** Every message here is checked against bytes made with the official definitions (see [V]). */
class WireTest {
    private val point = GeoPoint(34.2257, -77.872)
    private val psk = ByteArray(32) { it.toByte() }
    private val me = 0xa1b2c3d4L
    private val them = 0xfedcba98L

    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    private fun bytes(hex: String) = hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    private inline fun <reified T : FromRadio> read(hex: String) = Wire.fromRadio(bytes(hex)) as T

    /** Same fields whatever their order. A patched message puts new fields last, which protobuf allows. */
    private fun fields(b: ByteArray, vararg into: Int): List<String> {
        val m = into.fold(ProtoIn(b)) { m, n -> m.message(n)!! }
        return m.fields.map { "${it.number}:${it.type}:${it.value}:${hex(it.bytes)}" }.sorted()
    }

    // Writing

    @Test fun `a frequency set by hand counts as custom settings`() {
        // use_preset = true, then override_frequency = 915.5
        val raw = byteArrayOf(0x08, 0x01, 0x75, 0x00, 0xE0.toByte(), 0x64, 0x44)
        assertEquals(false, Wire.readLora(raw).usePreset)
        assertEquals(true, Wire.readLora(byteArrayOf(0x08, 0x01)).usePreset)
    }

    @Test fun `position matches the official bytes`() {
        assertEquals(V.position, hex(Codec.position(Fix(point, 1766000000_500, 4.5f, -12))))
    }

    @Test fun `waypoint matches the official bytes`() {
        assertEquals(V.waypoint, hex(Codec.waypoint(3000000001, "Camp", 0x26FA, point, 1766086400_000)))
    }

    @Test fun `waypoint never turns a past expiry into no expiry`() {
        assertEquals(1000L, Codec.readWaypoint(Codec.waypoint(5, "x", 0, point, 0))!!.expireMs)
        assertNull(Codec.readWaypoint(Codec.waypoint(5, "x", 0, point, null))!!.expireMs)
    }

    @Test fun `waypoint names are cut at a character`() {
        assertEquals("a" + "\uD83C\uDFD5".repeat(7), Codec.readWaypoint(Codec.waypoint(5, "a" + "\uD83C\uDFD5".repeat(9), 0, point, null))!!.name)
    }

    @Test fun `packets match the official bytes`() {
        assertEquals(V.text, hex(Wire.toRadio(Wire.meshPacket(0xdeadbeef, BROADCAST, Port.TEXT, "Hi crew".encodeToByteArray(), 3, wantAck = true, replyId = 0x89abcdef, emoji = true))))
        assertEquals(V.sos, hex(Wire.toRadio(Wire.meshPacket(1, BROADCAST, Port.ALERT, "SOS".encodeToByteArray(), 7, wantAck = true, priority = 110))))
        assertEquals(V.wantConfig, hex(Wire.wantConfig(69420)))
        assertEquals(V.heartbeat, hex(Wire.heartbeat(5)))
    }

    @Test fun `admin messages match the official bytes`() {
        assertEquals(V.setTime, hex(Wire.setTime(1766000000)))
        assertEquals(V.getChannel3, hex(Wire.getChannel(3)))
        assertEquals(V.getOwner, hex(Wire.getOwner()))
        assertEquals(V.getDisplay, hex(Wire.getConfig(ConfigPart.DISPLAY)))
        assertEquals(V.getLora, hex(Wire.getConfig(ConfigPart.LORA)))
        assertEquals(V.setChannel, hex(Wire.setChannel(Codec.crewChannel(psk))))
        assertEquals(V.setChannel2, hex(Wire.setChannel(ChannelInfo(2, 2, "Trail", psk, 32))))
    }

    // Changing one setting

    @Test fun `region change keeps every other lora field`() {
        val sent = Wire.setConfig(ConfigPart.LORA, Wire.loraPatched(bytes(V.lora), 1))
        assertEquals(fields(bytes(V.setRegion), 34, 6), fields(sent, 34, 6))
    }

    @Test fun `matching an invite keeps other lora fields and clears a fixed frequency`() {
        val sent = Wire.setConfig(ConfigPart.LORA, Wire.loraPatched(bytes(V.lora), LoraInfo(true, 4, 1, 3, 20)))
        assertEquals(fields(bytes(V.setLora), 34, 6), fields(sent, 34, 6))
    }

    @Test fun `screen time change keeps every other display field`() {
        assertEquals(V.setScreen, hex(Wire.setConfig(ConfigPart.DISPLAY, Wire.displayPatched(bytes(V.display), 30))))
    }

    @Test fun `rename keeps every other owner field`() {
        assertEquals(V.setOwner, hex(Wire.setOwner(Wire.userPatched(bytes(V.user), "Jake", "JAKE"))))
        assertEquals(V.userRenamed, hex(Wire.userPatched(bytes(V.user), "Jake", "JAKE")))
    }

    @Test fun `patch copies unknown fields of every type byte for byte`() {
        val before = proto { int(900, 77); bytes(901, byteArrayOf(1, 2)) } + bytes("d138" + "0102030405060708") + proto { int(5, 1) }
        val after = proto { fixed(902, 9); message(7) { int(1, 3); int(99, -1) } }
        assertEquals(hex(before + proto { int(3, 8) } + after), hex(patch(before + proto { int(3, 500) } + after, 3) { int(3, 8) }))
        assertEquals(hex(before + after), hex(patch(before + proto { int(3, 500) } + after, 3) {}))
        assertEquals(hex(before + after + proto { int(3, 8) }), hex(patch(before + after, 3) { int(3, 8) }))
        assertEquals(hex(before + proto { fixed(902, 9); message(7) { int(1, 32); int(99, -1) } }), hex(patch(before + after, 7, 1) { int(1, 32) }))
    }

    @Test fun `patch creates a missing nested message and replaces repeats`() {
        assertEquals("3a020820", hex(patch(ByteArray(0), 7, 1) { int(1, 32) }))
        assertEquals("1801" + "2001", hex(patch(bytes("1805" + "1806" + "2001"), 3) { int(3, 1) }))
    }

    @Test fun `putting a channel backup back changes nothing in it`() {
        val c = read<FromRadio.Channel>(V.channel).channel
        assertEquals(V.channel.substring(8), hex(Wire.channel(c)))
        // The index and role can change while the settings stay whole.
        assertEquals(hex(c.settingsRaw!!), hex(ProtoIn(Wire.channel(c.copy(index = 0, role = 1))).bytes(2)))
    }

    // Reading

    @Test fun `reads positions`() {
        assertEquals(Fix(point, 1766000000_000, 4.5f, -12), Codec.readPosition(bytes(V.position)))
        val coarse = Codec.readPosition(bytes(V.positionCoarse))!!
        assertEquals(-33.8688, coarse.point.lat, 1e-9)
        assertEquals(151.2093, coarse.point.lon, 1e-9)
        assertEquals(1766000005_000, coarse.timeMs)
        assertEquals(730f, coarse.accuracyM!!, 2f)
    }

    @Test fun `a position without coordinates is no position`() {
        assertNull(Codec.readPosition(bytes(V.positionTimeOnly)))
        assertNull(Codec.readPosition(ByteArray(0)))
        assertNull(Codec.readPosition(proto { fixed(1, 0, always = true); fixed(2, 0, always = true) }))
        assertNull(Codec.readPosition(proto { fixed(1, 950000000); fixed(2, 1) }))
        assertNull(Codec.readPosition(bytes("0d68")))
    }

    @Test fun `reads waypoints`() {
        assertEquals(WaypointInfo(3000000001, "Camp", 0x26FA, point, 1766086400_000), Codec.readWaypoint(bytes(V.waypointFull)))
    }

    @Test fun `reads names and battery`() {
        assertEquals("Old name" to "OLD", Codec.readUserName(bytes(V.user)))
        assertTrue(Codec.userHasKey(bytes(V.user)))
        assertNull(Codec.readUserName(ByteArray(0)))
        assertEquals(101, Codec.readBattery(bytes(V.telemetry)))
        assertNull(Codec.readBattery(bytes(V.telemetryEnv)))
    }

    @Test fun `reads what the radio says about itself`() {
        assertEquals(me, read<FromRadio.MyInfo>(V.myInfo).node)
        assertEquals("2.7.26.54e0d8d", read<FromRadio.Metadata>(V.metadata).firmware)
        assertEquals(69421L, read<FromRadio.Complete>(V.complete).nonce)
        assertEquals("Duty cycle limit exceeded.", read<FromRadio.Notification>(V.notification).text)
        // This one has a frequency set by hand, so its preset doesn't count.
        assertEquals(LoraInfo(false, 0, 3, 4, 7), Wire.readLora(read<FromRadio.Config>(V.configLora).also { assertEquals(ConfigPart.LORA, it.part) }.raw))
        assertEquals(V.lora, hex(read<FromRadio.Config>(V.configLora).raw))
        read<FromRadio.Config>(V.configSecurity).let { assertEquals(ConfigPart.SECURITY, it.part); assertTrue(ProtoIn(it.raw).bool(4)) }
        read<FromRadio.Queue>(V.queueStatus).let { assertEquals(0, it.res); assertEquals(0xdeadbeef, it.packetId) }
        assertEquals(Err.QUEUE_FULL, read<FromRadio.Queue>(V.queueFull).res)
    }

    @Test fun `reads channels`() {
        assertEquals(ChannelInfo(1, 2, "Admin", byteArrayOf(1), 13), read<FromRadio.Channel>(V.channel).channel)
        assertEquals(ChannelInfo(7, 0, "", ByteArray(0), null), read<FromRadio.Channel>(V.channelBlank).channel)
    }

    @Test fun `reads nodes`() {
        val n = read<FromRadio.Node>(V.nodeInfo).node
        assertEquals(listOf(them, "Old name", "OLD", true, 1766000100L, 0, 87), listOf(n.num, n.longName, n.shortName, n.hasKey, n.lastHeard, n.hops, n.battery))
        assertEquals(Fix(point, 1766000000_000, null, 12), n.fix)
        val thin = read<FromRadio.Node>(V.nodeThin).node
        assertEquals(listOf(5L, "", false, null, null, null), listOf(thin.num, thin.longName, thin.hasKey, thin.hops, thin.battery, thin.fix))
    }

    @Test fun `reads packets`() {
        val p = read<FromRadio.Packet>(V.packetText).packet
        assertEquals(listOf(them, BROADCAST, 0, 0xcafef00d, 1766000200L, 6.5f, 2, false, false), listOf(p.from, p.to, p.channel, p.id, p.rxTime, p.snr, p.hops, p.viaMqtt, p.pki))
        p.data!!.let { assertEquals(Port.TEXT, it.port); assertEquals("Hello", it.payload.decodeToString()); assertEquals(0x89abcdef, it.replyId); assertFalse(it.emoji) }
        val dm = read<FromRadio.Packet>(V.packetDm).packet
        assertEquals(listOf(me, 0L, null, true, true, true), listOf(dm.to, dm.rxTime, dm.hops, dm.viaMqtt, dm.pki, dm.data!!.emoji))
        assertNull(read<FromRadio.Packet>(V.encrypted).packet.data)
    }

    @Test fun `reads acknowledgements`() {
        val ok = read<FromRadio.Packet>(V.ack).packet
        assertEquals(0xdeadbeef, ok.data!!.requestId)
        assertEquals(0, Wire.routingError(ok.data!!.payload))
        assertEquals(39, Wire.routingError(read<FromRadio.Packet>(V.nak).packet.data!!.payload))
        assertEquals(0, Wire.routingError(ByteArray(0)))
    }

    @Test fun `things from newer firmware are skipped, never fatal`() {
        val odd = listOf(
            proto { int(1, 9); message(19) { int(1, 1) } }, // a kind this app doesn't use
            proto { int(1, 9); int(8, 1) },
            proto { int(1, 9); message(4000) { int(1, 1) } },
            ByteArray(0), bytes("08"), bytes("12ff"), bytes("0809120f0d98"), bytes("ffffffffffffffffffffff"),
        )
        odd.forEach { assertSame(FromRadio.Other, Wire.fromRadio(it)) }
        val lora = Wire.readLora(proto { bool(1, true); int(2, 250); int(7, 999); message(500) { int(1, 1) } })
        assertEquals(LoraInfo(true, 250, 999, 0, 0), lora)
    }

    @Test fun `any single damaged byte is survivable`() {
        listOf(V.nodeInfo, V.packetText, V.configLora, V.channel, V.notification).map(::bytes).forEach { good ->
            for (i in good.indices) for (x in listOf(0x00, 0x7F, 0x80, 0xFF)) Wire.fromRadio(good.copyOf().also { it[i] = x.toByte() })
            for (n in good.indices) Wire.fromRadio(good.copyOf(n))
        }
    }

    // Invites

    private val lora = LoraInfo(true, 0, 1, 3, 20)

    @Test fun `invite matches the official channel link`() {
        assertEquals("https://meshtastic.org/e/#" + V.set, Codec.invite("", psk, lora))
        assertEquals("https://meshtastic.org/e/?crew=Jake%20%26%20co%23#" + V.set, Codec.invite("Jake & co#", psk, lora))
        assertEquals("https://meshtastic.org/e/#" + V.setNoLora, Codec.invite("", psk, null))
        // Without a region, or with custom modem settings, importing would break the other radio.
        assertEquals("https://meshtastic.org/e/#" + V.setNoLora, Codec.invite("", psk, lora.copy(region = 0)))
        assertEquals("https://meshtastic.org/e/#" + V.setNoLora, Codec.invite("", psk, lora.copy(usePreset = false)))
    }

    @Test fun `invite survives the round trip`() {
        for (name in listOf("Trail crew", "Ünï + 100% & #1 = \uD83C\uDFD5", "add=true"))
            assertEquals(Invite(name, psk, "", lora), Codec.readInvite(Codec.invite(name, psk, lora)))
        assertEquals(Invite("X", psk, "", lora), Codec.readInvite("Join us: ${Codec.invite("X", psk, lora)}\nSee you there"))
    }

    @Test fun `reads every official link form`() {
        val plain = Invite(null, psk, "", lora)
        for (url in listOf("https://meshtastic.org/e/#", "https://www.meshtastic.org/e/#", "HTTPS://MESHTASTIC.ORG/E/#", "https://meshtastic.org/e#", "https://meshtastic.org/channel/e/#", "http://meshtastic.org/e/#", "https://meshtastic.org/e/?add=false#"))
            assertEquals(url, plain, Codec.readInvite(url + V.set))
        assertEquals(plain, Codec.readInvite("https://meshtastic.org/e/#" + V.set + "=="))
        for (url in listOf("https://meshtastic.org/e/?add=true#${V.set}", "https://meshtastic.org/e/#${V.set}?add=true", "https://meshtastic.org/e/#${V.set}?source=ios&add=true"))
            assertEquals(url, plain.copy(lora = null), Codec.readInvite(url))
    }

    @Test fun `a damaged crew name doesn't spoil the invite`() {
        assertEquals(Invite(null, psk, "", lora), Codec.readInvite("https://meshtastic.org/e/?crew=%ZZ#" + V.set))
    }

    @Test fun `takes the first channel only`() {
        assertEquals(Invite(null, ByteArray(16) { 9 }, "First", LoraInfo(true, 4, 3, 5, 0)), Codec.readInvite("https://meshtastic.org/e/#" + V.setTwo))
    }

    @Test fun `refuses public keys and things that aren't invites`() {
        for (text in listOf("", "hello", "https://meshtastic.org/e/", "https://meshtastic.org/e/#", "https://meshtastic.org/e/#!!!!", "https://example.com/e/#" + V.set,
            "https://meshtastic.org/v/#" + V.set, "https://meshtastic.org/e/#" + V.setPublic, "https://meshtastic.org/e/#" + V.set.dropLast(9)))
            assertNull(text, Codec.readInvite(text))
    }

    @Test fun `crew channel is private and exact`() {
        assertEquals(ChannelInfo(0, 1, "", psk, 32), Codec.crewChannel(psk))
        val s = ProtoIn(Wire.channelSettings(Codec.crewChannel(psk)))
        assertFalse(s.has(5) || s.has(6))
    }

    @Test fun `compares firmware versions`() {
        assertTrue(Session.olderThan("2.7.15.567b8ea", listOf(2, 7, 26)))
        for (v in listOf("2.7.26.54e0d8d", "2.8.0", "3.0.0", null, "", "dev"))
            assertFalse("$v", Session.olderThan(v, listOf(2, 7, 26)))
    }
}

/** Made with protobufjs from Meshtastic's own definitions. Hex, except the invites, which are base64url. */
private object V {
    const val position = "0d686d66141500ad95d118f4ffffffffffffffff0125800543692803709423"
    const val positionCoarse = "0d0008d0eb1548b5205a183a25800543693d8505436958787803980109b8010f"
    const val positionTimeOnly = "2580054369"
    const val waypoint = "0881bcc1960b15686d66141d00ad95d12080ae91ca06320443616d7045fa260000"
    const val waypointFull = "0881bcc1960b15686d66141d00ad95d12080ae91ca0628d487cb8d0a320443616d703a0b427920746865206c616b6545fa26000048325801"
    const val text = "0a2515ffffffff221508011207486920637265773defcdab89450100000035efbeadde48035001"
    const val sos = "0a1915ffffffff2207080b1203534f53350100000048075001586e"
    const val wantConfig = "18ac9e04"
    const val heartbeat = "3a020805"
    const val setTime = "dd0280054369"
    const val getChannel3 = "0804"
    const val getOwner = "1801"
    const val getDisplay = "2804"
    const val getLora = "2805"
    const val setChannel = "8a022a12261220000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f3a0208201801"
    const val setChannel2 = "8a02330802122d1220000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f1a05547261696c3a0208201802"
    const val user = "0a0921613162326333643412084f6c64206e616d651a034f4c442206010203040506282b3801422007070707070707070707070707070707070707070707070707070707070707074800"
    const val userRenamed = "0a0921613162326333643412044a616b651a044a414b452206010203040506282b3801422007070707070707070707070707070707070707070707070707070707070707074800"
    const val setOwner = "8202470a0921613162326333643412044a616b651a044a414b452206010203040506282b3801422007070707070707070707070707070707070707070707070707070707070707074800"
    const val lora = "080118fa01200b2805350000c03f38034004501b58076001680175006059447801ba06020506c00601c80601d00603d80601"
    const val setRegion = "9202363234080118fa01200b2805350000c03f380140044801501b58076001680175006059447801ba06020506c00601c80601d00603d80601"
    const val setLora = "92023332310801100418fa01200b2805350000c03f380140044801501b5814600168017801ba06020506c00601c80601d00603d80601"
    const val display = "08d80418092801300138024801580360017801"
    const val setScreen = "9202142a12081e18092801300138024801580360017801"
    const val myInfo = "08091a2b08d487cb8d0a400358f8eb016210010101010101010101010101010101016a0968656c7465632d76337802"
    const val nodeInfo = 
        "08092288010898f5f2f60f124a0a0921613162326333643412084f6c64206e616d651a034f4c442206010203040506282b3801422007070707070707070707070707070707070707070707" +
        "0707070707070707070748001a110d686d66141500ad95d1180c2580054369250000e8c02de40543693213085715ec5180401d0000204025cdcccc3e286348005001"
    const val nodeThin = "080922020805"
    const val configLora = "08092a343232080118fa01200b2805350000c03f38034004501b58076001680175006059447801ba06020506c00601c80601d00603d80601"
    const val configSecurity = "08092a2642240a2007070707070707070707070707070707070707070707070707070707070707072001"
    const val channel = "0809521d080112171201011a0541646d696e254d00000028013a04080d10011802"
    const val channelBlank = "0809520408071200"
    const val metadata = "08096a160a0e322e372e32362e3534653064386410182801482b"
    const val queueStatus = "08095a0c0800100e181020effdb6f50d"
    const val queueFull = "08095a0c08201000181020effdb6f50d"
    const val complete = "080938ad9e04"
    const val notification = "080982012708041580054369181e221a44757479206379636c65206c696d69742065786365656465642e2804"
    const val packetText = "080912410d98badcfe15ffffffff22100801120548656c6c6f3defcdab894801350df0feca3d48064369450000d040480160a6ffffffffffffffff01780398019801a80101"
    const val packetDm = 
        "0809124d0d98badcfe15d4c3b2a1220d0801120450737374450100000035070000004500000000480370018201200707070707070707070707070707070707070707070707070707070707" +
        "070707880101"
    const val ack = "0809121c0dd4c3b2a115d4c3b2a1220b08051202180035efbeadde3508000000"
    const val nak = "0809121e0dd4c3b2a115d4c3b2a1220b08051202182735efbeadde35090000005878"
    const val encrypted = "080912140d0100000015020000002a03abcdef3503000000"
    const val telemetry = "0d80054369120708651566668640"
    const val telemetryEnv = "0d800543691a050d0000ac41"
    const val set = "CiYSIAABAgMEBQYHCAkKCwwNDg8QERITFBUWFxgZGhscHR4fOgIIIBIKCAE4AUADSAFYFA"
    const val setNoLora = "CiYSIAABAgMEBQYHCAkKCwwNDg8QERITFBUWFxgZGhscHR4fOgIIIA"
    const val setTwo = "ChkSEAkJCQkJCQkJCQkJCQkJCQkaBUZpcnN0CioSIAABAgMEBQYHCAkKCwwNDg8QERITFBUWFxgZGhscHR4fGgZTZWNvbmQSCggBEAQ4A0AFSAE"
    const val setPublic = "CgMSAQESBAgBOAE"
}
