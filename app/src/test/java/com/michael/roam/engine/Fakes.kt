package com.michael.roam.engine

import com.michael.roam.model.*
import com.michael.roam.radio.*
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.PriorityQueue
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.resume
import kotlin.random.Random

/** Time that only moves when a test says so, and the single thread the engine runs on. */
class FakeTime(var ms: Long = 1_790_000_000_000L) : CoroutineDispatcher(), Clock {
    private class Sleeper(val at: Long, val order: Int, val wake: () -> Unit)
    private val ready = ArrayDeque<Runnable>()
    private val sleepers = PriorityQueue<Sleeper>(compareBy({ it.at }, { it.order }))
    private var order = 0

    override fun dispatch(context: CoroutineContext, block: Runnable) { ready.addLast(block) }
    override fun now() = ms
    override suspend fun sleep(ms: Long) = suspendCancellableCoroutine<Unit> { c -> sleepers += Sleeper(this.ms + ms, order++) { c.resume(Unit) } }

    fun settle() { while (true) (ready.removeFirstOrNull() ?: return).run() }

    fun advance(by: Long) {
        settle()
        val end = ms + by
        while (true) {
            val next = sleepers.peek() ?: break
            if (next.at > end) break
            sleepers.poll()
            ms = maxOf(ms, next.at)
            next.wake()
            settle()
        }
        ms = end
        settle()
    }
}

class FakeRadio(val node: NodeNum, seed: Int = node.toInt()) : Radio {
    override val status = MutableStateFlow(RadioStatus())
    override val found = MutableStateFlow<List<FoundRadio>>(emptyList())
    override val scanning = MutableStateFlow(false)
    override val channels = MutableStateFlow<List<ChannelInfo>>(emptyList())
    override val lora = MutableStateFlow<LoraInfo?>(LoraInfo(true, 0, 1, 3, 0))
    private val bus = Channel<RadioEvent>(Channel.UNLIMITED)
    override val events = bus.receiveAsFlow()
    private val random = Random(seed)

    /** What the radio had before ROAM. */
    val oldChannel = ChannelInfo(0, 1, "Home", byteArrayOf(1), 13, byteArrayOf(9, 9))
    val sent = mutableListOf<Pair<Long, OutPacket>>()
    var connected: String? = null
    val cleared = mutableListOf<(OutPacket) -> Boolean>()
    /** Set to make the radio refuse channel writes. */
    var stubborn = false
    var channelWrites = 0
    var loraWrites = 0
    /** What the radio says to a packet: takes it, refuses it for this reason, or says nothing at all. */
    var refusal: String? = null
    var silent = false
    /** How long a channel write takes. */
    var writing: suspend () -> Unit = {}
    var deliver: (Long, OutPacket) -> Unit = { _, _ -> }

    fun emit(e: RadioEvent) { bus.trySend(e) }
    fun sent(port: Int) = sent.filter { it.second.port == port }.map { it.second }

    fun up() {
        if (channels.value.isEmpty()) channels.value = listOf(oldChannel)
        status.value = RadioStatus(LinkState.READY, "Radio", node = node)
        emit(RadioEvent.Ready(node))
    }
    fun down() { status.value = RadioStatus(LinkState.LOST, "Radio") }

    override fun startScan() = Unit
    override fun stopScan() = Unit
    override fun connect(address: String) { connected = address }
    override fun reconnectNow() = Unit
    override fun disconnect() { connected = null; status.value = RadioStatus() }
    override fun recheck() = Unit
    override fun send(packet: OutPacket): Long {
        val id = random.nextLong(1, BROADCAST)
        sent += id to packet
        if (!silent) refusal.let { if (it == null) emit(RadioEvent.Sending(id)) else emit(RadioEvent.Failed(id, it, false)) }
        if (!silent && refusal == null) deliver(id, packet)
        return id
    }
    override suspend fun writeChannel(channel: ChannelInfo): Boolean {
        channelWrites++
        writing()
        if (stubborn) return false
        channels.value = listOf(channel) + channels.value.filter { it.index != channel.index }
        return true
    }
    override fun clearQueue(match: (OutPacket) -> Boolean) { cleared += match }
    override suspend fun setRegion(code: Int): Boolean { lora.value = lora.value?.copy(region = code); return true }
    override suspend fun writeLora(lora: LoraInfo): Boolean { loraWrites++; if (stubborn || !lora.usePreset) return false; this.lora.value = lora; return true }
    override suspend fun setOwner(longName: String, shortName: String) = true
    override suspend fun setScreenSeconds(seconds: Int) = true
}

class MemoryStorage : Storage {
    var saved = Saved()
    val members = LinkedHashMap<NodeNum, Member>()
    val messages = LinkedHashMap<Long, Message>()
    val places = LinkedHashMap<Long, Place>()
    val sos = LinkedHashMap<NodeNum, CrewSos>()
    val reach = LinkedHashMap<Long, ReachCell>()
    override fun reach() = reach.values.toList()
    override fun put(cell: ReachCell) { reach[cell.id] = cell }
    override fun deleteReach(id: Long) { reach.remove(id) }
    override fun wipeReach() = reach.clear()
    override fun load() = saved
    override fun save(saved: Saved) { this.saved = saved }
    override fun members() = members.values.toList()
    override fun messages() = messages.values.toList()
    override fun places() = places.values.toList()
    override fun crewSos() = sos.values.toList()
    override fun put(member: Member) { members[member.node] = member }
    override fun put(message: Message) { messages[message.id] = message }
    override fun put(place: Place) { places[place.id] = place }
    override fun put(sos: CrewSos) { this.sos[sos.node] = sos }
    override fun deleteMember(node: NodeNum) { members.remove(node) }
    override fun deleteMessage(id: Long) { messages.remove(id) }
    override fun deletePlace(id: Long) { places.remove(id) }
    override fun deleteSos(node: NodeNum) { sos.remove(node) }
    override fun wipeCrewData() { members.clear(); messages.clear(); places.clear(); sos.clear(); reach.clear() }
}

