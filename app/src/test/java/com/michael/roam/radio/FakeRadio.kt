package com.michael.roam.radio

import kotlinx.coroutines.delay

/** Enough of the firmware to be awkward in the ways the firmware is: limits per port, dropped repeats, restarts. */
class FakeRadio(private val now: () -> Long) {
    class Sent(val at: Long, val id: Long, val to: Long, val port: Int, val payload: ByteArray, val hopLimit: Int, val priority: Int, val wantAck: Boolean, val replyId: Long, val key: ByteArray) {
        val text get() = payload.decodeToString()
    }

    var node = 0xa1b2c3d4L
    var firmware = "2.7.26.54e0d8d"
    val channels = Array(8) { ChannelInfo(it, if (it == 0) 1 else 0, "", if (it == 0) byteArrayOf(1) else ByteArray(0), null, if (it == 0) byteArrayOf(0x12, 1, 1) else ByteArray(0)) }
    val config = hashMapOf(
        ConfigPart.LORA to proto { bool(1, true); int(3, 250); int(7, 1); int(8, 4); bool(9, true); int(10, 27); bool(104, true); int(777, 5) },
        ConfigPart.DISPLAY to proto { int(1, 600); bool(5, true); int(6, 1); int(888, 9) },
        ConfigPart.SECURITY to proto { bytes(1, ByteArray(32) { 7 }) },
    )
    var owner = proto { string(1, "!a1b2c3d4"); string(2, "Old"); string(3, "OLD"); int(5, 43); bytes(8, ByteArray(32) { 7 }) }
    val others = ArrayList<ByteArray>()

    /** What went out over the air, refusals not included. */
    val aired = ArrayList<Sent>()
    /** Every packet that arrived for the mesh, accepted or not. */
    val heard = ArrayList<Sent>()
    val admin = ArrayList<ProtoIn>()
    val writes = ArrayList<ByteArray>()
    val nonces = ArrayList<Long>()
    var repeats = 0
    var refused = 0
    var heartbeats = 0
    var clock = 0L

    var ignoreAdmin = false
    /** Newer firmware rounds positions on public channels. */
    var blurs = false
    var refuseChannel = false
    var restartsOnLora = true
    /** Swallows the next packets, as a full Bluetooth buffer does. */
    var loseNext = 0
    /** Accepts packets but its queue status gets lost. */
    var hideStatus = false
    var queueResult = 0
    var refuseNext = 0
    var silentNews = false
    var frozen = false
    /** Called for each packet that goes out. */
    var onAir: (Sent) -> Unit = {}

    private val out = ArrayDeque<ByteArray>()
    private var link: FakeLink? = null
    private val last = ByteArray(1024)
    private val recent = ArrayDeque<Long>()
    private val portTimes = HashMap<Int, Long>()
    private var ids = 1000L
    private var restartAt = Long.MAX_VALUE

    fun connect(): Link {
        last.fill(0); recent.clear(); out.clear()
        return FakeLink().also { link = it }
    }

    fun drop() { link?.dead = true; link?.onNews?.invoke() }

    fun push(message: ByteArray) {
        out += proto { int(1, 1) } + message
        if (!silentNews) link?.onNews?.invoke()
    }

    fun packet(from: Long, port: Int, payload: ByteArray, id: Long = ++ids, to: Long = 0xFFFFFFFFL, requestId: Long = 0, replyId: Long = 0) = push(proto {
        message(2) {
            fixed(1, from); fixed(2, to)
            message(4) { int(1, port); bytes(2, payload); fixed(6, requestId); fixed(7, replyId) }
            fixed(6, id); int(9, 2); int(15, 3)
        }
    })

    fun answer(id: Long, error: Int = 0, from: Long = node) =
        packet(from, Port.ROUTING, proto { int(3, error, always = true) }, to = node, requestId = id)

    fun myInfo() = push(proto { message(3) { int(1, node) } })

