package com.michael.roam.map

import com.michael.roam.model.CrewSos
import com.michael.roam.model.Fix
import com.michael.roam.model.GROUP
import com.michael.roam.model.GeoPoint
import com.michael.roam.model.Me
import com.michael.roam.model.Member
import com.michael.roam.model.NodeNum
import com.michael.roam.model.Place
import com.michael.roam.model.PlaceKind
import com.michael.roam.model.ThreadId
import com.michael.roam.ui.ageInSentence
import com.michael.roam.ui.initials
import com.michael.roam.ui.placeKindName
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * What the map's bubbles are, where they stand and how they move. Lengths are in dp and times in seconds.
 * No Android types, covered by BubblesTest. BubblePaint draws the result.
 */

/** Lowest in the drawing first. */
internal enum class Kind { PLACE, GROUP, PERSON, ME }

internal data class Bubble(
    val key: String,
    val kind: Kind,
    /** Node number, or the place's id. */
    val id: Long,
    val point: GeoPoint,
    val name: String,
    val letters: String,
    /** For screen readers. */
    val words: String,
    val color: Int = 0,
    val place: PlaceKind? = null,
    val heardMs: Long = 0,
    /** How lately the person was heard: the dot on the shoulder. Null for no dot. */
    val health: Freshness? = null,
    /** The position is too old to trust, so the bubble is faint. */
    val faint: Boolean = false,
    val unread: Boolean = false,
    val sos: Boolean = false,
    val selected: Boolean = false,
    val accuracyM: Float? = null,
)

private const val NAME_MAX = 16
internal fun shortName(name: String): String {
    val n = name.trim().ifEmpty { "No name" }
    if (n.codePointCount(0, n.length) <= NAME_MAX) return n
    return n.substring(0, n.offsetByCodePoints(0, NAME_MAX - 1)).trimEnd() + "…"
}

internal fun bubbles(
    me: Me, members: List<Member>, places: List<Place>, sos: List<CrewSos>, unread: Set<NodeNum>, selected: NodeNum?, now: Long,
): List<Bubble> {
    val out = ArrayList<Bubble>()
    fun person(node: NodeNum, name: String, color: Int, fix: Fix, heardMs: Long, call: Boolean, moving: Boolean) {
        val words = buildString {
            append(name.trim().ifEmpty { "No name" })
            if (call) append(", needs help")
            append(if (heardMs > 0) ", last heard ${ageInSentence(heardMs, now)}" else ", not heard yet")
            if (node in unread) append(", unread message")
        }
        out += Bubble(
            "p$node", Kind.PERSON, node, fix.point, shortName(name), initials(name), words, color,
            heardMs = heardMs, health = freshness(heardMs, now),
            // An emergency is never faint. Its age is on the SOS screen.
            faint = !call && freshness(fix.timeMs, now, moving) == Freshness.OLD,
            unread = node in unread, sos = call, selected = node == selected,
            // Only for the person being looked at: a crowd of circles says nothing.
            accuracyM = fix.accuracyM?.takeIf { (call || node == selected) && it in 4f..5000f },
        )
    }
    val calls = sos.associateBy { it.node }
    members.forEach { m ->
        val call = calls[m.node]
        // An SOS without its own position still has the last place that person was seen.
        val fix = call?.fix ?: m.fix ?: return@forEach
        person(m.node, m.name, m.color, fix, max(m.lastHeardMs, call?.lastHeardMs ?: 0), call != null, m.moving && call?.fix == null)
    }
    sos.forEach { s -> if (members.none { it.node == s.node }) s.fix?.let { person(s.node, s.name, 0, it, s.lastHeardMs, true, false) } }
    places.forEach { p ->
        val kind = placeKindName(p.kind)
        out += Bubble("m${p.id}", Kind.PLACE, p.id, p.point, shortName(p.name.ifBlank { kind }), "", if (p.name.isBlank()) kind else "$kind, ${p.name.trim()}", place = p.kind)
    }
    me.fix?.let { f ->
        out += Bubble(
            "me", Kind.ME, 0, f.point, "You", initials(me.name), "You", me.color,
            faint = freshness(f.timeMs, now) == Freshness.OLD, accuracyM = f.accuracyM?.takeIf { it in 8f..5000f },
        )
    }
    return out.sortedBy { it.key }
}

