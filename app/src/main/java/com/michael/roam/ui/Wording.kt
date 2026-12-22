package com.michael.roam.ui

import com.michael.roam.model.*
import com.michael.roam.model.Thread
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.pow
import kotlin.math.roundToInt

// What the app claims, kept in one place because it has to match what the radio proved.

/** What tapping the strip's button does. */
enum class StripAction(val label: String) {
    CONNECT("Connect"), TURN_ON("Turn on"), ALLOW("Allow"), RECONNECT("Reconnect"), SET_REGION("Choose"), SET_UP("Set up")
}

data class Strip(val text: String, val detail: String? = null, val action: StripAction? = null, val attention: Boolean = false)

const val LOW_BATTERY = 15

fun stripFor(radio: RadioStatus, members: List<Member>, waiting: Int, now: Long): Strip {
    val queued = when (waiting) {
        0 -> null
        1 -> "1 message waiting"
        else -> "$waiting messages waiting"
    }
    return when (radio.state) {
        LinkState.NO_RADIO -> Strip("No radio connected", queued, StripAction.CONNECT, true)
        LinkState.BLUETOOTH_OFF -> Strip("Bluetooth is off", queued, StripAction.TURN_ON, true)
        LinkState.NEEDS_PERMISSION -> Strip("Bluetooth access is needed", queued, StripAction.ALLOW, true)
        LinkState.CONNECTING -> Strip("Connecting to the radio", queued)
        LinkState.SYNCING -> Strip("Reading the radio", queued)
        LinkState.LOST -> Strip("Radio out of reach", queued ?: "Trying again by itself", StripAction.RECONNECT, true)
        LinkState.READY -> when {
            radio.regionNeeded -> Strip("The radio needs a region", queued ?: "It can't send until then", StripAction.SET_REGION, true)
            !radio.crewChannelActive -> Strip("The radio isn't set up for your group", queued, StripAction.SET_UP, true)
            else -> {
                val battery = radio.battery
                val low = battery != null && battery <= LOW_BATTERY && !radio.charging
                val heard = members.maxOfOrNull { it.lastHeardMs } ?: 0L
                Strip(
                    when {
                        low -> "Radio battery low, $battery%"
                        battery != null -> "Radio $battery%"
                        else -> "Radio connected"
                    },
                    queued ?: when {
                        members.isEmpty() || heard == 0L -> "Nobody heard yet"
                        else -> "Group heard ${ageInSentence(heard, now)}"
                    },
                    attention = low,
                )
            }
        }
    }
}

fun deliveryWords(m: Message, recipient: String?): String = when (m.delivery) {
    Delivery.WAITING -> "Waiting for the radio"
    Delivery.SENDING -> "Sending"
    Delivery.SENT -> "Sent"
    Delivery.RELAYED -> "Passed on by another radio"
    Delivery.DELIVERED -> if (recipient != null) "Reached $recipient's radio" else "Reached their radio"
    Delivery.FAILED -> m.problem ?: "Not sent"
}

/** The small mark after the time on my own messages. */
enum class Tick { CLOCK, ONE, TWO, FAILED }

/** Two ticks mean the recipient's own radio confirmed it, which only a private message can prove. */
fun tickFor(m: Message): Tick = when (m.delivery) {
    Delivery.WAITING, Delivery.SENDING -> Tick.CLOCK
    Delivery.SENT, Delivery.RELAYED -> Tick.ONE
    Delivery.DELIVERED -> if (m.thread == GROUP) Tick.ONE else Tick.TWO
    Delivery.FAILED -> Tick.FAILED
}

/** An SOS and its "safe" repeat by themselves, so only these can be sent again by hand. */
fun canRetry(m: Message) = m.mine && m.delivery == Delivery.FAILED && (m.kind == MessageKind.TEXT || m.kind == MessageKind.PLACE)

/** These left the radio, or may have. "Not sent" would claim too much. */
private val Uncertain = listOf("may have gone out", "No reply from", "Couldn't reach", "radio got this")

fun failedLine(m: Message): String =
    if (Uncertain.any { m.problem?.contains(it) == true }) "Not confirmed. Tap to try again" else "Not sent. Tap to try again"

