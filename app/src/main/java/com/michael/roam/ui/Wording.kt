package com.michael.roam.ui

import com.michael.roam.model.*
import com.michael.roam.model.Thread
import java.time.ZoneId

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
    data class Item(val message: Message, val first: Boolean, val last: Boolean, val showDelivery: Boolean) : ThreadRow {
        override val key get() = "m${message.id}"
    }
}

private const val RUN_GAP_MS = 5 * 60_000L

/** Oldest first. */
fun threadRows(messages: List<Message>, now: Long, zone: ZoneId = ZoneId.systemDefault()): List<ThreadRow> {
    val rows = ArrayList<ThreadRow>(messages.size + 8)
    val newestMine = messages.lastOrNull { it.mine }?.id
    var day: String? = null
    messages.forEachIndexed { i, m ->
        val label = dayLabel(m.timeMs, now, zone)
        val newDay = label != day
        if (newDay) {
            rows += ThreadRow.Day(label, "d${m.id}")
            day = label
        }
        fun joins(a: Message?, b: Message?) = a != null && b != null && a.from == b.from && a.mine == b.mine &&
            a.fromName == b.fromName && b.timeMs - a.timeMs < RUN_GAP_MS && dayLabel(a.timeMs, now, zone) == dayLabel(b.timeMs, now, zone)
        val settled = m.delivery == Delivery.SENT || m.delivery == Delivery.RELAYED || m.delivery == Delivery.DELIVERED
        rows += ThreadRow.Item(
            m,
            first = newDay || !joins(messages.getOrNull(i - 1), m),
            last = !joins(m, messages.getOrNull(i + 1)),
            showDelivery = m.mine && (m.id == newestMine || !settled),
        )
    }
    return rows
}

/** One line for the messages list. */
fun preview(t: Thread): String {
    val m = t.last ?: return if (t.id == GROUP) "Everyone in the group" else "No messages yet"
    val who = if (m.mine) "You" else if (t.id == GROUP) m.fromName else null
    val what = when (m.kind) {
        MessageKind.TEXT -> m.text
        MessageKind.PLACE -> "Marked a place: ${m.text}"
        MessageKind.SOS -> "SOS"
        MessageKind.SAFE -> "Is safe"
    }
    return if (who == null) what else "$who: $what"
}

/** What has happened with my SOS, one fact per line, strongest claim first in [headline]. */
data class SosStep(val text: String, val done: Boolean)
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
            SosStep(
                when {
                    !sent && !radioReady -> "Not sent yet. It goes out when your radio connects."
                    !sent -> "Your radio is sending it"
                    sos.timesSent == 1 -> "Sent once" + (last?.let { ", ${ageInSentence(it, now)}" } ?: "")
                    else -> "Sent ${sos.timesSent} times" + (last?.let { ", last ${ageInSentence(it, now)}" } ?: "")
                },
                sent,
            ),
            SosStep(if (heard) "Another radio picked it up" else "No other radio has been heard passing it on", heard),
            SosStep(if (seen.isEmpty()) "Nobody has opened it yet" else "Opened by ${joinNames(seen)}", seen.isNotEmpty()),
            SosStep(if (sos.coming.isEmpty()) "Nobody has said they're coming yet" else "${joinNames(sos.coming)} said they're coming", sos.coming.isNotEmpty()),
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