// ---- Shape

internal const val PERSON_R = 26f
internal const val PLACE_R = 18f
internal const val RIM = 2f
/** Clear air between two bubbles that push each other. */
internal const val GAP = 5f
/** The furthest a circle may stand from its tip. */
internal const val MAX_TAIL = 122f

internal fun radius(kind: Kind) = if (kind == Kind.PLACE) PLACE_R else PERSON_R
/** From the tip to the circle's middle when nothing pushes. Also the shortest the tail may get, or it would vanish under the circle. */
internal fun rest(kind: Kind) = if (kind == Kind.PLACE) 30f else 41f

/** People stay near their spot, and places make room for them. */
internal fun weightOf(kind: Kind) = if (kind == Kind.PLACE) 0.25f else 1f

/** Fills [out] with the tail's three corners as x, y pairs, seen from the circle's middle: two under the circle, then the tip. */
internal fun tail(toTipX: Float, toTipY: Float, radius: Float, out: FloatArray) {
    val len = sqrt(toTipX * toTipX + toTipY * toTipY).coerceAtLeast(0.01f)
    val ux = toTipX / len
    val uy = toTipY / len
    // The base stays on the line between middle and tip, so both long sides are always equally long.
    val inset = radius * 0.62f
    val half = radius * 0.42f
    out[0] = ux * inset - uy * half; out[1] = uy * inset + ux * half
    out[2] = ux * inset + uy * half; out[3] = uy * inset - ux * half
    out[4] = toTipX; out[5] = toTipY
}

/**
 * Pushes circles apart until none overlap, while every tip stays where it is. Reads the first [n] of each array and
 * writes how far each circle moves from its resting place into [ox] and [oy].
 * A bubble with twice the [weight] gives way half as much.
 */
internal fun solve(n: Int, tipX: FloatArray, tipY: FloatArray, radius: FloatArray, rest: FloatArray, weight: FloatArray, ox: FloatArray, oy: FloatArray) {
    for (i in 0 until n) { ox[i] = 0f; oy[i] = 0f }
    for (round in 0 until 90) {
        var touched = false
        for (i in 0 until n) for (j in i + 1 until n) {
            var dx = tipX[j] + ox[j] - tipX[i] - ox[i]
            var dy = (tipY[j] - rest[j] + oy[j]) - (tipY[i] - rest[i] + oy[i])
            val want = radius[i] + radius[j] + GAP
            val d2 = dx * dx + dy * dy
            if (d2 >= want * want) continue
            var d = sqrt(d2)
            if (want - d > 0.1f) touched = true
            if (d < 0.5f) {
                // On top of each other: part sideways, in a direction that's always the same for the same pair.
                val a = ((i * 47 + j * 29) % 60 - 30) * PI.toFloat() / 180
                dx = cos(a); dy = sin(a); d = 1f
            }
            var ux = dx / d
            var uy = dy / d
            if (abs(ux) < 0.25f) {
                // Straight above each other, the tails would only push them back together.
                ux = if (ux < 0) -0.25f else 0.25f
                uy = if (uy < 0) -0.97f else 0.97f
            }
            val push = want - min(d, want)
            val share = weight[j] / (weight[i] + weight[j])
            ox[i] -= ux * push * share; oy[i] -= uy * push * share
            ox[j] += ux * push * (1 - share); oy[j] += uy * push * (1 - share)
        }
        for (i in 0 until n) {
            val x = ox[i]
            val y = oy[i] - rest[i]
            val len = sqrt(x * x + y * y)
            val k = if (len < 0.01f) { ox[i] = 0f; oy[i] = 0f; continue } else if (len < rest[i]) rest[i] / len else if (len > MAX_TAIL) MAX_TAIL / len else continue
            ox[i] = x * k
            oy[i] = y * k + rest[i]
        }
        if (!touched) return
    }
}