/** What the mark on one of my messages proves, and what it doesn't. */
fun tickMeaning(m: Message, recipient: String?): String = when (m.delivery) {
    Delivery.WAITING -> "Waiting for your radio. It sends by itself once the radio is connected and set up."
    Delivery.SENDING -> "Your radio has this and is sending it."
    Delivery.SENT -> if (m.thread == GROUP) "Your radio sent this. No other radio has been heard passing it on." else "Your radio sent this. ${recipient ?: "The other person"}'s radio hasn't confirmed it yet."
    Delivery.RELAYED -> "Another radio passed this on. That doesn't show who has read it."
    Delivery.DELIVERED -> if (m.thread == GROUP) "Another radio confirmed this. That doesn't show who has read it." else "This reached ${recipient ?: "the other person"}'s radio. That doesn't show whether it's been read."
    Delivery.FAILED -> m.problem ?: "This wasn't sent."
}

/** The quiet line above the message field, or null when messages go out right away. */
fun composerNote(radio: RadioStatus): String? = when {
    radio.state != LinkState.READY -> "Radio not connected. Messages will send later."
    radio.regionNeeded || !radio.crewChannelActive -> "Radio not set up yet. Messages will send later."
    else -> null
}

fun lastSeen(m: Member, now: Long): String = if (m.lastHeardMs > 0) "Last seen ${ageInSentence(m.lastHeardMs, now)}" else "Not heard yet"

fun peopleCount(others: Int): String = if (others == 0) "Only you so far" else "${others + 1} people"

/** One line on a check-in, for lists. */
fun checkInWords(c: CheckIn?, members: List<Member>): String {
    if (c == null) return "Ask the whole group at once"
    if (!c.mine && c.myAnswer == null) return "${c.byName} is asking"
    if (!c.mine && !c.answerSent) return "Your answer is waiting for the radio"
    val hands = members.count { c.answers[it.node]?.ok == false }
    val ok = members.count { c.answers[it.node]?.ok == true }
    return "$ok of ${members.size} OK" + if (hands > 0) ", $hands ${if (hands == 1) "needs" else "need"} a hand" else ""
}

/** People first by distance, then those whose position isn't known, most recently heard first. */
fun byDistance(members: List<Member>, me: Fix?): List<Member> =
    members.sortedWith(
        compareBy<Member> { m -> val f = m.fix; if (me != null && f != null) distanceM(me.point, f.point) else Double.MAX_VALUE }
            .thenByDescending { it.lastHeardMs },
    )

sealed interface ThreadRow {
    val key: String

    data class Day(val label: String, override val key: String) : ThreadRow
    /** [first] and [last] are within a run of messages from one sender. */
    data class Item(val message: Message, val first: Boolean, val last: Boolean) : ThreadRow {
        override val key get() = "m${message.id}"
    }
}

/** Shown as a line across the chat, not as someone's bubble. */
val Message.isEvent get() = kind == MessageKind.SOS || kind == MessageKind.SAFE

private const val RUN_GAP_MS = 5 * 60_000L

/** Oldest first. */
fun threadRows(messages: List<Message>, now: Long, zone: ZoneId = ZoneId.systemDefault()): List<ThreadRow> {
    val rows = ArrayList<ThreadRow>(messages.size + 8)
    var day: String? = null
    messages.forEachIndexed { i, m ->
        val label = dayLabel(m.timeMs, now, zone)
        val newDay = label != day
        if (newDay) {
            rows += ThreadRow.Day(label, "d${m.id}")
            day = label
        }
        fun joins(a: Message?, b: Message?) = a != null && b != null && a.from == b.from && a.mine == b.mine && !a.isEvent && !b.isEvent &&
            a.fromName == b.fromName && b.timeMs - a.timeMs < RUN_GAP_MS && dayLabel(a.timeMs, now, zone) == dayLabel(b.timeMs, now, zone)
        rows += ThreadRow.Item(
            m,
            first = newDay || !joins(messages.getOrNull(i - 1), m),
            last = !joins(m, messages.getOrNull(i + 1)),
        )
    }
    return rows
}

/** One line for the chat list. My own messages have a tick in front instead of my name. */
fun preview(t: Thread): String {
    val m = t.last ?: return if (t.id == GROUP) "Say hi to everyone" else "Tap to say hi"
    return when (m.kind) {
        MessageKind.TEXT -> named(m, m.text)
        MessageKind.PLACE -> named(m, "Marked ${m.text.ifBlank { "a place" }}")
        MessageKind.SOS, MessageKind.SAFE -> eventWords(m)
    }
}

private fun named(m: Message, what: String) = if (m.thread == GROUP && !m.mine) "${m.fromName}: $what" else what

fun eventWords(m: Message): String = when (m.kind) {
    MessageKind.SAFE -> if (m.mine) "You said you're safe" else "${m.fromName} is safe"
    else -> when {
        !m.mine -> "${m.fromName} sent an SOS"
        m.delivery == Delivery.WAITING || m.delivery == Delivery.FAILED -> "Your SOS"
        else -> "You sent an SOS"
    }
}

