package com.michael.roam.map

import com.michael.roam.model.CrewSos
import com.michael.roam.model.Fix
import com.michael.roam.model.GeoPoint
import com.michael.roam.model.Me
import com.michael.roam.model.Member
import com.michael.roam.model.NodeNum
import com.michael.roam.model.Place
import com.michael.roam.model.PlaceKind
import com.michael.roam.ui.age
import com.michael.roam.ui.initials
import kotlin.math.roundToInt

/** A picture the map needs. Equal pictures are drawn once. */
internal sealed interface Art {
    data class Person(val initials: String, val color: Int, val freshness: Freshness) : Art
    data class Count(val n: Int) : Art
    data class Spot(val kind: PlaceKind) : Art
    data class Label(val name: String, val age: String?) : Art
    data class MyDot(val old: Boolean) : Art
    data object Sos : Art
    data object Heading : Art
}

internal fun Art.id() = "roam:" + toString()

/** Where a tap goes. */
internal sealed interface Target {
    data class Person(val node: NodeNum) : Target
    data class Spot(val id: Long) : Target
    data class Group(val points: List<GeoPoint>) : Target
}

/** Everything drawn over the base map, worked out ahead of time so it can be tested without a map. */
internal class Overlay(
    val people: String, val truth: String, val sos: String, val places: String, val me: String, val accuracy: String,
    val art: Set<Art>, val targets: Map<String, Target>, val sosShown: Boolean,
)

private const val NAME_MAX = 16
internal fun shortName(name: String): String {
    val n = name.trim().ifEmpty { "No name" }
    if (n.codePointCount(0, n.length) <= NAME_MAX) return n
    return n.substring(0, n.offsetByCodePoints(0, NAME_MAX - 1)).trimEnd() + "…"
}

/** Only an old position carries its age: a label on everyone would bury the map. */
private fun label(name: String, fix: Fix, now: Long, always: Boolean = false) = Art.Label(
    shortName(name),
    age(fix.timeMs, now).takeIf { freshness(fix.timeMs, now) == Freshness.OLD || (always && it != "now") },
)

internal fun overlay(me: Me, members: List<Member>, places: List<Place>, sos: List<CrewSos>, zoom: Double, now: Long): Overlay {
    val art = LinkedHashSet<Art>()
    val targets = HashMap<String, Target>()
    fun use(a: Art): String { art += a; return a.id() }
    fun tap(key: String, t: Target): String { targets[key] = t; return key }

    // An SOS without its own position still has the last place that person was seen.
    val calls = sos.mapNotNull { s -> (s.fix ?: members.find { it.node == s.node }?.fix)?.let { s to it } }
    val sosJson = GeoJson()
    calls.forEach { (s, fix) ->
        sosJson.point(fix.point, "img" to use(Art.Sos), "label" to use(label(s.name, fix, now, always = true)), "key" to tap("s${s.node}", Target.Person(s.node)))
    }

    val inTrouble = calls.map { it.first.node }.toSet()
    val shown = members.filter { it.node !in inTrouble && it.fix != null }.sortedBy { it.node }
    val byNode = shown.associateBy { it.node }
    val people = GeoJson()
    val truth = GeoJson()
    bunches(shown.map { Pin(it.node, it.fix!!.point) }, listOfNotNull(me.fix?.point) + calls.map { it.second.point }, zoom).forEach { b ->
        val spread = b.spread
        if (spread == null) {
            people.point(b.center, "img" to use(Art.Count(b.keys.size)), "key" to tap("g${b.keys.first()}", Target.Group(b.points)))
        } else b.keys.forEachIndexed { i, node ->
            val m = byNode.getValue(node)
            val fix = m.fix!!
            people.point(
                spread[i],
                "img" to use(Art.Person(initials(m.name), m.color, freshness(fix.timeMs, now))),
                "label" to use(label(m.name, fix, now)),
                "key" to tap("p$node", Target.Person(node)),
            )
            if (spread[i] != b.points[i]) {
                truth.line(listOf(b.points[i], spread[i]))
                truth.point(b.points[i])
            }
        }
    }

    val spots = GeoJson()
    places.forEach { p ->
        spots.point(p.point, "img" to use(Art.Spot(p.kind)), "label" to use(Art.Label(shortName(p.name), null)), "key" to tap("m${p.id}", Target.Spot(p.id)))
    }

    val mine = GeoJson()
    val ring = GeoJson()
    me.fix?.let { f ->
        val old = freshness(f.timeMs, now) != Freshness.FRESH
        val heading = me.headingDeg
        if (heading != null && !old) mine.point(f.point, "img" to use(Art.Heading), "turn" to heading.roundToInt())
        mine.point(f.point, "img" to use(Art.MyDot(old)), "turn" to 0)
        f.accuracyM?.takeIf { it in 8f..5000f }?.let { ring.polygon(groundCircle(f.point, it.toDouble())) }
    }
    return Overlay(people.toString(), truth.toString(), sosJson.toString(), spots.toString(), mine.toString(), ring.toString(), art, targets, calls.isNotEmpty())
}
