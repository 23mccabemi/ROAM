package com.michael.roam.engine

import com.michael.roam.model.*
import kotlinx.coroutines.flow.MutableStateFlow
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.random.Random

/** Phone to phone Bluetooth, apart from the radio's link. */
interface Nearby {
    /** Broadcasts until stopped with null, asking for new bytes every minute. Called on any thread. */
    fun shout(next: (() -> ByteArray)?)
    /** Everything ROAM phones nearby broadcast, with its signal strength. Null stops. */
    fun listen(heard: ((ByteArray, Int) -> Unit)?)
}

/** For a phone without Bluetooth broadcasts, and for tests that don't need them. */
object NoNearby : Nearby {
    override fun shout(next: (() -> ByteArray)?) = Unit
    override fun listen(heard: ((ByteArray, Int) -> Unit)?) = Unit
}

/**
 * What a phone broadcasts while someone in the group is looking for it: random bytes, and a proof made from them that
 * only the group can check. It's new every minute, so nobody else can tell whose phone it is or follow it around.
 */
class FindCode(groupKey: ByteArray) {
    // Not the group's key itself: that one belongs to the radio's encryption.
    private val key = SecretKeySpec(mac(SecretKeySpec(groupKey, ALGORITHM), "ROAM find v1".toByteArray()), ALGORITHM)

    fun make(node: NodeNum, nonce: ByteArray): ByteArray = nonce + proof(node, nonce)

    fun isFrom(node: NodeNum, code: ByteArray): Boolean {
        if (code.size != SIZE) return false
        return MessageDigest.isEqual(proof(node, code.copyOf(NONCE)), code.copyOfRange(NONCE, SIZE))
    }

    private fun proof(node: NodeNum, nonce: ByteArray) =
        mac(key, nonce + ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(node).array()).copyOf(SIZE - NONCE)

    private fun mac(key: SecretKeySpec, data: ByteArray) = Mac.getInstance(ALGORITHM).run { init(key); doFinal(data) }

    companion object {
        const val NONCE = 6
        const val SIZE = 14
        private const val ALGORITHM = "HmacSHA256"
    }
}

/**
 * Turns jumpy signal strength into "warmer" and "colder". It never becomes a distance: one person standing in between
 * weakens the signal as much as many steps do.
 */
class Warmth {
    private val recent = ArrayDeque<Pair<Long, Int>>()
    private val levels = ArrayDeque<Pair<Long, Double>>()

    fun add(rssi: Int, at: Long) {
        // 127 is Bluetooth's "unknown".
        if (rssi >= 0 || rssi < -127) return
        if (recent.isNotEmpty() && at - recent.last().first > LOST_MS) clear()
        recent.addLast(at to rssi)
        while (at - recent.first().first > 2 * SECOND) recent.removeFirst()
        // The middle one: a single blocked or reflected packet doesn't move it.
        val middle = recent.map { it.second }.sorted()[recent.size / 2].toDouble()
        val level = levels.lastOrNull()?.second?.let { it + 0.3 * (middle - it) } ?: middle
        levels.addLast(at to level)
        while (at - levels.first().first > 8 * SECOND) levels.removeFirst()
    }

    /** 0 is barely there, 1 is right here. Null when nothing has been heard lately. */
    fun strength(now: Long): Float? {
        val last = levels.lastOrNull()?.takeIf { now - it.first <= LOST_MS } ?: return null
        return ((last.second - FAINT) / (STRONG - FAINT)).toFloat().coerceIn(0f, 1f)
    }

    fun trend(now: Long): Trend {
        val last = levels.lastOrNull()?.takeIf { now - it.first <= LOST_MS } ?: return Trend.STEADY
        val before = levels.lastOrNull { last.first - it.first >= 3 * SECOND } ?: return Trend.STEADY
        val change = last.second - before.second
        return if (change >= STEP) Trend.WARMER else if (change <= -STEP) Trend.COLDER else Trend.STEADY
    }

    fun clear() { recent.clear(); levels.clear() }

    companion object {
        const val LOST_MS = 8 * SECOND
        private const val FAINT = -95.0
        private const val STRONG = -50.0
        /** Decibels. Less than this is noise. */
        private const val STEP = 4.0
    }
}