/** The short way round from one direction to another, -180 until 180. */
internal fun turn(from: Float, to: Float): Float {
    val d = (to - from) % 360f
    return if (d >= 180) d - 360 else if (d < -180) d + 360 else d
}

// ---- Movement

/** Where the camera puts things. Always asked while drawing, so bubbles and map can't drift apart. */
internal interface Projector {
    /** Latitude and longitude pairs to x and y pairs in dp. */
    fun project(geo: DoubleArray, out: DoubleArray)
    val zoom: Double
    val bearing: Double
}

/** One bubble on screen. */
internal class Pin(var b: Bubble) {
    /** The true position. */
    var tipX = 0f; var tipY = 0f
    /** From the tip to the middle of the circle. */
    var armX = 0f; var armY = -rest(b.kind)
    val x get() = tipX + armX
    val y get() = tipY + armY
    val r get() = radius(b.kind)

    private var ox = 0f; private var oy = 0f; private var vx = 0f; private var vy = 0f
    private var goalX = 0f; private var goalY = 0f
    private var placed = false
    private var grow = START; private var growV = 0f
    private var big = 1f; private var bigV = 0f
    private val bigGoal get() = if (b.selected) 1.15f else 1f
    val scale get() = grow * big
    /** Fades in while it grows. */
    val alpha get() = ((grow - START) / (1 - START)).coerceIn(0f, 1f) * if (b.faint) 0.55f else 1f

    /** Progress of a ring from 0 to 1, or -1. */
    var ring = -1f; var ringOut = false
    private var breath = if (b.unread) 0f else BREATHS
    /** The unread ring's swell, 0 to 1. Ends halfway and stays there. */
    val swell get() = 0.5f - 0.5f * cos(breath * 2 * PI.toFloat())

    /** Set by the painter, so a name doesn't jump from side to side. */
    var nameSide = 0
    var nameWidth = -1f

    var group: Pin? = null
    var members: List<Pin> = emptyList()

    fun change(to: Bubble, nowMs: Long) {
        if (to.unread && !b.unread) breath = 0f
        if (to.heardMs > b.heardMs && nowMs - to.heardMs < 15_000) pulse(out = false)
        if (to.name != b.name) nameWidth = -1f
        b = to
    }

    fun pulse(out: Boolean) { ring = 0f; ringOut = out }

    /** It was inside a group, and shows up again. */
    fun reappear() { placed = false; grow = START; growV = 0f }

    fun aim(x: Float, y: Float) {
        goalX = x; goalY = y
        if (!placed) { ox = x; oy = y; vx = 0f; vy = 0f; placed = true; pose() }
    }

    val moving get() = ox != goalX || oy != goalY || grow != 1f || big != bigGoal || ring >= 0 || (b.unread && breath < BREATHS)

    fun finish() {
        ox = goalX; oy = goalY; vx = 0f; vy = 0f
        grow = 1f; big = bigGoal; ring = -1f; breath = BREATHS
        pose()
    }

