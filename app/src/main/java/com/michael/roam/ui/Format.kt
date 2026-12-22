package com.michael.roam.ui

import com.michael.roam.model.Fix
import com.michael.roam.model.GeoPoint
import com.michael.roam.model.Units
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

// Everything the screens say about numbers. Pure Kotlin, covered by FormatTest.

private const val EARTH_M = 6_371_000.0
private const val FEET = 3.280839895
private const val MILE_M = 1609.344

fun distanceM(a: GeoPoint, b: GeoPoint): Double {
    val dLat = Math.toRadians(b.lat - a.lat)
    val dLon = Math.toRadians(b.lon - a.lon)
    val h = sin(dLat / 2) * sin(dLat / 2) +
        cos(Math.toRadians(a.lat)) * cos(Math.toRadians(b.lat)) * sin(dLon / 2) * sin(dLon / 2)
    return 2 * EARTH_M * asin(sqrt(h.coerceIn(0.0, 1.0)))
}

/** Degrees clockwise from true north, 0 until 360. */
fun bearingDeg(from: GeoPoint, to: GeoPoint): Double {
    val la1 = Math.toRadians(from.lat)
    val la2 = Math.toRadians(to.lat)
    val dLon = Math.toRadians(to.lon - from.lon)
    val y = sin(dLon) * cos(la2)
    val x = cos(la1) * sin(la2) - sin(la1) * cos(la2) * cos(dLon)
    return (Math.toDegrees(atan2(y, x)) + 360.0) % 360.0
}

private val PointsShort = listOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")
private val PointsLong = listOf("north", "northeast", "east", "southeast", "south", "southwest", "west", "northwest")

private fun point(deg: Double) = Math.floorMod((deg / 45.0).roundToInt(), 8)
fun compassShort(deg: Double) = PointsShort[point(deg)]
fun compassWord(deg: Double) = PointsLong[point(deg)]

/** Where something is compared with the way the phone points: -180 until 180, 0 is straight ahead. */
fun relativeDeg(bearing: Double, heading: Double): Double {
    val d = (bearing - heading) % 360.0
    return if (d >= 180) d - 360 else if (d < -180) d + 360 else d
}

fun turnWords(relative: Double): String = when {
    relative > -30 && relative < 30 -> "straight ahead"
    relative in 30.0..150.0 -> "to your right"
    relative in -150.0..-30.0 -> "to your left"
    else -> "behind you"
}

/** Split so the number can be set larger than its unit. */
data class Distance(val value: String, val unit: String) {
    override fun toString() = "$value $unit"
}

private fun grouped(n: Int) = String.format(Locale.US, "%,d", n)
private fun decimals(x: Double, places: Int) = String.format(Locale.US, "%.${places}f", x)

private fun nearest(x: Double, step: Int) = (x / step).roundToInt() * step

fun distance(meters: Double, units: Units): Distance = when (units) {
    Units.FEET_MILES -> {
        val feet = meters * FEET
        val miles = meters / MILE_M
        when {
            feet < 995 -> Distance(grouped(nearest(feet, 10).coerceAtLeast(10)), "ft")
            miles < 0.995 -> Distance(decimals(miles, 2), "mi")
            miles < 9.95 -> Distance(decimals(miles, 1), "mi")
            else -> Distance(grouped(miles.roundToInt()), "mi")
        }
    }
    Units.METRIC -> when {
        meters < 995 -> Distance(grouped(nearest(meters, if (meters < 100) 5 else 10).coerceAtLeast(5)), "m")
        meters < 9950 -> Distance(decimals(meters / 1000, 1), "km")
        else -> Distance(grouped((meters / 1000).roundToInt()), "km")
    }
}

/** Below this, two phones' errors are as large as the gap, so an arrow would be noise. */
private const val CLOSE_M = 15.0

data class Where(val meters: Double, val bearing: Double, val close: Boolean, val distance: Distance) {
    /** "0.4 mi NE", or "Close by". */
    val short get() = if (close) "Close by" else "$distance ${compassShort(bearing)}"
}

fun whereIs(me: Fix?, them: Fix?, units: Units): Where? {
    if (me == null || them == null) return null
    val m = distanceM(me.point, them.point)
    val doubt = maxOf(CLOSE_M, (me.accuracyM ?: 0f).toDouble(), (them.accuracyM ?: 0f).toDouble()).coerceAtMost(100.0)
    return Where(m, bearingDeg(me.point, them.point), m < doubt, distance(m, units))
}

