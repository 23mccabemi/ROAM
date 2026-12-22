package com.michael.roam.engine

import com.michael.roam.model.*
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** The decisions the engine makes, free of Android and of side effects. */

const val SECOND = 1_000L
const val MINUTE = 60_000L
const val HOUR = 3_600_000L

fun metersBetween(a: GeoPoint, b: GeoPoint): Double {
    val dLat = Math.toRadians(b.lat - a.lat)
    val dLon = Math.toRadians(b.lon - a.lon)
    val h = sin(dLat / 2).pow(2) + cos(Math.toRadians(a.lat)) * cos(Math.toRadians(b.lat)) * sin(dLon / 2).pow(2)
    return 2 * 6_371_000.0 * asin(min(1.0, sqrt(h)))
}

// ---- Location sharing

enum class Why { ROUTINE, ANSWER, SOS }

/** Off means off. The only way past the switch is the user's own running SOS. */
fun mayTransmitPosition(why: Why, sharing: Boolean, sosActive: Boolean): Boolean = when (why) {
    Why.ROUTINE, Why.ANSWER -> sharing
    Why.SOS -> sosActive
}

/**
 * How exactly the radio may pass on positions on the crew's channel. With sharing off it's nothing at all, because
 * the radio also repeats the last position it was given, by itself.
 */
fun wantedPrecision(sharing: Boolean, sosActive: Boolean): Int = if (sharing || sosActive) 32 else 0

/** Decides when a routine position is worth the airtime. */
class PositionPacer(var lastPoint: GeoPoint? = null, var lastSentMs: Long = 0) {
    fun due(fix: Fix, pace: LocationPace, now: Long): Boolean {
        val accuracy = fix.accuracyM ?: 0f
        if (accuracy > WORST_ACCURACY_M) return false
        val last = lastPoint ?: return true
        // A clock that was moved back would otherwise silence this for as long as it was moved.
        val elapsed = if (lastSentMs > now) Long.MAX_VALUE else now - lastSentMs
        if (elapsed >= KEEPALIVE_MS) return true
        // With a vague fix, a phone lying still seems to wander: movement has to beat the error.
        val threshold = max(pace.minMeters.toDouble(), accuracy.toDouble())
        return elapsed >= pace.minSeconds * SECOND && metersBetween(last, fix.point) >= threshold
    }

    fun sent(fix: Fix, now: Long) { lastPoint = fix.point; lastSentMs = now }

    companion object {
        const val WORST_ACCURACY_M = 100f
        const val KEEPALIVE_MS = 15 * MINUTE
    }
}

/** At most one answer per 30 s, however many people ask. */
class AnswerLimiter {
    private var last = Long.MIN_VALUE / 2
    fun allow(now: Long): Boolean {
        if (now >= last && now - last < 30 * SECOND) return false
        last = now
        return true
    }
}

/** A newer fix wins unless it is much vaguer than a recent one. */
fun betterFix(old: Fix?, new: Fix): Boolean {
    if (old == null) return true
    if (new.timeMs < old.timeMs) return false
    val oldAcc = old.accuracyM ?: return true
    val newAcc = new.accuracyM ?: return new.timeMs - old.timeMs > 20 * SECOND
    return newAcc <= oldAcc * 1.5f || newAcc <= 25f || new.timeMs - old.timeMs > 20 * SECOND
}

// ---- Time

private const val EARLIEST_SANE = 1_704_067_200_000L // 2024: before this a radio clock was never set

/** The radio's receive time when it makes sense, otherwise the phone's. */
fun messageTime(rxTimeMs: Long?, now: Long): Long =
    if (rxTimeMs == null || rxTimeMs < EARLIEST_SANE || rxTimeMs > now + 5 * MINUTE) now else min(rxTimeMs, now)

/** Older than this, a message is history the radio kept and shouldn't make the phone buzz. */
const val NOTIFY_WITHIN_MS = HOUR
/** An SOS is worth waking someone for much longer. */
const val SOS_ALARM_WITHIN_MS = 6 * HOUR

// ---- Delivery

object DeliveryRules {
    private fun rank(d: Delivery) = when (d) {
        Delivery.WAITING -> 0
        Delivery.SENDING -> 1
        Delivery.FAILED -> 2
        Delivery.SENT -> 3
        Delivery.RELAYED -> 4
        Delivery.DELIVERED -> 5
    }

    /** Proof only adds up: a later, weaker report never takes back a stronger one. */
    fun merge(current: Delivery, report: Delivery): Delivery = if (rank(report) > rank(current)) report else current

    /** What a "failed" from the radio means. A group message nobody was heard repeating did go out. */
    fun onFailed(group: Boolean, heardNoRelay: Boolean): Delivery = if (group && heardNoRelay) Delivery.SENT else Delivery.FAILED
}

// ---- My SOS

object SosPlan {
    const val FAST_MS = 30 * SECOND
    const val SLOW_MS = 2 * MINUTE
    const val WINDOW_MS = 60 * MINUTE
    /** An hour of fast resends. Counting sends rather than hours keeps an SOS alive while the radio is away. */
    const val MAX_SENDS = 120

    /** When to send next, or null when it has been sent for long enough. */
    fun nextAt(sos: MySos, firstSentMs: Long?, now: Long): Long? {
        val last = sos.lastSentMs ?: return now
        if (last > now) return now
        val proven = sos.relayed || sos.seenBy.isNotEmpty() || sos.coming.isNotEmpty()
        if (sos.timesSent >= MAX_SENDS) return null
        if (proven && now - (firstSentMs ?: last) >= WINDOW_MS) return null
        return last + if (proven) SLOW_MS else FAST_MS
    }
}

// ---- Other people's SOS

