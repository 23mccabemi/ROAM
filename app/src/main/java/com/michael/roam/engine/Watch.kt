package com.michael.roam.engine

import com.michael.roam.model.*
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max

/** Rules for looking after a group: finding someone, check-ins, separation and range. No Android, no side effects. */

// ---- Moving

/** Slower than a stroll. The phones only report every so often, so this is an average over the gap. */
private const val MOVING_MPS = 0.3
const val WALK_MPS = 1.4

/** Whether someone was on the move when [new] was sent, or null when the two positions can't tell. */
fun wasMoving(old: Fix?, new: Fix): Boolean? {
    if (old == null) return null
    val ms = new.timeMs - old.timeMs
    if (ms < 5 * SECOND) return null
    val m = metersBetween(old.point, new.point)
    // Two vague positions differ without anyone taking a step.
    if (m <= max(12.0, max(old.accuracyM ?: 20f, new.accuracyM ?: 20f).toDouble())) return false
    // Too far apart in time to say what was happening at the end of it.
    if (ms > 10 * MINUTE) return null
    return m / (ms / 1000.0) >= MOVING_MPS
}

// ---- Find

/**
 * When the Find screen asks again. Each question costs two transmissions, so there's a gap that grows without an
 * answer, and nothing is asked while both people stand still.
 */
class FindPlan(val node: NodeNum, /** Null while it isn't known, which counts as moving: one more position settles it. */ private var theyMove: Boolean? = null) {
    var askedMs: Long? = null; private set
    private var myPoint: GeoPoint? = null
    private var waiting = false
    var misses = 0; private set

    val gap get() = (GAP_MS shl misses.coerceAtMost(4)).coerceAtMost(MAX_GAP_MS)

    fun asked(now: Long, me: Fix?) { askedMs = now; myPoint = me?.point; waiting = true }

    /** A position came in from them, whether it was asked for or not. */
    fun heard(moving: Boolean?) { waiting = false; misses = 0; if (moving != null) theyMove = moving }

    fun step(now: Long, me: Fix?, them: Fix?): FindStep {
        if (myPoint == null) myPoint = me?.point
        val asked = askedMs
        if (waiting && asked != null && now - asked >= ANSWER_MS) { waiting = false; misses++ }
        return when {
            waiting -> FindStep.ASKING
            misses > 0 -> FindStep.NO_ANSWER
            moving(me) || them == null || now - them.timeMs > STALE_MS -> FindStep.FRESH
            else -> FindStep.STILL
        }
    }

    /** Call after [step]. */
    fun due(now: Long, me: Fix?, them: Fix?): Boolean {
        if (waiting) return false
        val last = askedMs ?: return them == null || now - them.timeMs > RECENT_MS
        if (now - last < gap) return false
        if (misses > 0) return true
        if (them != null && now - them.timeMs < RECENT_MS) return false
        return moving(me) || them == null || now - them.timeMs > STALE_MS
    }

    private fun moving(me: Fix?): Boolean {
        val from = myPoint
        val iMoved = me != null && from != null && metersBetween(from, me.point) > max(15.0, (me.accuracyM ?: 0f).toDouble())
        return iMoved || theyMove != false
    }

    companion object {
        /** Longer than the 30 seconds during which a phone gives only one answer. */
        const val GAP_MS = 45 * SECOND
        const val MAX_GAP_MS = 8 * MINUTE
        const val ANSWER_MS = 40 * SECOND
        /** A position this new isn't worth asking for again. */
        const val RECENT_MS = 25 * SECOND
        /** Someone who stands still sends by themselves every 15 minutes. Past this, that one was missed. */
        const val STALE_MS = 16 * MINUTE
    }
}

// ---- Check-in

/** The check-in as people on the official app see it, and what counts as their answer. */
object CheckText {
    private val ask = Regex("""^Everyone OK\? Reply OK if you are\. #([0-9a-f]{3})$""")
    private val yes = Regex("""^(ok|okay|k|yes|yep|yeah|yup|good|all good|fine|i'?m (ok|okay|good|fine|safe|alright)|im (ok|okay|good|fine|safe)|👍.?|👌.?)[\s.!]*$""", RegexOption.IGNORE_CASE)

    fun ask(id: Int) = "Everyone OK? Reply OK if you are. #${id.toString(16).padStart(3, '0')}"
    fun idOf(text: String): Int? = ask.find(text.trim())?.groupValues?.get(1)?.toInt(16)?.takeIf { it > 0 }
    /** Only a plain yes. "Not ok" and "ok but my foot hurts" are for a person to read. */
    fun isYes(text: String) = yes.matches(text.trim().replace('\u2019', '\''))
}

/** How long a check-in is worth showing, and how soon it may be asked again. */
const val CHECK_IN_MS = 2 * HOUR
const val CHECK_AGAIN_MS = 5 * MINUTE

// ---- Separation

data class Apart(val far: List<Pair<Member, Double>>, val quiet: List<Pair<Member, Long>>)

/**
 * Notices when someone gets too far away or goes quiet, once each time it happens. Only a change counts: someone who
 * was never near, or never heard, since the watch began isn't news.
 */
class ApartWatch {
    private class State { var near = false; var farSince = 0L; var saidFar = 0L; var isFar = false; var heard = false; var saidQuiet = -1L }
    private val people = HashMap<NodeNum, State>()
    private var limits = 0 to 0