class PlainVault(seed: Int) : Vault {
    private val random = Random(seed)
    override fun newKey() = random.nextBytes(32)
    override fun seal(secret: ByteArray): String = java.util.Base64.getEncoder().encodeToString(secret)
    override fun open(sealed: String): ByteArray? = java.util.Base64.getDecoder().decode(sealed)
}

class FakeLocation : LocationSource {
    override val fix = MutableStateFlow<Fix?>(null)
    override val problem = MutableStateFlow<LocationProblem?>(null)
    override val heading = MutableStateFlow<Float?>(null)
    var needed = true
    override fun setPace(pace: LocationPace, urgent: Boolean, sharing: Boolean) { needed = urgent || sharing }
    override fun setCompass(on: Boolean) = Unit
    override fun refresh() = Unit
}

class FakeAlerts : Alerts {
    val buzzed = mutableListOf<Message>()
    val placed = mutableListOf<Place>()
    var alarm = false
    var stuck: String? = null
    var stopped = false
    override fun mySosStopped(stopped: Boolean) { this.stopped = stopped }
    override fun messages(thread: ThreadId, title: String, group: Boolean, unread: List<Message>) { buzzed += unread.last() }
    override fun clearThread(thread: ThreadId) = Unit
    override fun place(place: Place) { placed += place }
    override fun clearPlace(id: Long) = Unit
    override fun sos(open: List<CrewSos>, alarm: Boolean) { this.alarm = alarm }
    override fun mySosStuck(reason: String?) { stuck = reason }
    var light: LightRequest? = null
    var ringing = false
    override fun light(request: LightRequest?, ring: Boolean) { light = request; ringing = ring }
    override fun lowRadioBattery(percent: Int?) = Unit
    val asks = mutableListOf<CheckIn?>()
    val notes = mutableListOf<String>()
    override fun checkIn(open: CheckIn?) { asks += open }
    override fun note(key: String, title: String?, text: String, target: String) { if (title != null) notes += "$key: $title" }
    override fun clearAll() = Unit
}

class FakeNearby : Nearby {
    var shouting: (() -> ByteArray)? = null
    var heard: ((ByteArray, Int) -> Unit)? = null
    override fun shout(next: (() -> ByteArray)?) { shouting = next }
    override fun listen(heard: ((ByteArray, Int) -> Unit)?) { this.heard = heard }
}

class FakeHost : Host {
    var front = false
    var running = false
    var sos = false
    var awake = false
    override fun keepAwake(on: Boolean) { awake = on }
    override fun sosActive(on: Boolean) { sos = on }
    override fun inFront() = front
    override fun phoneBattery() = 80
    override fun keepRunning(on: Boolean) { running = on }
}

/** One person: a phone, a radio and the engine between them. */
class Phone(val time: FakeTime, val name: String, node: NodeNum) {
    val radio = FakeRadio(node)
    val store = MemoryStorage()
    val vault = PlainVault(node.toInt())
    val location = FakeLocation()
    val alerts = FakeAlerts()
    val host = FakeHost()
    val nearby = FakeNearby()
    val errors = mutableListOf<Throwable>()
    private var scope = CoroutineScope(SupervisorJob() + time)
    var engine = build()

    private fun build() = RoamEngine(radio, store, vault, location, alerts, host, time, scope, Random(radio.node.toInt()), { errors += it }, nearby)

    /** The app is killed and opened again. The radio starts out of reach. */
    fun restart() {
        scope.cancel()
        time.settle()
        radio.down()
        scope = CoroutineScope(SupervisorJob() + time)
        engine = build()
        time.settle()
    }

    fun connect() {
        engine.connect("AA:$name")
        time.settle()
        radio.up()
        time.settle()
    }

    fun at(lat: Double, lon: Double, accuracy: Float = 5f, time: Long = this.time.ms) {
        location.fix.value = Fix(GeoPoint(lat, lon), time, accuracy)
        this.time.settle()
    }

    fun texts(thread: ThreadId = GROUP): List<Message> { val f = engine.messages(thread); time.settle(); return f.value }

    fun receive(
        from: NodeNum, port: Int, payload: ByteArray, to: NodeNum = BROADCAST, id: Long = nextId++, channel: Int = 0,
        rx: Long? = time.ms, pki: Boolean = false, replyId: Long? = null, emoji: Boolean = false,
    ) {
        radio.emit(RadioEvent.Packet(id, from, to, channel, port, payload, rx, 0, 5f, false, replyId, emoji, pki))
        time.settle()
    }

    companion object { private var nextId = 1000L }
}

/** Everyone in reach of everyone: what one radio sends, the others receive, if they share a key. */
fun mesh(vararg phones: Phone) {
    for (a in phones) a.radio.deliver = { id, p ->
        for (b in phones) if (b !== a && b.radio.status.value.state == LinkState.READY && (p.to == BROADCAST || p.to == b.radio.node)) {
            val private = p.to != BROADCAST
            if (private || a.radio.channels.value.first().psk.contentEquals(b.radio.channels.value.first().psk))
                b.radio.emit(RadioEvent.Packet(id, a.radio.node, p.to, 0, p.port, p.payload, a.time.ms, 0, 5f, false, p.replyId, p.emoji, private))
        }
    }
}
