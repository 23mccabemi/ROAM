package com.michael.roam.model

/** Everything the app shows. Plain Kotlin: no Android types, so it can be tested anywhere. */

const val BROADCAST: Long = 0xFFFFFFFFL

/** Meshtastic node number as an unsigned 32-bit value held in a Long. */
typealias NodeNum = Long

fun NodeNum.nodeId(): String = "!" + toString(16).padStart(8, '0')

data class GeoPoint(val lat: Double, val lon: Double)

/** A position and when it was true. [accuracyM] is null when the sender didn't say. */
data class Fix(val point: GeoPoint, val timeMs: Long, val accuracyM: Float? = null, val altitudeM: Int? = null)

data class Member(
    val node: NodeNum,
    val name: String,
    /** Random id made once per phone. Lets a member keep their identity when they change radios. */
    val userId: Long? = null,
    /** Index into the member palette. */
    val color: Int = 0,
    val status: String = "",
    val fix: Fix? = null,
    /** Last time any packet from them arrived. */
    val lastHeardMs: Long = 0,
    val phoneBattery: Int? = null,
    val radioBattery: Int? = null,
    /** Relays the last packet took. Null when unknown, 0 when heard directly. */
    val hops: Int? = null,
    val snr: Float? = null,
    /** The radio has this member's public key, so a private message can be sent. */
    val canMessagePrivately: Boolean = false,
    val muted: Boolean = false,
    /** On the move when that position was sent, going by the one before it. */
    val moving: Boolean = false,
)

/** GROUP or a member's node number. */
typealias ThreadId = Long
const val GROUP: ThreadId = BROADCAST

enum class Delivery {
    /** Waiting for the radio. Sent by itself when the radio is back. */
    WAITING,
    SENDING,
    /** The radio transmitted it, but no relay has been heard. Final for a group message. */
    SENT,
    /** Another node repeated it. Not proof that anyone read it. */
    RELAYED,
    /** Reached the recipient's radio (private messages only). */
    DELIVERED,
    FAILED,
}

enum class MessageKind { TEXT, PLACE, SOS, SAFE }

data class Message(
    /** Local id, stable for the message's life. */
    val id: Long,
    /** Id on the air; changes on a retry. 0 until sent. */
    val packetId: Long = 0,
    val thread: ThreadId,
    val from: NodeNum,
    /** Name and colour as they were when it was sent. */
    val fromName: String,
    val fromColor: Int,
    val mine: Boolean,
    val text: String,
    val timeMs: Long,
    val kind: MessageKind = MessageKind.TEXT,
    val delivery: Delivery = Delivery.SENT,
    /** Plain-language reason when [delivery] is FAILED. */
    val problem: String? = null,
    val replyToPacket: Long? = null,
    /** Emoji to the names of who reacted. */
    val reactions: Map<String, List<String>> = emptyMap(),
    /** For PLACE and SOS. */
    val point: GeoPoint? = null,
    val placeId: Long? = null,
)

data class Thread(val id: ThreadId, val title: String, val last: Message?, val unread: Int, val muted: Boolean)

enum class PlaceKind { MEET, WARNING, CAMP, NOTE }

/** A marked place. Travels as a Meshtastic waypoint, so the official app shows it too. */
data class Place(
    val id: Long,
    val kind: PlaceKind,
    val name: String,
    val point: GeoPoint,
    val by: NodeNum,
    val byName: String,
    val timeMs: Long,
    val expiresMs: Long? = null,
)

enum class LinkState { NO_RADIO, BLUETOOTH_OFF, NEEDS_PERMISSION, CONNECTING, SYNCING, READY, LOST }

data class RadioStatus(
    val state: LinkState = LinkState.NO_RADIO,
    val deviceName: String? = null,
    /** 0..100, null when unknown. */
    val battery: Int? = null,
    val charging: Boolean = false,
    val firmware: String? = null,
    val node: NodeNum? = null,
    /** The radio's primary channel really is this crew's private one (read back and compared). */
    val crewChannelActive: Boolean = false,
    /** Set when the radio needs the user to choose a region before it may transmit. */
    val regionNeeded: Boolean = false,
    /** One plain sentence when something needs attention, e.g. "Put the code shown on the radio into the pairing box." */
    val note: String? = null,
)

data class FoundRadio(val address: String, val name: String, val rssi: Int, val paired: Boolean)

data class Crew(val name: String, /** https://meshtastic.org/e/... link. Contains the key: treat as a secret. */ val inviteLink: String)

data class Me(
    val name: String = "",
    val color: Int = 0,
    val status: String = "",
    val sharing: Boolean = true,
    val fix: Fix? = null,
    /** Degrees from true north, null when the phone has no compass or nobody is looking. */
    val headingDeg: Float? = null,
    val locationProblem: LocationProblem? = null,
)

