package com.michael.roam.radio

import com.michael.roam.model.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.random.Random

/** The connection is gone. The message is written for a person. */
open class LinkLost(message: String, cause: Throwable? = null) : Exception(message, cause)

/** A live connection that carries one Meshtastic message per read or write. Every call may throw [LinkLost]. */
interface Link {
    /** Called from any thread when the radio has something to read, and when the connection dies. */
    var onNews: () -> Unit
    /** The next message, or empty when there is none. */
    suspend fun read(): ByteArray
    suspend fun write(bytes: ByteArray)
    /** Asks for a faster connection while a lot is being read. */
    fun hurry(on: Boolean) {}
}

/**
 * Meshtastic's side of the conversation: sync, the send queue, acknowledgements and settings.
 *
 * It outlives connections. [run] is called with each new [Link] and returns by throwing when that link dies.
 * Everything still waiting then goes out on the next one.
 *
 * [scope]'s dispatcher must run one thing at a time; [run] must be called on it. Other public functions can be called
 * from anywhere.
 */
class Session(
    private val scope: CoroutineScope,
    /** Milliseconds since some fixed point, including time asleep. Never jumps. */
    private val mono: () -> Long,
    /** Milliseconds since 1970. */
    private val wall: () -> Long,
    private val random: Random = Random.Default,
) {
    val status = MutableStateFlow(RadioStatus())
    val channels = MutableStateFlow<List<ChannelInfo>>(emptyList())
    val lora = MutableStateFlow<LoraInfo?>(null)

    // A channel, not a shared flow: nothing is lost if the engine starts listening late.
    private val outbox = Channel<RadioEvent>(Channel.UNLIMITED)
    /** For one collector. */
    val events: Flow<RadioEvent> = outbox.receiveAsFlow()

    /** The radio was just told something that makes it restart, so a drop is expected. */
    val restarting: Boolean get() = mono() < restartUntil
    /** The last [run] got as far as a full sync. */
    var synced = false
        private set

    private enum class Step { QUEUED, ASKED, ACCEPTED, FAILED }

    private inner class Item(val id: Long, val packet: OutPacket) {
        /** Id on the air. Changes when the radio turned the first one away, because it ignores ids it has seen. */
        var airId = id
        var step = Step.QUEUED
        var askedAt = 0L
        var nudged = false
        var silences = 0
        var refusals = 0
        var drops = 0
        var answerBy = Long.MAX_VALUE
        /** No longer wanted: if the radio didn't take it, it isn't sent again. */
        var dropped = false
        var relayed = false
        var delivered = false
        val broadcast get() = packet.to == BROADCAST
    }

    private class Reply(val error: Int, val admin: ProtoIn?)
    private class Waiter(val field: Int?, val done: CompletableDeferred<Reply> = CompletableDeferred())

    private val ready = MutableStateFlow(false)
    private var link: Link? = null
    private var wake = Channel<Unit>(Channel.CONFLATED)
    private val kick = Channel<Unit>(Channel.CONFLATED)
    private val writing = Mutex()
    private val changing = Mutex()

    private val queue = ArrayList<Item>()
    /** Written, but the radio hasn't said it took them. */
    private val asked = LinkedHashMap<Long, Item>()
    private val tracked = lru<Long, Item>(300)
    private val portFreeAt = HashMap<Int, Long>()
    private val seen = lru<Pair<Long, Long>, Unit>(1000)
    private val waiters = HashMap<Long, Waiter>()

    /** What the radio remembers of our last writes. It drops a write that matches. */
    private val lastWritten = ByteArray(1024)
    private var heartbeats = 2L

    private var node = 0L
    private var completed = 0L
    private var newChannels: HashMap<Int, ChannelInfo>? = null
    private val config = HashMap<Int, ByteArray>()
    private var owner: ByteArray? = null
    private var firmware: String? = null
    private var restartUntil = 0L
    /** A new channel 0 was sent and not read back yet, so nobody knows which key the radio uses right now. */
    private var keyInDoubt = false
    /** The last channel written and what the radio made of it, which isn't always the same. */
    private var settled: Pair<ByteArray, ByteArray?>? = null

    // Connection

    suspend fun run(link: Link): Nothing {
        synced = false
        lastWritten.fill(0)
        wake = Channel(Channel.CONFLATED)
        val news = wake
        link.onNews = { news.trySend(Unit) }
        this.link = link
        try {
            status.update { it.copy(state = LinkState.SYNCING, note = null) }
            link.hurry(true)
            sync(link)
            link.hurry(false)
            coroutineScope {
                launch { pump() }
                listen(link)
            }
        } finally {
            this.link = null
            ready.value = false
            newChannels = null
            requeueAsked()
            val gone = LinkLost("The radio disconnected.")
            waiters.values.forEach { it.done.completeExceptionally(gone) }
            waiters.clear()
        }
    }

    /** Forgets what belongs to one particular radio. Waiting messages stay for the next one, but old positions aren't worth it. */
    fun forgetRadio() {
        queue.removeAll { it.packet.lane == Lane.BACKGROUND }
        keyInDoubt = false
        settled = null
        node = 0
        channels.value = emptyList()
        lora.value = null
        config.clear()
        owner = null
        firmware = null
        portFreeAt.clear()
        restartUntil = 0
        status.value = RadioStatus()
    }

    fun notice(text: String) = emit(RadioEvent.Notice(text))

    private suspend fun sync(link: Link) {
        newChannels = HashMap()
        stage(link, SETTINGS_ONLY)
        if (node == 0L) throw LinkLost("The radio didn't say which one it is.")
        // Even when empty: what the radio had last time proves nothing now.
        channels.value = newChannels?.values?.sortedBy { it.index }.orEmpty()
        newChannels = null
        keyInDoubt = false
        // Most radios have no clock of their own. Done before the node list so its times make sense.
        write(adminPacket(newId(), Wire.setTime(wall() / 1000), wantResponse = false))
        stage(link, NODES_ONLY)

        synced = true
        restartUntil = 0
        status.update { it.copy(state = LinkState.READY, note = standingNote()) }
        ready.value = true
        emit(RadioEvent.Ready(node))
    }

    private suspend fun stage(link: Link, nonce: Long) {
        completed = 0
        write(Wire.wantConfig(nonce))
        var lastNews = mono()
        while (completed != nonce) {
            val b = link.read()
            if (b.isNotEmpty()) {
                lastNews = mono()
                handle(b)
            } else {
                // Empty only means the radio hasn't caught up yet.
                if (mono() - lastNews > STALL_MS) throw LinkLost("The radio stopped answering.")
                withTimeoutOrNull(200) { wake.receive() }
            }
        }
    }

    private suspend fun listen(link: Link): Nothing {
        while (true) {
            while (true) {
                val b = link.read()
                if (b.isEmpty()) break
                handle(b)
            }
            withTimeoutOrNull(SAFETY_READ_MS) { wake.receive() }
        }
    }

    /** The radio silently drops a write that repeats the one before, so something harmless goes in between. */
    private suspend fun write(bytes: ByteArray) { writeIf(bytes) { true } }

    /** [stillFine] is asked at the last moment, after waiting for other writes. False when it said no. */
    private suspend fun writeIf(bytes: ByteArray, stillFine: () -> Boolean): Boolean = writing.withLock {
        val link = link ?: throw LinkLost("The radio isn't connected.")
        if (!stillFine()) return@withLock false
        try {
            if (bytes.indices.all { bytes[it] == lastWritten[it] }) put(link, Wire.heartbeat(heartbeats++))
            put(link, bytes)
            true
        } catch (e: LinkLost) {
            wake.trySend(Unit)
            throw e
        }
    }

    private suspend fun put(link: Link, bytes: ByteArray) {
        link.write(bytes)
        bytes.copyInto(lastWritten)
    }

    private fun role() = config[ConfigPart.DEVICE]?.let { ProtoIn(it).int(1) }

    private fun standingNote(): String? = when {
        config[ConfigPart.SECURITY]?.let { ProtoIn(it).bool(4) } == true -> MANAGED
        role() == 2 -> "This radio is set up as a router, so it ignores some of ROAM's messages. Set its role to client in the Meshtastic app."
        role() == 11 -> "This radio is set up as a late router, which is meant for fixed relays and can slow the group's messages. Set its role to client in the Meshtastic app."
        role() == 1 -> "This radio is set to client mute, so it doesn't pass on messages for the rest of the group. Set its role to client in the Meshtastic app."
        olderThan(firmware, MIN_FIRMWARE) -> "This radio's firmware is $firmware. Update it to 2.7.26 or later, or some features won't work."
        else -> null
    }

    // Sending

    fun send(packet: OutPacket): Long {
        val id = newId()
        scope.launch { enqueue(Item(id, packet)) }
        return id
    }

    fun clearQueue(match: (OutPacket) -> Boolean) {
        scope.launch {
            queue.removeAll { match(it.packet) }
            // Already written to the radio. It may go out once, but never again.
            asked.values.filter { match(it.packet) }.forEach { it.dropped = true }
            kick.trySend(Unit)
        }
    }

    private fun enqueue(item: Item) {
        val p = item.packet
        if (p.payload.size > Wire.MAX_PAYLOAD) {
            // The radio wouldn't even say no to this.
            emit(RadioEvent.Failed(item.id, Wire.reason(Err.TOO_LARGE, item.broadcast), false))
            return
        }
        if (p.lane == Lane.BACKGROUND && p.port == Port.POSITION)
            queue.removeAll { it.packet.lane == Lane.BACKGROUND && it.packet.port == Port.POSITION && it.packet.to == p.to }
        queue += item
        kick.trySend(Unit)
    }

    private suspend fun pump(): Nothing {
        while (true) {
            giveUpWaiting()
            val next = pick()
            if (next != null) { transmit(next); continue }
            val at = nextDeadline()
            if (at == Long.MAX_VALUE) kick.receive()
            else withTimeoutOrNull((at - mono()).coerceAtLeast(1)) { kick.receive() }
        }
    }

    private fun mayTransmit() = lora.value?.region != 0

    private fun keyFits(p: OutPacket): Boolean {
        val key = p.channelKey ?: return true
        return !keyInDoubt && channels.value.firstOrNull { it.index == 0 }?.psk.contentEquals(key)
    }

    private fun pick(): Item? {
        if (!mayTransmit()) return null
        val now = mono()
        val free = asked.isEmpty()
        // An SOS doesn't wait for the radio to finish thinking about something else.
        val sosFree = asked.values.none { it.packet.lane == Lane.SOS }
        return queue.filter { keyFits(it.packet) && (if (it.packet.lane == Lane.SOS) sosFree else free) && freeAt(it) <= now }.minByOrNull { it.packet.lane }
    }

    private fun freeAt(item: Item) = portFreeAt[item.packet.port] ?: 0L

    private fun holdPort(port: Int) {
        val gap = GAPS[port] ?: return
        portFreeAt[port] = maxOf(portFreeAt[port] ?: 0L, mono() + gap)
    }

    private fun nextDeadline(): Long {
        val now = mono()
        val ports = if (mayTransmit()) queue.filter { keyFits(it.packet) }.map { freeAt(it) }.filter { it > now } else emptyList()
        val answers = asked.values.map { it.askedAt + if (it.nudged) STATUS_MS else NUDGE_MS }
        return (ports + answers + tracked.values.map { it.answerBy }).minOrNull() ?: Long.MAX_VALUE
    }

    private suspend fun transmit(item: Item) {
        val p = item.packet
        queue.remove(item)
        item.step = Step.ASKED
        item.askedAt = mono()
        item.nudged = false
        asked[item.airId] = item
        tracked[item.airId] = item
        val freeBefore = portFreeAt[p.port]
        holdPort(p.port)
        val written = writeIf(Wire.toRadio(Wire.meshPacket(
            id = item.airId, to = p.to, port = p.port, payload = p.payload,
            // Left at 0, a packet without want_ack would never be relayed at all.
            hopLimit = (p.hopLimit ?: lora.value?.hopLimit ?: 0).takeIf { it in 1..7 } ?: Codec.DEFAULT_HOPS,
            wantAck = p.wantAck, wantResponse = p.wantResponse,
            priority = when (p.lane) { Lane.SOS -> 110; Lane.NORMAL -> 0; Lane.BACKGROUND -> 10 },
            replyId = p.replyId?.let { airIdOf(it) } ?: 0, emoji = p.emoji,
        ))) { !item.dropped && mayTransmit() && keyFits(p) }
        if (!written) {
            // Something changed while it waited its turn.
            asked.remove(item.airId)
            if (freeBefore == null) portFreeAt.remove(p.port) else portFreeAt[p.port] = freeBefore
            item.step = Step.QUEUED
            if (!item.dropped) queue.add(0, item)
            return
        }
        // The radio counts from when it got the packet, which can be well after the write began.
        holdPort(p.port)
    }

    private fun onQueueStatus(res: Int, airId: Long) {
        val item = asked.remove(airId) ?: return
        holdPort(item.packet.port)
        when (res) {
            Err.NONE, Err.HANDLED_LOCALLY -> {
                item.step = Step.ACCEPTED
                if (item.packet.wantAck) item.answerBy = mono() + ANSWER_MS
                emit(RadioEvent.Sending(item.id))
            }
            Err.QUEUE_FULL -> sendAgain(item, BUSY_MS, Wire.queueReason(res, item.broadcast))
            else -> scope.launch {
                // A clearer reason usually follows as a routing error.
                delay(1500)
                if (item.step != Step.FAILED && item.airId == airId) fail(item, Wire.queueReason(res, item.broadcast), false)
            }
        }
        kick.trySend(Unit)
    }

    /** The radio turned it away. It remembers ids, so the next try needs a new one. */
    private fun sendAgain(item: Item, waitMs: Long, reason: String) {
        asked.remove(item.airId)
        item.answerBy = Long.MAX_VALUE
        if (item.dropped) return
        if (item.packet.lane != Lane.SOS && ++item.refusals > MAX_REFUSALS) return fail(item, reason, false)
        item.airId = newId()
        item.step = Step.QUEUED
        portFreeAt[item.packet.port] = maxOf(portFreeAt[item.packet.port] ?: 0L, mono() + waitMs)
        queue.add(0, item)
        kick.trySend(Unit)
    }

    private fun requeueAsked() {
        // Same id as before: if the radio did send it, everyone will recognise the copy.
        val back = asked.values.toList()
        asked.clear()
        back.filter { it.step == Step.ASKED }.asReversed().forEach {
            if (it.dropped) Unit
            else if (++it.drops > MAX_DROPS) fail(it, NOT_CONFIRMED, false)
            else if (it.packet.lane == Lane.BACKGROUND && queue.any { q -> q.packet.lane == Lane.BACKGROUND && q.packet.port == it.packet.port && q.packet.to == it.packet.to }) Unit
            else { it.step = Step.QUEUED; queue.add(0, it) }
        }
    }

    private fun giveUpWaiting() {
        val now = mono()
        for (item in asked.values.toList()) {
            val waited = now - item.askedAt
            if (waited >= STATUS_MS) {
                asked.remove(item.airId)
                // Sending the same id again is safe: a radio that already has it ignores the copy.
                if (item.dropped) Unit
                else if (++item.silences < 2) { item.step = Step.QUEUED; queue.add(0, item) }
                else fail(item, NOT_CONFIRMED, false)
            } else if (waited >= NUDGE_MS && !item.nudged) {
                // In case the notification got lost.
                item.nudged = true
                wake.trySend(Unit)
            }
        }
        for (item in tracked.values.toList()) if (item.answerBy <= now) {
            item.answerBy = Long.MAX_VALUE
            fail(item, Wire.reason(Err.MAX_RETRANSMIT, item.broadcast), true)
        }
    }

    private fun fail(item: Item, reason: String, noRelay: Boolean) {
        if (item.delivered || item.step == Step.FAILED || (noRelay && item.relayed)) return
        item.step = Step.FAILED
        item.answerBy = Long.MAX_VALUE
        emit(RadioEvent.Failed(item.id, reason, noRelay))
    }

    private fun onAnswer(from: Long, airId: Long, error: Int) {
        val item = tracked[airId] ?: return
        // An answer about an id we've since replaced is old news, unless it's good news.
        if (error != Err.NONE && airId != item.airId) return
        val mine = from == node || from == 0L
        when {
            error == Err.RATE_LIMIT && mine -> sendAgain(item, GAPS[item.packet.port] ?: 2_000, Wire.reason(error, item.broadcast))
            error != Err.NONE -> {
                asked.remove(airId)
                fail(item, Wire.reason(error, item.broadcast), error == Err.MAX_RETRANSMIT)
                kick.trySend(Unit)
            }
            from == item.packet.to && !item.delivered -> {
                item.delivered = true
                item.answerBy = Long.MAX_VALUE
                emit(RadioEvent.Delivered(item.id, from))
            }
            !item.relayed && !item.delivered -> {
                item.relayed = true
                item.answerBy = Long.MAX_VALUE
                emit(RadioEvent.Relayed(item.id))
            }
        }
    }

    /** Replies name the id that was on the air; the app only knows the one [send] returned. */
    private fun airIdOf(id: Long) = tracked.values.lastOrNull { it.id == id }?.airId ?: id
    private fun appIdOf(airId: Long) = tracked[airId]?.id ?: airId

    // Receiving

    private fun handle(bytes: ByteArray) {
        when (val m = Wire.fromRadio(bytes)) {
            is FromRadio.MyInfo -> onNodeNumber(m.node)
            is FromRadio.Node -> onNode(m.node)
            is FromRadio.Config -> onConfig(m.part, m.raw)
            is FromRadio.Channel -> newChannels.let { if (it != null) it[m.channel.index] = m.channel else setChannel(m.channel) }
            is FromRadio.Metadata -> {
                firmware = m.firmware
                status.update { it.copy(firmware = m.firmware) }
            }
            is FromRadio.Queue -> onQueueStatus(m.res, m.packetId)
            is FromRadio.Complete -> completed = m.nonce
            is FromRadio.Notification -> if (m.text.isNotBlank()) notice(m.text.trim())
            is FromRadio.Packet -> onPacket(m.packet)
            FromRadio.Other -> Unit
        }
    }

    /** Newer firmware changes a radio's number the first time a region is set, without disconnecting. */
    private fun onNodeNumber(n: Long) {
        if (n == 0L || n == node) return
        node = n
        status.update { it.copy(node = n) }
        if (ready.value) emit(RadioEvent.Ready(n))
    }

    private fun onNode(n: NodeIn) {
        if (n.num == 0L) return
        if (n.num == node) {
            n.userRaw?.let { owner = it }
            n.battery?.let { setBattery(it) }
            return
        }
        emit(RadioEvent.NodeKnown(n.num, n.longName, n.shortName, n.hasKey, (n.lastHeard * 1000).takeIf { it > 0 }, n.hops, n.battery, n.fix))
    }

    private fun setBattery(level: Int) =
        status.update { it.copy(battery = level.coerceIn(0, 100), charging = level > 100) }

    private fun onConfig(part: Int, raw: ByteArray) {
        // Everything kept here is parsed again later, so it has to be readable.
        readable { ProtoIn(raw) } ?: return
        config[part] = raw
        if (part == ConfigPart.LORA) {
            val l = Wire.readLora(raw)
            lora.value = l
            status.update { it.copy(regionNeeded = l.region == 0) }
            kick.trySend(Unit)
        }
    }

    private fun setChannel(c: ChannelInfo) {
        if (c.index == 0) keyInDoubt = false
        channels.update { old -> (old.filter { it.index != c.index } + c).sortedBy { it.index } }
        kick.trySend(Unit)
    }

    private inline fun <T> readable(read: () -> T?): T? = try { read() } catch (e: BadProto) { null }

    private fun onPacket(p: PacketIn) {
        val data = p.data ?: return
        if (p.id != 0L && seen.put(p.from to p.id, Unit) != null) return
        val mine = p.from == node || p.from == 0L

        if (data.requestId != 0L) {
            val error = if (data.port == Port.ROUTING) Wire.routingError(data.payload) else Err.NONE
            if (waiters.containsKey(data.requestId)) { if (mine) onReply(data, error) }
            // Any reply from the recipient proves the request got there.
            else if (data.port == Port.ROUTING || !mine) onAnswer(p.from, data.requestId, error)
        }
        if (mine) {
            if (data.port == Port.TELEMETRY) Codec.readBattery(data.payload)?.let { setBattery(it) }
            return
        }
        if (data.port == Port.ROUTING || data.port == Port.ADMIN) return
        val time = (p.rxTime * 1000).takeIf { it > 0 }
        emit(RadioEvent.Packet(p.id, p.from, p.to, p.channel, data.port, data.payload, time, p.hops, p.snr, p.viaMqtt,
            data.replyId.takeIf { it != 0L }?.let { appIdOf(it) }, data.emoji, p.pki))
        if (data.port == Port.NODEINFO) Codec.readUserName(data.payload)?.let { (long, short) ->
            emit(RadioEvent.NodeKnown(p.from, long, short, Codec.userHasKey(data.payload), time, p.hops, null, null))
        }
    }

    // Settings

    private fun onReply(data: DataIn, error: Int) {
        val waiter = waiters[data.requestId] ?: return
        val admin = if (data.port != Port.ADMIN) null else readable { ProtoIn(data.payload) }
        val done = when {
            error != Err.NONE -> true
            waiter.field == null -> true
            // "Got it" comes before the answer itself.
            else -> admin?.has(waiter.field) == true
        }
        if (done) {
            waiters.remove(data.requestId)
            waiter.done.complete(Reply(error, admin))
        }
    }

    private fun adminPacket(id: Long, payload: ByteArray, wantResponse: Boolean) =
        Wire.toRadio(Wire.meshPacket(id, node, Port.ADMIN, payload, wantAck = wantResponse, wantResponse = wantResponse))

    /** Null when the radio didn't answer. [field] is the answer to wait for, or null when "OK" is enough. */
    private suspend fun admin(payload: ByteArray, field: Int? = null): Reply? {
        val id = newId()
        val waiter = Waiter(field)
        waiters[id] = waiter
        return try {
            write(adminPacket(id, payload, wantResponse = true))
            withTimeoutOrNull(1_000) { waiter.done.await() } ?: run {
                wake.trySend(Unit)
                withTimeoutOrNull(9_000) { waiter.done.await() }
            }
        } finally {
            waiters.remove(id)
        }
    }

    private suspend fun rereadConfig(part: Int): ByteArray? =
        admin(Wire.getConfig(part), 6)?.admin?.let { readable { it.message(6)?.bytesOrNull(part)?.also { raw -> ProtoIn(raw) } } }?.also { onConfig(part, it) }

    private suspend fun rereadChannel(index: Int): ChannelInfo? =
        admin(Wire.getChannel(index), 2)?.admin?.let { readable { it.message(2)?.let(Wire::readChannel) } }?.also { setChannel(it) }

    private suspend fun rereadOwner(): ByteArray? = admin(Wire.getOwner(), 4)?.admin?.bytesOrNull(4)?.also { owner = it }

    /**
     * Writes until [isRight], judged by reading the setting back from the radio. Many settings restart the radio,
     * and some do it before answering, so a lost connection only means waiting for the next one and looking again.
     * [isDone] is the test before anything is written, where it's a different one.
     */
    private suspend fun change(isRight: suspend () -> Boolean, isDone: suspend () -> Boolean = isRight, restarts: Boolean = true, maxWrites: Int = MAX_WRITES, request: () -> ByteArray?): Boolean =
        withContext(scope.coroutineContext.minusKey(Job)) {
            changing.withLock {
                if (!awaitReady(CONNECT_MS)) return@withLock false
                var writes = 0
                withTimeoutOrNull(CHANGE_MS) {
                    while (true) {
                        if (!awaitReady(CHANGE_MS)) return@withTimeoutOrNull false
                        try {
                            if (if (writes == 0) isDone() else isRight()) return@withTimeoutOrNull true
                            if (config[ConfigPart.SECURITY]?.let { ProtoIn(it).bool(4) } == true) {
                                notice(MANAGED)
                                return@withTimeoutOrNull false
                            }
                            if (writes == maxWrites) return@withTimeoutOrNull false
                            val bytes = request() ?: return@withTimeoutOrNull false
                            writes++
                            if (restarts) restartUntil = mono() + RESTART_MS
                            val reply = admin(bytes)
                            if (reply != null && reply.error != Err.NONE) {
                                restartUntil = 0
                                return@withTimeoutOrNull isRight()
                            }
                        } catch (e: LinkLost) {
                            // Let run() finish with the dead link before waiting for the next.
                            delay(100)
                        }
                    }
                    @Suppress("UNREACHABLE_CODE") false
                } ?: false
            }
        }

    private suspend fun awaitReady(ms: Long): Boolean = withTimeoutOrNull(ms) { ready.first { it } } ?: false

    suspend fun writeChannel(channel: ChannelInfo): Boolean {
        val bytes = Wire.setChannel(channel)
        try {
            return changeChannel(channel, bytes)
        } finally {
            if (keyInDoubt) scope.launch { settleKey() }
        }
    }

    /** The radio took a new key, or maybe not, and then stopped answering. Asks until it's clear; a reconnect settles it too. */
    private suspend fun settleKey() {
        while (keyInDoubt && ready.value) {
            try { changing.withLock { if (keyInDoubt) rereadChannel(0) } } catch (e: LinkLost) { return }
            if (keyInDoubt) delay(30_000)
        }
    }

    private suspend fun changeChannel(channel: ChannelInfo, bytes: ByteArray): Boolean =
        change(
            restarts = false, maxWrites = 2,
            isDone = {
                rereadChannel(channel.index)?.let { got ->
                    val asBefore = settled?.let { (sent, became) -> sent.contentEquals(bytes) && became.contentEquals(got.settingsRaw) } == true
                    // Settings that ChannelInfo doesn't show, such as sharing over the internet, count here too.
                    matches(channel, got) && (asBefore || Wire.sameButPrecision(Wire.channelSettings(channel), got.settingsRaw ?: ByteArray(0)))
                } ?: false
            },
            isRight = {
                rereadChannel(channel.index)?.let { got ->
                    matches(channel, got).also { if (it) settled = bytes to got.settingsRaw }
                } ?: false
            },
            request = {
                if (channel.index == 0) keyInDoubt = true
                bytes
            },
        )

    private fun matches(want: ChannelInfo, got: ChannelInfo): Boolean {
        val wantPrecision = want.positionPrecision ?: 0
        val gotPrecision = got.positionPrecision ?: 0
        // Newer firmware blurs positions on public channels, whatever it's told.
        val blurred = want.psk.size <= 1 && gotPrecision in 1..wantPrecision
        return want.role == got.role && want.name == got.name && want.psk.contentEquals(got.psk) && (wantPrecision == gotPrecision || blurred)
    }

    suspend fun setRegion(code: Int): Boolean = change(
        isRight = { rereadConfig(ConfigPart.LORA)?.let { ProtoIn(it) }?.let { it.int(7) == code && it.bool(9) } ?: false },
        request = { config[ConfigPart.LORA]?.let { Wire.setConfig(ConfigPart.LORA, Wire.loraPatched(it, code)) } },
    )

    suspend fun writeLora(l: LoraInfo): Boolean {
        if (!l.usePreset) {
            notice("This group uses custom radio settings that ROAM can't copy. Set them up in the Meshtastic app.")
            return false
        }
        return change(
            isRight = {
                rereadConfig(ConfigPart.LORA)?.let { raw ->
                    val now = Wire.readLora(raw)
                    now.usePreset && now.preset == l.preset && (l.region == 0 || now.region == l.region) &&
                        now.channelNum == l.channelNum && ProtoIn(raw).let { it.bool(9) && (it.floatOrNull(14) ?: 0f) == 0f }
                } ?: false
            },
            request = { config[ConfigPart.LORA]?.let { Wire.setConfig(ConfigPart.LORA, Wire.loraPatched(it, l)) } },
        )
    }

    suspend fun setOwner(longName: String, shortName: String): Boolean {
        val long = Wire.fit(longName.trim(), 24)
        val short = Wire.fit(shortName.trim(), 4)
        if (long.isEmpty() || short.isEmpty()) return false
        return change(
            isRight = { rereadOwner()?.let { Codec.readUserName(it) } == long to short },
            request = { owner?.let { Wire.setOwner(Wire.userPatched(it, long, short)) } },
        )
    }

    suspend fun setScreenSeconds(seconds: Int): Boolean = change(
        isRight = { rereadConfig(ConfigPart.DISPLAY)?.let { ProtoIn(it).int(1) } == seconds },
        request = { config[ConfigPart.DISPLAY]?.let { Wire.setConfig(ConfigPart.DISPLAY, Wire.displayPatched(it, seconds)) } },
    )

    // Small things

    private fun emit(e: RadioEvent) { outbox.trySend(e) }

    private fun newId(): Long {
        while (true) {
            val id = random.nextInt().toLong() and 0xFFFFFFFFL
            if (id != 0L && id != BROADCAST) return id
        }
    }

    companion object {
        private const val SETTINGS_ONLY = 69420L
        private const val NODES_ONLY = 69421L
        private const val STALL_MS = 25_000L
        private const val SAFETY_READ_MS = 45_000L
        private const val STATUS_MS = 10_000L
        private const val NUDGE_MS = 1_000L
        private const val BUSY_MS = 5_000L
        /** Long enough for every resend on a slow preset. */
        private const val ANSWER_MS = 120_000L
        private const val RESTART_MS = 60_000L
        private const val CONNECT_MS = 20_000L
        private const val CHANGE_MS = 150_000L
        private const val MAX_WRITES = 3
        private const val MAX_REFUSALS = 10
        private const val MAX_DROPS = 5
        private const val NOT_CONFIRMED = "The radio didn't confirm this, so it may not have been sent."
        private const val MANAGED = "This radio is locked by whoever manages it, so ROAM can't change its settings."
        private val MIN_FIRMWARE = listOf(2, 7, 26)

        /** The radio's own limits per packet type, with a little to spare. It sets none for PRIVATE, so this one is ours. */
        private val GAPS = mapOf(
            Port.TEXT to 2_300L, Port.PRIVATE to 2_000L,
            Port.POSITION to 10_500L, Port.WAYPOINT to 10_500L, Port.ALERT to 10_500L, Port.TELEMETRY to 10_500L,
        )

        internal fun olderThan(version: String?, min: List<Int>): Boolean {
            val v = version?.split('.')?.take(3)?.map { it.toIntOrNull() ?: return false } ?: return false
            if (v.size < 3) return false
            for (i in 0..2) if (v[i] != min[i]) return v[i] < min[i]
            return false
        }

        private fun <K, V> lru(max: Int) = object : LinkedHashMap<K, V>() {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?) = size > max
        }
    }
}