class SosBook(active: List<CrewSos> = emptyList(), closed: Map<NodeNum, Long> = emptyMap(), calls: Map<NodeNum, Long> = emptyMap()) {
    enum class Result { RAISED, UPDATED, IGNORED }

    private val open = LinkedHashMap<NodeNum, CrewSos>().apply { active.forEach { put(it.node, it) } }
    /** The number of the call that's open, when the sender gave one. */
    private val openCall = HashMap(calls)
    /** The last call that ended or was closed by hand. Only that one stays away: a new call always gets through. */
    private val overCall = HashMap(closed)
    private val safeAt = HashMap<NodeNum, Long>()
    // An SOS text has no time for its position. The POSITION that follows does, even if it's older.
    private val undated = HashSet<NodeNum>()

    val list: List<CrewSos> get() = open.values.sortedByDescending { it.startedMs }
    val closed: Map<NodeNum, Long> get() = overCall.toMap()
    val calls: Map<NodeNum, Long> get() = openCall.toMap()
    operator fun get(node: NodeNum) = open[node]

    fun incoming(node: NodeNum, name: String, point: GeoPoint?, at: Long, now: Long, call: Long? = null): Result {
        // A resend can still be bouncing around the mesh when "safe" arrives.
        if (call != null) { if (overCall[node] == call) return Result.IGNORED }
        else safeAt[node]?.let { if (at <= it + 3 * SECOND) return Result.IGNORED }
        val old = open[node]
        val known = openCall[node]
        val same = old != null && if (call != null && known != null) call == known else at - old.lastHeardMs < SAME_MS
        val fix = point?.let { Fix(it, at) } ?: old?.fix
        if (point != null) undated += node
        if (call != null) openCall[node] = call
        if (old != null && same) {
            open[node] = old.copy(name = name, lastHeardMs = max(old.lastHeardMs, at), fix = fix)
            return Result.UPDATED
        }
        if (call == null) openCall.remove(node)
        open[node] = CrewSos(node, name, startedMs = at, lastHeardMs = at, fix = fix, silenced = now - at > SOS_ALARM_WITHIN_MS)
        return Result.RAISED
    }

    /** True when the SOS on screen changed. */
    fun position(node: NodeNum, fix: Fix): Boolean {
        val old = open[node] ?: return false
        val current = old.fix
        if (!undated.remove(node) && current != null && fix.timeMs < current.timeMs) return false
        open[node] = old.copy(fix = fix)
        return true
    }

    fun safe(node: NodeNum, at: Long): CrewSos? {
        safeAt[node] = at
        return end(node)
    }

    /** Closed by hand. They may still be repeating it, and that mustn't raise it again. */
    fun close(node: NodeNum): CrewSos? = end(node)

    private fun end(node: NodeNum): CrewSos? {
        openCall.remove(node)?.let { overCall[node] = it }
        return open.remove(node)
    }

    fun change(node: NodeNum, change: (CrewSos) -> CrewSos) { open[node]?.let { open[node] = change(it) } }

    companion object { const val SAME_MS = 10 * MINUTE }
}

/** How often to say "I've seen your SOS": again when they keep calling, because the first may have been lost. */
data class SeenReceipt(val coming: Boolean, val sent: Int = 0, val lastMs: Long = 0) {
    fun dueAgain(now: Long) = sent in 1..2 && now - lastMs >= MINUTE
}

// ---- People

/** The old and new member when [now] looks like someone already known under another radio. */
fun findSamePerson(members: Collection<Member>, now: Member, dismissed: Set<Pair<NodeNum, NodeNum>>): Pair<Member, Member>? {
    val id = now.userId ?: return null
    val old = members.filter { it.node != now.node && it.userId == id && it.lastHeardMs <= now.lastHeardMs }.maxByOrNull { it.lastHeardMs } ?: return null
    return (old to now).takeIf { (old.node to now.node) !in dismissed }
}

fun merged(old: Member, new: Member): Member {
    val oldFix = old.fix
    val newFix = new.fix
    return new.copy(
        name = if (new.userId == null && old.userId != null) old.name else new.name,
        userId = new.userId ?: old.userId,
        color = if (new.userId == null) old.color else new.color,
        status = new.status.ifEmpty { old.status },
        fix = if (newFix == null || (oldFix != null && oldFix.timeMs > newFix.timeMs)) oldFix else newFix,
        phoneBattery = new.phoneBattery ?: old.phoneBattery,
        muted = new.muted || old.muted,
    )
}

// ---- Places

val PlaceKind.icon: Int get() = when (this) {
    PlaceKind.MEET -> 0x1F4CD
    PlaceKind.WARNING -> 0x26A0
    PlaceKind.CAMP -> 0x26FA
    PlaceKind.NOTE -> 0x1F4DD
}

fun placeKind(icon: Int): PlaceKind = PlaceKind.entries.firstOrNull { it.icon == icon } ?: PlaceKind.NOTE

val PlaceKind.label: String get() = when (this) {
    PlaceKind.MEET -> "Meeting point"
    PlaceKind.WARNING -> "Warning"
    PlaceKind.CAMP -> "Camp"
    PlaceKind.NOTE -> "Note"
}

const val MAX_PLACE_NAME_BYTES = 29

// ---- Radio

/** Warns once at 15%, and again only after the battery has been above 25%. */
class LowBattery {
    private var warned = false
    /** True: warn now. False: take the warning away. Null: nothing changed. */
    fun step(percent: Int?, charging: Boolean): Boolean? = when {
        percent == null -> null
        !warned && !charging && percent <= 15 -> { warned = true; true }
        warned && percent > 25 -> { warned = false; false }
        else -> null
    }
}

/** The parts of the LoRa settings that decide whether two radios can hear each other. */
data class LoraKey(val usePreset: Boolean, val preset: Int, val region: Int, val slot: Int)