    fun step(dt: Float) {
        if (ox != goalX || oy != goalY) {
            vx += (-150f * (ox - goalX) - 15f * vx) * dt; ox += vx * dt
            vy += (-150f * (oy - goalY) - 15f * vy) * dt; oy += vy * dt
            if (abs(ox - goalX) < 0.15f && abs(oy - goalY) < 0.15f && abs(vx) < 0.5f && abs(vy) < 0.5f) { ox = goalX; oy = goalY; vx = 0f; vy = 0f }
        }
        if (grow != 1f) {
            growV += (-180f * (grow - 1) - 15f * growV) * dt; grow += growV * dt
            if (abs(grow - 1) < 0.004f && abs(growV) < 0.02f) { grow = 1f; growV = 0f }
        }
        if (big != bigGoal) {
            bigV += (-180f * (big - bigGoal) - 15f * bigV) * dt; big += bigV * dt
            if (abs(big - bigGoal) < 0.004f && abs(bigV) < 0.02f) { big = bigGoal; bigV = 0f }
        }
        if (ring >= 0) { ring += dt / 0.85f; if (ring >= 1) ring = -1f }
        if (breath < BREATHS) breath = min(BREATHS, breath + dt / 1.8f)
        pose()
    }

    private fun pose() {
        val rest = rest(b.kind)
        armX = ox; armY = oy - rest
        // A spring overshoots. The circle still never comes closer to the tip than at rest.
        val len = sqrt(armX * armX + armY * armY)
        if (len < 0.01f) { armX = 0f; armY = -rest } else if (len < rest) { armX *= rest / len; armY *= rest / len }
    }

    private companion object {
        const val START = 0.6f
        const val BREATHS = 4.25f
    }
}

/** All bubbles on one map. */
internal class BubbleField {
    /** Where drawing goes from bottom to top. Doesn't hold people who are inside a group. */
    var drawn: List<Pin> = emptyList(); private set
    var me: Pin? = null; private set
    /** Of the visible map. */
    var width = 0f
    var height = 0f
    /** Which way the phone faces, from true north. NaN when unknown. */
    var facing = Float.NaN; private set
    /** 0 to 1, over and over, while someone has an SOS. */
    var alarm = 0f; private set

    private val flying = FloatArray(6) { -1f }
    private val flyingTo = LongArray(6)
    val flights get() = flying.size

    private var still = false
    private var shown: List<Bubble>? = null
    private val byKey = HashMap<String, Pin>()
    private val groups = HashMap<String, Pin>()
    private var all: Array<Pin> = emptyArray()
    private var live: List<Pin> = emptyList()
    private var geo = DoubleArray(0)
    private var out = DoubleArray(0)
    private var leader = IntArray(0)
    private var nextLeader = IntArray(0)
    private var facingGoal = Float.NaN
    private var changed = false
    private var sosShown = false

    // The solver's numbers, and the tips it last saw.
    private var tipX = FloatArray(0); private var tipY = FloatArray(0)
    private var radius = FloatArray(0); private var rest = FloatArray(0); private var weight = FloatArray(0)
    private var ox = FloatArray(0); private var oy = FloatArray(0)
    private var movedSinceAsked = false

    /** True when there's something new to draw. [still] shows how things end up instead of moving them there. */
    fun show(list: List<Bubble>, headingDeg: Float?, still: Boolean, nowMs: Long): Boolean {
        var news = false
        if (still != this.still) { this.still = still; news = true }
        if (list != shown) {
            news = true
            changed = true
            shown = list
            val keys = list.mapTo(HashSet()) { it.key }
            byKey.keys.retainAll(keys)
            list.forEach { b -> byKey[b.key]?.change(b, nowMs) ?: byKey.put(b.key, Pin(b)) }
            all = Array(list.size) { byKey.getValue(list[it].key) }
            me = byKey["me"]
            sosShown = list.any { it.sos }
            geo = DoubleArray(list.size * 2) { val p = list[it / 2].point; if (it % 2 == 0) p.lat else p.lon }
            out = DoubleArray(list.size * 2)
            leader = IntArray(list.size) { -1 }
            nextLeader = IntArray(list.size)
        }
        if (headingDeg == null) {
            if (!facing.isNaN()) news = true
            facing = Float.NaN; facingGoal = Float.NaN
        } else if (facing.isNaN() || still) {
            if (facing != headingDeg) news = true
            facing = headingDeg; facingGoal = headingDeg
        } else if (abs(turn(facingGoal, headingDeg)) >= 2) {
            // A smaller turn isn't worth waking the screen for.
            facingGoal = headingDeg
            news = true
        }
        return news
    }