enum class LocationProblem { NO_PERMISSION, TURNED_OFF, SEARCHING }

/** How often this phone's position goes out. Distance and time must both pass before a send. */
enum class LocationPace(val minMeters: Int, val minSeconds: Int) {
    CLOSE(10, 30),
    NORMAL(25, 60),
    SAVER(100, 300),
}

enum class ThemeChoice { AUTO, LIGHT, DARK, RED }
enum class BaseMap { STREETS, TOPO, SATELLITE }
enum class Units { FEET_MILES, METRIC }

data class Settings(
    val pace: LocationPace = LocationPace.NORMAL,
    val theme: ThemeChoice = ThemeChoice.DARK,
    val baseMap: BaseMap = BaseMap.STREETS,
    val units: Units = Units.FEET_MILES,
    val autoUpdate: Boolean = true,
    /** Ring out loud when someone asks this phone to light up. */
    val loudLight: Boolean = true,
    /** Say so when someone is further away than this. 0 is off. */
    val farMeters: Int = 0,
    /** Say so when nothing has been heard from someone for this long. 0 is off. */
    val quietMinutes: Int = 0,
    /** Remember where the radio had contact. Stays on this phone. */
    val rangeLog: Boolean = false,
    val rangeOnMap: Boolean = true,
)

/** My own SOS. */
data class MySos(
    val startedMs: Long,
    val lastSentMs: Long? = null,
    /** Times the radio accepted it for sending. */
    val timesSent: Int = 0,
    /** Another radio repeated it at least once. */
    val relayed: Boolean = false,
    /** People whose phones reported that they opened it. */
    val seenBy: List<String> = emptyList(),
    val coming: List<String> = emptyList(),
    val fix: Fix? = null,
    /** Why it isn't going out right now, or that it's no longer repeated. Null while all is well. */
    val problem: String? = null,
)

/** Someone else's SOS. Stays until they say they're safe or it's closed by hand. */
data class CrewSos(
    val node: NodeNum,
    val name: String,
    val startedMs: Long,
    val lastHeardMs: Long,
    val fix: Fix?,
    val silenced: Boolean = false,
    val iAmComing: Boolean = false,
)

/** A round of "where is everyone?". */
data class LocationRequest(val startedMs: Long, val asked: Int, val answered: Set<NodeNum>)

enum class Trend { WARMER, COLDER, STEADY }

/** How asking someone to light up their phone is going. */
enum class LightState { ASKED, LIT, DECLINED, NO_ANSWER, /** Their radio didn't confirm it. */ UNREACHED }

/** The last stretch of finding [node]. */
data class CloseBy(
    val node: NodeNum,
    /** Close enough, as far as GPS knows, that this phone listens for theirs. */
    val listening: Boolean = false,
    /** Their phone's signal, 0 to 1. Not a distance. Null while it isn't heard. */
    val strength: Float? = null,
    val trend: Trend = Trend.STEADY,
    val light: LightState? = null,
)

/** Someone who is looking for me wants my phone to light up. Once [accepted], it does. */
data class LightRequest(val node: NodeNum, val name: String, val color: Int, val startedMs: Long, val accepted: Boolean = false)
/** What the Find screen is doing to keep one person's position fresh. */
data class Finding(val node: NodeNum, val step: FindStep, /** Why nothing can be asked, for [FindStep.STUCK]. */ val problem: String? = null)

enum class FindStep {
    /** The question is out. */
    ASKING,
    /** The position is recent, and asked for again while either of us moves. */
    FRESH,
    /** Neither of us is moving, so there's nothing to ask. */
    STILL,
    /** The last question got no answer. The next one waits longer. */
    NO_ANSWER,
    STUCK,
}

/** A round of "everyone OK?". There's one at a time: a new one replaces the last. */
data class CheckIn(
    /** 1 until 4095. The same in the packet and in the text for other apps. */
    val id: Int,
    val by: NodeNum,
    val byName: String,
    val mine: Boolean,
    val startedMs: Long,
    val answers: Map<NodeNum, CheckAnswer> = emptyMap(),
    val myAnswer: CheckAnswer? = null,
    /** The radio took my answer. False while it waits. */
    val answerSent: Boolean = false,
    /** Last time it was asked, for "ask again". */
    val askedMs: Long = startedMs,
)

data class CheckAnswer(val ok: Boolean, val timeMs: Long)

enum class Reach { GOOD, MIXED, NONE }

/** A small square of ground, and how the radio did there. */
data class ReachCell(val id: Long, val point: GeoPoint, val good: Int, val none: Int, val lastMs: Long) {
    val reach get() = if (none == 0) Reach.GOOD else if (good == 0) Reach.NONE else Reach.MIXED
}