private fun date(ms: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()

/** "now", "3 min ago", "5 hr ago", "yesterday", "4 days ago", "Dec 3". */
fun age(then: Long, now: Long, zone: ZoneId = ZoneId.systemDefault()): String {
    val min = (now - then) / 60_000
    if (min < 1) return "now"
    if (min < 60) return "$min min ago"
    val days = ChronoUnit.DAYS.between(date(then, zone), date(now, zone))
    return when {
        days == 0L || min < 12 * 60 -> "${min / 60} hr ago"
        days == 1L -> "yesterday"
        days < 7 -> "$days days ago"
        else -> date(then, zone).format(DateTimeFormatter.ofPattern("MMM d", Locale.getDefault()))
    }
}

/** For the middle of a sentence: "Position from 3 min ago", "Position from just now". */
fun ageInSentence(then: Long, now: Long, zone: ZoneId = ZoneId.systemDefault()) = age(then, now, zone).let { if (it == "now") "just now" else it }

/** Like [ageInSentence], but counts the first minute too. For following someone. */
fun ageClosely(then: Long, now: Long): String {
    val s = (now - then) / 1000
    return if (s < 10) "just now" else if (s < 60) "${s / 10 * 10} sec ago" else ageInSentence(then, now)
}

/** Someone who was walking isn't there any more, so an older position of theirs says so. */
fun fixWords(fix: Fix, moving: Boolean, now: Long): String =
    ageInSentence(fix.timeMs, now) + if (moving && now - fix.timeMs >= 2 * 60_000) ", while moving" else ""

/** How long until something ends: "20 min", "3 hr", "2 days". */
fun remaining(until: Long, now: Long): String {
    val min = ((until - now) / 60_000).coerceAtLeast(1)
    val hours = (min / 60.0).roundToInt()
    return when {
        min < 60 -> "$min min"
        hours < 48 -> "$hours hr"
        else -> "${(hours / 24.0).roundToInt()} days"
    }
}

fun clockTime(ms: Long, h24: Boolean, zone: ZoneId = ZoneId.systemDefault()): String =
    Instant.ofEpochMilli(ms).atZone(zone).format(DateTimeFormatter.ofPattern(if (h24) "HH:mm" else "h:mm a", Locale.getDefault()))

fun dayLabel(ms: Long, now: Long, zone: ZoneId = ZoneId.systemDefault()): String {
    val day = date(ms, zone)
    val today = date(now, zone)
    val ago = ChronoUnit.DAYS.between(day, today)
    return when {
        ago <= 0L -> "Today"
        ago == 1L -> "Yesterday"
        ago < 7 -> day.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.getDefault())
        day.year == today.year -> day.format(DateTimeFormatter.ofPattern("MMMM d", Locale.getDefault()))
        else -> day.format(DateTimeFormatter.ofPattern("MMMM d, yyyy", Locale.getDefault()))
    }
}

fun utf8Size(text: String) = text.toByteArray(Charsets.UTF_8).size

/** The longest start of [text] that fits in [max] bytes without cutting a character in half. */
fun fitBytes(text: String, max: Int): String {
    var bytes = 0
    var i = 0
    while (i < text.length) {
        val cp = text.codePointAt(i)
        val size = when {
            cp < 0x80 -> 1
            cp < 0x800 -> 2
            cp < 0x10000 -> 3
            else -> 4
        }
        if (bytes + size > max) break
        bytes += size
        i += Character.charCount(cp)
    }
    return text.substring(0, i)
}

/** Says nothing until the limit is close. Bytes and characters differ for accents and emoji, hence "about". */
fun roomLeft(text: String, max: Int, showBelow: Int = 40): String? {
    val left = max - utf8Size(text)
    return when {
        left < 0 -> "Too long by about ${-left} ${if (left == -1) "character" else "characters"}"
        left < showBelow -> "About $left ${if (left == 1) "character" else "characters"} left"
        else -> null
    }
}

/** "Ana", "Ana and Ben", "Ana, Ben and Cy", "Ana, Ben and 3 others". */
fun joinNames(names: List<String>): String = when (names.size) {
    0 -> ""
    1 -> names[0]
    2 -> "${names[0]} and ${names[1]}"
    3 -> "${names[0]}, ${names[1]} and ${names[2]}"
    else -> "${names[0]}, ${names[1]} and ${names.size - 2} others"
}

/** Up to two letters, so two people whose names start alike can be told apart. */
fun initials(name: String): String {
    val words = name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    fun first(w: String) = String(Character.toChars(w.codePointAt(0))).uppercase()
    return when (words.size) {
        0 -> "?"
        1 -> first(words[0])
        else -> first(words[0]) + first(words.last())
    }
}

private val Nine11 = setOf("US", "CA", "MX", "PR", "VI", "GU", "AS", "MP", "BS", "BB", "BM", "KY", "PH", "CR", "PA", "DO", "EC", "SV", "HN", "PY", "UY", "AR")

/** [country] is an ISO code. 112 works on GSM phones in most of the rest of the world. */
fun emergencyNumber(country: String) = if (country.uppercase(Locale.ROOT) in Nine11) "911" else "112"