    /** Puts every tip where the camera has it now, and works out who has to make room. */
    fun place(p: Projector) {
        if (all.isEmpty()) { if (changed) rebuild(); changed = false; return }
        p.project(geo, out)
        for (i in all.indices) {
            val x = out[2 * i].toFloat()
            val y = out[2 * i + 1].toFloat()
            val b = all[i]
            if (b.tipX != x || b.tipY != y) { b.tipX = x; b.tipY = y; movedSinceAsked = true }
        }
        val regrouped = regroup(if (p.zoom >= CLOSE_ZOOM) CLOSE_LIMIT else LIMIT)
        if (regrouped || changed) rebuild()
        // The camera sliding along changes nothing between the bubbles.
        if (regrouped || changed || distancesChanged()) settle()
        changed = false
        if (still) live.forEach { it.finish() }
    }

    private fun groupable(b: Pin) = b.b.kind == Kind.PERSON && !b.b.sos && !b.b.selected

    /** More than [limit] people in one spot become one bubble with a number. True when someone joined or left one. */
    private fun regroup(limit: Int): Boolean {
        nextLeader.fill(-1)
        for (i in all.indices) {
            if (nextLeader[i] >= 0 || !groupable(all[i])) continue
            var count = 0
            for (j in i until all.size) if (joins(i, j)) count++
            if (count > limit) for (j in i until all.size) if (joins(i, j)) nextLeader[j] = i
        }
        if (nextLeader.contentEquals(leader)) return false
        val old = leader; leader = nextLeader; nextLeader = old
        return true
    }

    private fun joins(i: Int, j: Int): Boolean {
        if (nextLeader[j] >= 0 || !groupable(all[j])) return false
        val dx = all[j].tipX - all[i].tipX
        val dy = all[j].tipY - all[i].tipY
        return dx * dx + dy * dy < SPOT * SPOT
    }

    private fun rebuild() {
        val list = ArrayList<Pin>()
        val kept = HashSet<String>()
        for (i in all.indices) {
            val at = leader[i]
            if (at < 0) {
                if (all[i].group != null) { all[i].group = null; all[i].reappear() }
                list += all[i]
            } else if (at == i) {
                val inside = all.filterIndexed { j, _ -> leader[j] == i }
                val b = Bubble(
                    "g${all[i].b.key}", Kind.GROUP, 0, all[i].b.point, "${inside.size} people", inside.size.toString(), "${inside.size} people close together",
                    unread = inside.any { it.b.unread }, heardMs = inside.maxOf { it.b.heardMs },
                )
                // A ring only for a person who was heard, not because someone else joined the group.
                val heard = inside.any { it.ring >= 0 && !it.ringOut }
                val body = groups.getOrPut(b.key) { Pin(b) }
                body.change(b, Long.MAX_VALUE)
                if (heard && body.ring < 0) body.pulse(out = false)
                body.members = inside
                inside.forEach { it.group = body; it.ring = -1f }
                kept += b.key
                list += body
            }
        }
        groups.keys.retainAll(kept)
        live = list
        drawn = list.sortedBy { layer(it.b) }
        val n = list.size
        if (tipX.size < n) {
            tipX = FloatArray(n); tipY = FloatArray(n); radius = FloatArray(n); rest = FloatArray(n); weight = FloatArray(n); ox = FloatArray(n); oy = FloatArray(n)
        }
        for (i in 0 until n) {
            val b = list[i].b
            radius[i] = radius(b.kind) * (if (b.selected) 1.15f else 1f) + RIM
            rest[i] = rest(b.kind)
            weight[i] = weightOf(b.kind)
        }
        movedSinceAsked = true
    }