    private inner class FakeLink : Link {
        override var onNews: () -> Unit = {}
        var dead = false

        private suspend fun step(ms: Long) {
            delay(ms)
            if (now() >= restartAt) { restartAt = Long.MAX_VALUE; portTimes.clear(); dead = true }
            if (dead) throw LinkLost("gone")
        }

        override suspend fun read(): ByteArray {
            step(5)
            return if (frozen) ByteArray(0) else out.removeFirstOrNull() ?: ByteArray(0)
        }

        override suspend fun write(bytes: ByteArray) {
            step(10)
            writes += bytes
            if (bytes.indices.all { bytes[it] == last[it] }) { repeats++; return }
            bytes.copyInto(last)
            val m = ProtoIn(bytes)
            if (m.has(3)) sync(m.uint(3))
            if (m.has(7)) heartbeats++
            m.message(1)?.let { receive(it) }
            step(1)
        }
    }

    private fun sync(nonce: Long) {
        nonces += nonce
        out.clear()
        myInfo()
        push(proto { message(4) { int(1, node); bytes(2, owner) } })
        if (nonce != 69421L) {
            push(proto { message(13) { string(1, firmware) } })
            channels.forEach { c -> push(proto { bytes(10, Wire.channel(c), always = true) }) }
            config.forEach { (part, raw) -> push(proto { message(5) { bytes(part, raw) } }) }
        } else others.forEach { push(it) }
        push(proto { int(7, nonce) })
    }

    private fun receive(m: ProtoIn) {
        val d = m.message(4)!!
        val p = Sent(now(), m.fixed(6), m.fixed(2), d.int(1), d.bytes(2), m.int(9), m.int(11), m.bool(10), d.fixed(7), channels[0].psk)
        if (p.port == Port.ADMIN) return admin(p, d.bool(3))
        heard += p
        if (loseNext > 0) { loseNext--; return }
        if (p.id in recent) return
        recent += p.id
        if (recent.size > 20) recent.removeFirst()
        val gap = when (p.port) { Port.TEXT -> 2_000L; Port.POSITION, Port.WAYPOINT, Port.ALERT -> 10_000L; else -> 0L }
        val before = portTimes[p.port]
        if (refuseNext > 0 || (before != null && now() - before < gap)) {
            if (refuseNext > 0) refuseNext--
            refused++
            status(p.id, 0)
            answer(p.id, Err.RATE_LIMIT)
            return
        }
        portTimes[p.port] = now()
        if (queueResult == 0) aired += p
        if (!hideStatus) status(p.id, queueResult)
        if (queueResult == 0) onAir(p)
    }

    private fun status(id: Long, res: Int) = push(proto { message(11) { int(1, res); int(2, 14); int(3, 16); int(4, id) } })

    private fun admin(p: Sent, wantResponse: Boolean) {
        check(p.to == node) { "admin message sent to someone else" }
        status(p.id, 0)
        if (ignoreAdmin || ProtoIn(config.getValue(ConfigPart.SECURITY)).bool(4)) return
        val a = ProtoIn(p.payload)
        admin += a
        fun reply(field: Int, bytes: ByteArray) {
            answer(p.id)
            packet(node, Port.ADMIN, proto { bytes(field, bytes, always = true) }, to = node, requestId = p.id)
        }
        when {
            a.has(1) -> reply(2, Wire.channel(channels[a.int(1) - 1]))
            a.has(3) -> reply(4, owner)
            a.has(5) -> (a.int(5) + 1).let { part -> reply(6, proto { bytes(part, config.getValue(part)) }) }
            a.has(32) -> { owner = a.bytes(32); restart(7_000) }
            a.has(33) -> {
                if (refuseChannel) { answer(p.id, 33); return }
                Wire.readChannel(a.message(33)!!).let {
                    val blur = blurs && it.psk.size <= 1 && (it.positionPrecision ?: 0) > 15
                    channels[it.index] = if (blur) Wire.readSettings(it.index, it.role, patch(it.settingsRaw!!, 7, 1) { int(1, 15) }) else it
                }
            }
            a.has(34) -> {
                val f = a.message(34)!!.fields.single()
                val first = f.number == ConfigPart.LORA && ProtoIn(config.getValue(ConfigPart.LORA)).int(7) == 0
                config[f.number] = f.bytes
                if (f.number == ConfigPart.DISPLAY) { restart(0); return }
                if (restartsOnLora) restart(7_000)
                else if (first) { node = 0x11223344; myInfo() }
            }
            a.has(43) -> clock = a.fixed(43)
        }
        if (wantResponse && !a.has(1) && !a.has(3) && !a.has(5)) answer(p.id)
    }

    private fun restart(ms: Long) { restartAt = now() + ms }
}