    /**
     * [listeningSince] is when my radio last became able to hear the group, or null when it can't now. While it was
     * away, everybody would seem quiet.
     */
    fun step(now: Long, me: Fix?, members: Collection<Member>, farMeters: Int, quietMinutes: Int, listeningSince: Long?): Apart {
        if (limits != farMeters to quietMinutes) { people.clear(); limits = farMeters to quietMinutes }
        if (farMeters == 0 && quietMinutes == 0) return NOTHING
        people.keys.retainAll(members.mapTo(HashSet()) { it.node })
        val far = ArrayList<Pair<Member, Double>>()
        val quiet = ArrayList<Pair<Member, Long>>()
        for (m in members) {
            val s = people.getOrPut(m.node) { State() }
            if (farMeters > 0) distances(now, me, m)?.let { (least, most, seen) ->
                if (most <= farMeters) { s.near = true; s.isFar = false; s.farSince = 0 }
                else if (least > farMeters && !s.isFar && s.near) {
                    // Held for a moment, so one bad position doesn't raise it.
                    if (s.farSince == 0L) s.farSince = now
                    if (now - s.farSince >= HOLD_MS) {
                        s.isFar = true
                        // Someone walking back and forth over the line is said once in a while, not every time.
                        if (s.saidFar == 0L || now - s.saidFar >= REPEAT_MS) { s.saidFar = now; far += m to seen }
                    }
                } else if (least <= farMeters) s.farSince = 0
            }
            if (quietMinutes > 0 && listeningSince != null) {
                val limit = quietMinutes * MINUTE
                if (now - m.lastHeardMs < limit) s.heard = true
                // Said once for each silence. It takes a new packet from them to end one.
                if (s.heard && now - max(m.lastHeardMs, listeningSince) >= limit && s.saidQuiet != m.lastHeardMs) { s.saidQuiet = m.lastHeardMs; quiet += m to m.lastHeardMs }
            }
        }
        return if (far.isEmpty() && quiet.isEmpty()) NOTHING else Apart(far, quiet)
    }

    /** The least and most it can be with both errors and the time since counted in, and what the positions say. */
    private fun distances(now: Long, me: Fix?, m: Member): Triple<Double, Double, Double>? {
        val fix = m.fix ?: return null
        if (me == null || now - me.timeMs > 3 * MINUTE || (me.accuracyM ?: 0f) > PositionPacer.WORST_ACCURACY_M) return null
        val age = now - fix.timeMs
        // Someone who stands still says so every 15 minutes, so an older one means they've lost touch, not that they're there.
        if (age > (if (m.moving) 5 else 17) * MINUTE) return null
        val seen = metersBetween(me.point, fix.point)
        val doubt = (me.accuracyM ?: 20f) + (fix.accuracyM ?: 50f) + if (m.moving) WALK_MPS * age / 1000 else 0.0
        return Triple(seen - doubt, seen + doubt.coerceAtMost(100.0), seen)
    }

    private companion object {
        const val HOLD_MS = 20 * SECOND
        const val REPEAT_MS = 15 * MINUTE
        val NOTHING = Apart(emptyList(), emptyList())
    }
}

// ---- Range log

/** Where the radio had contact and where it hadn't, in squares of about 25 m. */
class ReachLog(cells: List<ReachCell>) {
    private val cells = LinkedHashMap<Long, ReachCell>().apply { cells.sortedBy { it.lastMs }.forEach { put(it.id, it) } }
    val list: List<ReachCell> get() = cells.values.toList()
    /** Set when there's one square too many. */
    var dropped: Long? = null; private set

    /** The changed square, or null when it's the same visit to the same one. */
    fun mark(p: GeoPoint, good: Boolean, now: Long): ReachCell? {
        dropped = null
        val id = cellId(p)
        val old = cells[id]
        // A busy minute in one spot isn't more proof than a quiet one.
        if (old != null && now - old.lastMs < MINUTE && (if (good) old.good else old.none) > 0) return null
        val base = old ?: ReachCell(id, cellMiddle(p), 0, 0, now)
        val cell = base.copy(good = base.good + if (good) 1 else 0, none = base.none + if (good) 0 else 1, lastMs = now)
        cells.remove(id)
        cells[id] = cell
        if (cells.size > MAX) cells.keys.first().let { cells.remove(it); dropped = it }
        return cell
    }

    fun clear() { cells.clear(); dropped = null }

    companion object {
        const val MAX = 3000
        /** Every phone that shares its position sends one at least every 15 minutes. Longer than that is out of touch. */
        const val SILENCE_MS = 16 * MINUTE
        private const val ROW = 0.000225

        private fun row(p: GeoPoint) = floor(p.lat / ROW).toLong()
        /** Narrower in degrees near the equator than near the poles, so squares stay square. */
        private fun col(row: Long) = ROW / cos(Math.toRadians((row + 0.5) * ROW)).coerceAtLeast(0.01)
        fun cellId(p: GeoPoint): Long = row(p).let { r -> r * 10_000_000L + floor(p.lon / col(r)).toLong() }
        fun cellMiddle(p: GeoPoint): GeoPoint = row(p).let { r -> GeoPoint((r + 0.5) * ROW, (floor(p.lon / col(r)) + 0.5) * col(r)) }
    }
}