/** The last stretch of finding someone, where GPS is no help: a Bluetooth signal, and a phone that lights up. Runs on the engine's thread. */
class CloseFind(
    private val now: () -> Long,
    private val nearby: Nearby,
    private val alerts: Alerts,
    /** Sends to one person and gives the packet's id, or null when that isn't possible right now. */
    private val tell: (NodeNum, RoamPacket) -> Long?,
    private val key: () -> ByteArray?,
    private val myNode: () -> NodeNum,
    private val sharing: () -> Boolean,
    private val loud: () -> Boolean,
    private val person: (NodeNum) -> Member?,
    /** Meters between me and them as far as GPS knows. */
    private val gap: (NodeNum) -> Double?,
    /** Runs a block on the engine's thread. */
    private val post: (() -> Unit) -> Unit,
    private val random: Random,
) {
    val closeBy = MutableStateFlow<CloseBy?>(null)
    val request = MutableStateFlow<LightRequest?>(null)

    // ---- Looking for someone

    private class Asked(val node: NodeNum, val session: Int, val atMs: Long, val packet: Long, var state: LightState, var litMs: Long = 0)

    private var target: NodeNum? = null
    private var listening = false
    private var beaconAt = 0L
    private var beaconTold = false
    private var asked: Asked? = null
    private val warmth = Warmth()

    fun seek(node: NodeNum?) {
        if (node == target) return
        quiet()
        target = node
        tick()
        publish()
    }

    private fun quiet() {
        if (listening) nearby.listen(null)
        listening = false
        target?.let { if (beaconTold) tell(it, RoamPacket.Beacon(false)) }
        beaconTold = false
        beaconAt = 0
        warmth.clear()
    }

    /** False when it can't be sent now. */
    fun ask(node: NodeNum): Boolean {
        asked?.let { if (it.node == node && (it.state == LightState.ASKED || it.state == LightState.LIT)) return true }
        endAsked()
        val session = random.nextInt()
        val id = tell(node, RoamPacket.Light(session, RoamPacket.Light.ASK)) ?: return false
        asked = Asked(node, session, now(), id, LightState.ASKED)
        publish()
        return true
    }

    /** Found them, or gave up. */
    fun stop() {
        endAsked()
        publish()
    }

    private fun endAsked() {
        asked?.let { if (it.state != LightState.DECLINED && it.state != LightState.UNREACHED) tell(it.node, RoamPacket.Light(it.session, RoamPacket.Light.END)) }
        asked = null
    }

    /** True when this packet was one of the questions here, which wait for a receipt. */
    fun owns(packet: Long) = asked?.packet == packet

    fun failed(packet: Long) {
        val a = asked ?: return
        if (a.packet == packet && a.state == LightState.ASKED) { a.state = LightState.UNREACHED; publish() }
    }

    // ---- Being looked for

    private val finders = HashMap<NodeNum, Long>()
    private var shouting = false
    private var session = 0
    private var ringing = false
    private val rangAt = HashMap<NodeNum, Long>()

    /** [fresh] is false for a packet the radio kept for a while: nobody is waiting for that any more. */
    fun light(from: NodeNum, r: RoamPacket.Light, fresh: Boolean) {
        when (r.what) {
            RoamPacket.Light.ASK -> if (fresh) wanted(from, r.session)
            RoamPacket.Light.YES -> reply(from, r.session) { it.state = LightState.LIT; it.litMs = now() }
            RoamPacket.Light.NO -> reply(from, r.session) { it.state = LightState.DECLINED }
            RoamPacket.Light.END -> {
                if (asked?.let { it.node == from && it.session == r.session } == true) { asked = null; publish() }
                if (request.value?.node == from && session == r.session) clearRequest()
            }
        }
    }

    private fun reply(from: NodeNum, session: Int, change: (Asked) -> Unit) {
        asked?.takeIf { it.node == from && it.session == session }?.let { change(it); publish() }
    }

    private fun wanted(from: NodeNum, session: Int) {
        val m = person(from) ?: return
        request.value?.let { open ->
            if (open.node != from) { tell(from, RoamPacket.Light(session, RoamPacket.Light.NO)); return }
            if (this.session == session) return
            // Asked again after the light was already on: there's nothing to answer.
            if (open.accepted) { this.session = session; tell(from, RoamPacket.Light(session, RoamPacket.Light.YES)); return }
        }
        this.session = session
        val now = now()
        ringing = loud() && !m.muted && now - (rangAt[from] ?: 0) >= RING_GAP_MS
        if (ringing) rangAt[from] = now
        val r = LightRequest(from, m.name, m.color, now)
        request.value = r
        alerts.light(r, ringing)
    }

    /** Yes lights this phone up. No turns the request down, or ends the light. */
    fun answer(yes: Boolean) {
        val r = request.value ?: return
        if (yes) {
            if (r.accepted) return
            ringing = false
            request.value = r.copy(accepted = true, startedMs = now())
            alerts.light(null, false)
            tell(r.node, RoamPacket.Light(session, RoamPacket.Light.YES))
            updateShout()
        } else {
            tell(r.node, RoamPacket.Light(session, if (r.accepted) RoamPacket.Light.END else RoamPacket.Light.NO))
            clearRequest()
        }
    }

    private fun clearRequest() {
        request.value = null
        ringing = false
        alerts.light(null, false)
        updateShout()
    }

    fun beacon(from: NodeNum, on: Boolean, fresh: Boolean) {
        // My location switch covers this too: a signal to follow is a location.
        if (on && fresh && sharing()) finders[from] = now() + BEACON_MS else if (!on) finders.remove(from)
        updateShout()
    }

    private fun updateShout() {
        val want = (sharing() && finders.isNotEmpty()) || request.value?.accepted == true
        if (want == shouting) return
        val key = key()
        if (want && key == null) return
        shouting = want
        if (!want || key == null) return nearby.shout(null)
        val code = FindCode(key)
        val node = myNode()
        val secure = java.security.SecureRandom()
        nearby.shout { code.make(node, ByteArray(FindCode.NONCE).also(secure::nextBytes)) }
    }

    // ---- Both

    fun tick() {
        val now = now()
        finders.values.removeAll { it <= now }
        if (!sharing()) finders.clear()
        request.value?.let { r ->
            if (r.accepted && now - r.startedMs > LIT_MS) answer(false)
            else if (!r.accepted && now - r.startedMs > WAIT_MS) clearRequest()
            else if (ringing && now - r.startedMs > RING_MS) { ringing = false; alerts.light(r, false) }
        }
        updateShout()
        asked?.let { a ->
            if (a.state == LightState.ASKED && now - a.atMs > WAIT_MS) a.state = LightState.NO_ANSWER
            if (a.state == LightState.LIT && now - a.litMs > LIT_MS + MINUTE) asked = null
        }
        target?.let { node ->
            // Unknown counts as near: indoors there may be no position at all.
            val meters = gap(node) ?: 0.0
            if (!listening && meters <= NEAR_M) listen(node)
            else if (listening && meters > FAR_M) { quiet() }
            if (listening && now - beaconAt >= if (beaconTold) BEACON_MS - 2 * MINUTE else 15 * SECOND) {
                beaconAt = now
                beaconTold = tell(node, RoamPacket.Beacon(true)) != null || beaconTold
            }
        }
        publish()
    }

    private fun listen(node: NodeNum) {
        val code = FindCode(key() ?: return)
        listening = true
        nearby.listen { bytes, rssi ->
            if (code.isFrom(node, bytes)) post {
                if (listening && target == node) { warmth.add(rssi, now()); publish() }
            }
        }
    }

    private fun publish() {
        val node = target
        closeBy.value = if (node == null) null else CloseBy(
            node, listening, warmth.strength(now()), warmth.trend(now()), asked?.takeIf { it.node == node }?.state,
        )
    }

    /** The group was left. */
    fun reset() {
        quiet()
        target = null
        asked = null
        finders.clear()
        rangAt.clear()
        clearRequest()
        publish()
    }

    companion object {
        const val NEAR_M = 150.0
        const val FAR_M = 300.0
        const val BEACON_MS = 10 * MINUTE
        /** Long enough to feel it in a pocket, short enough not to be hated. */
        const val RING_MS = 40 * SECOND
        const val RING_GAP_MS = MINUTE
        const val WAIT_MS = 3 * MINUTE
        const val LIT_MS = 5 * MINUTE
    }
}