    private fun layer(b: Bubble) = when {
        b.selected -> 6
        b.sos -> 5
        else -> b.kind.ordinal
    }

    private fun aimGroups() {
        for (g in live) if (g.members.isNotEmpty()) {
            var x = 0f
            var y = 0f
            for (m in g.members) { x += m.tipX; y += m.tipY }
            g.tipX = x / g.members.size; g.tipY = y / g.members.size
        }
    }

    private fun distancesChanged(): Boolean {
        aimGroups()
        if (live.isEmpty()) return false
        val dx = live[0].tipX - tipX[0]
        val dy = live[0].tipY - tipY[0]
        for (i in live.indices) if (abs(live[i].tipX - tipX[i] - dx) > 1 || abs(live[i].tipY - tipY[i] - dy) > 1) return true
        return false
    }

    private fun settle() {
        aimGroups()
        for (i in live.indices) { tipX[i] = live[i].tipX; tipY[i] = live[i].tipY }
        solve(live.size, tipX, tipY, radius, rest, weight, ox, oy)
        for (i in live.indices) live[i].aim(ox[i], oy[i])
    }

    /** Something went out from this phone. */
    fun sent(to: ThreadId) {
        val from = me ?: return
        if (still) return
        from.pulse(out = true)
        var slot = 0
        for (i in flying.indices) { if (flying[i] < 0) { slot = i; break }; if (flying[i] > flying[slot]) slot = i }
        flying[slot] = 0f
        flyingTo[slot] = to
    }

    /** How far flight [i] has come, or -1. Fast at first, then easing in. */
    fun progress(i: Int): Float { val t = flying[i]; return if (t < 0) -1f else 1 - (1 - t) * (1 - t) }

    fun isFor(i: Int, body: Pin): Boolean = when (body.b.kind) {
        Kind.PERSON -> flyingTo[i] == GROUP || flyingTo[i] == body.b.id
        Kind.GROUP -> flyingTo[i] == GROUP || body.members.any { it.b.id == flyingTo[i] }
        else -> false
    }

    /** An SOS keeps pulsing. Everything else comes to rest, and then no frame is drawn. */
    val moving get() = restless || (sosShown && !still)
    val restless get() = !still && (live.any { it.moving } || facing != facingGoal && !facing.isNaN() || flying.any { it >= 0 })

    fun step(seconds: Float) {
        var left = seconds.coerceIn(0f, 0.1f)
        alarm = (alarm + left / 2.2f) % 1f
        while (left > 0) {
            val dt = min(left, 0.02f)
            left -= dt
            for (b in live) if (b.moving) b.step(dt)
            for (i in flying.indices) if (flying[i] >= 0) { flying[i] += dt / 0.7f; if (flying[i] >= 1) flying[i] = -1f }
            val d = turn(facing, facingGoal)
            if (!d.isNaN()) facing = if (abs(d) < 0.4f) facingGoal else (facing + d * (1 - exp(-dt * 9)) + 360) % 360
        }
    }

    /** True once after anything has moved with the camera. */
    fun takeMoved() = movedSinceAsked.also { movedSinceAsked = false }

    /** What a finger at this spot means. First what's exactly there, then what's within a fingertip. */
    fun pick(x: Float, y: Float): Pin? = hit(x, y, 0f) ?: hit(x, y, 24f)

    private fun hit(x: Float, y: Float, atLeast: Float): Pin? = drawn.lastOrNull { b ->
        val reach = max((b.r + RIM) * b.scale, atLeast)
        val dx = x - b.x
        val dy = y - b.y
        dx * dx + dy * dy <= reach * reach
    }

    private companion object {
        /** People this close are in one spot. */
        const val SPOT = 38f
        const val LIMIT = 8
        /** Zoomed right in, more fit around one spot. */
        const val CLOSE_LIMIT = 14
        const val CLOSE_ZOOM = 17.5
    }
}