/** For the right edge of the chat list: "9:14 PM", "Yesterday", "Friday", "Dec 3". */
fun listTime(ms: Long, now: Long, h24: Boolean, zone: ZoneId = ZoneId.systemDefault()): String {
    fun day(t: Long) = Instant.ofEpochMilli(t).atZone(zone).toLocalDate()
    val ago = ChronoUnit.DAYS.between(day(ms), day(now))
    return if (ago <= 0) clockTime(ms, h24, zone) else if (ago < 7) dayLabel(ms, now, zone) else age(ms, now, zone)
}

/** A place name that says whose position it was, within the radio's limit. */
fun myPlaceName(name: String, maxBytes: Int): String {
    val end = "'s location"
    return fitBytes(name.trim(), maxBytes - end.length).trimEnd() + end
}

/** What has happened with my SOS, one fact per step. [headline] is the strongest of them. */
data class SosStep(val text: String, val done: Boolean, val detail: String? = null)
data class SosReport(val headline: String, val steps: List<SosStep>)

fun sosReport(sos: MySos, radioReady: Boolean, now: Long): SosReport {
    val sent = sos.timesSent > 0
    // Either one proves that some radio had it, even if the relay itself wasn't overheard.
    val heard = sos.relayed || sos.seenBy.isNotEmpty() || sos.coming.isNotEmpty()
    val seen = (sos.seenBy + sos.coming).distinct()
    val headline = when {
        sos.coming.isNotEmpty() -> "${joinNames(sos.coming)} ${if (sos.coming.size == 1) "is" else "are"} coming"
        seen.isNotEmpty() -> "Seen by ${joinNames(seen)}"
        sos.relayed -> "Passed on by another radio"
        sent -> "Sent, no answer yet"
        radioReady -> "Sending"
        else -> "Waiting for your radio"
    }
    val last = sos.lastSentMs
    return SosReport(
        headline,
        listOf(
            when {
                sent -> SosStep("Sent", true, last?.let { ageInSentence(it, now) }?.let { if (sos.timesSent > 1) "${sos.timesSent} times, last $it" else it.replaceFirstChar { c -> c.uppercase() } })
                sos.problem != null -> SosStep("Not sent yet", false)
                else -> SosStep("Not sent yet", false, if (radioReady) "Your radio is sending it" else "It goes out when your radio connects")
            },
            // Until there's proof, a step says what it's waiting for, so it can't be read as done.
            SosStep(if (heard) "Picked up by another radio" else "Waiting for another radio to pick it up", heard),
            SosStep(if (seen.isEmpty()) "Waiting for someone to see it" else "Seen by ${joinNames(seen)}", seen.isNotEmpty()),
            SosStep(if (sos.coming.isEmpty()) "Waiting for someone to come" else "${joinNames(sos.coming)} ${if (sos.coming.size == 1) "is" else "are"} coming", sos.coming.isNotEmpty()),
        ),
    )
}

fun placeKindName(kind: PlaceKind) = when (kind) {
    PlaceKind.MEET -> "Meeting point"
    PlaceKind.WARNING -> "Warning"
    PlaceKind.CAMP -> "Camp"
    PlaceKind.NOTE -> "Note"
}

fun signalWords(rssi: Int) = when {
    rssi >= -65 -> "Very close"
    rssi >= -85 -> "Nearby"
    else -> "Far away"
}

// ---- Colour

private fun light(rgb: Int): Double {
    fun ch(shift: Int): Double {
        val v = (rgb shr shift and 0xFF) / 255.0
        return if (v <= 0.03928) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
    }
    return 0.2126 * ch(16) + 0.7152 * ch(8) + 0.0722 * ch(0)
}

fun contrast(a: Int, b: Int): Double {
    val x = light(a)
    val y = light(b)
    return (maxOf(x, y) + 0.05) / (minOf(x, y) + 0.05)
}

/** [rgb] moved towards white or black just far enough to read as small text on [on]. Both opaque. */
fun readable(rgb: Int, on: Int): Int {
    val towards = if (contrast(0xFFFFFF, on) > contrast(0x000000, on)) 255 else 0
    fun mix(shift: Int, t: Double) = ((rgb shr shift and 0xFF) * (1 - t) + towards * t).roundToInt() shl shift
    for (step in 0..20) {
        val c = (0xFF shl 24) or mix(16, step / 20.0) or mix(8, step / 20.0) or mix(0, step / 20.0)
        if (contrast(c, on) >= 4.5) return c
    }
    return (0xFF shl 24) or (towards * 0x010101)
}
