package com.michael.roam.engine

import com.michael.roam.model.*
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Everything the screens can see and do. [RoamEngine] is the real one; tests and screenshots use
 * a fake. Actions return at once: results show up in the flows.
 */
interface RoamApi {
    val me: StateFlow<Me>
    val crew: StateFlow<Crew?>
    val radio: StateFlow<RadioStatus>
    val members: StateFlow<List<Member>>
    val threads: StateFlow<List<Thread>>
    val places: StateFlow<List<Place>>
    val settings: StateFlow<Settings>
    val mySos: StateFlow<MySos?>
    val crewSos: StateFlow<List<CrewSos>>
    val request: StateFlow<LocationRequest?>
    /** The person being sought with [seek]. */
    val closeBy: StateFlow<CloseBy?>
    /** Someone wants this phone to light up. */
    val lightRequest: StateFlow<LightRequest?>
    /** Radios seen by the current scan. Empty when not scanning. */
    val found: StateFlow<List<FoundRadio>>
    /** A search for radios is running. */
    val scanning: StateFlow<Boolean>
    /** A member who looks like the same person on a new radio: old node to new node. */
    val samePerson: StateFlow<Pair<Member, Member>?>
    /** The radio has just sent something from this phone: the person it's for, or [GROUP]. Only for the map's animation. */
    val sent: SharedFlow<ThreadId>
    /** The Find screen's progress. Null when it's closed. */
    val finding: StateFlow<Finding?>
    val checkIn: StateFlow<CheckIn?>
    /** The range log. */
    val reach: StateFlow<List<ReachCell>>
    /** Short confirmations and errors for a snackbar. */
    val notices: SharedFlow<String>

    fun messages(thread: ThreadId): StateFlow<List<Message>>

    // Me
    fun setProfile(name: String, color: Int)
    fun setStatus(text: String)
    fun setSharing(on: Boolean)
    fun changeSettings(change: (Settings) -> Settings)
    /** Call after a permission prompt so waiting work can start. */
    fun permissionsChanged()

    // Crew
    fun createCrew(name: String)
    /** False when the text isn't an invite. */
    fun joinCrew(link: String): Boolean
    /** Forgets the key, messages, members and places on this phone, and puts the radio's old channel back. */
    fun leaveCrew()

    // Radio
    fun startScan()
    fun stopScan()
    fun connect(address: String)
    fun reconnect()
    fun disconnect()
    /** Backs up the radio's primary channel, then writes the crew's. */
    fun setUpRadio()
    /** Region code from Meshtastic's LoRa config (1 = US). */
    fun setRegion(code: Int)
    /** Restarts the radio. */
    fun setRadioName()
    /** Restarts the radio. */
    fun setScreenSeconds(seconds: Int)

    // Messages. Text is limited to 200 UTF-8 bytes.
    fun send(thread: ThreadId, text: String, replyToPacket: Long? = null)
    fun react(message: Message, emoji: String)
    fun retry(message: Message)
    fun delete(message: Message)
    /** Call only while the thread is on screen and the app is in front. */
    fun markRead(thread: ThreadId)
    fun setMuted(thread: ThreadId, muted: Boolean)

    // People and places
    fun askLocation(node: NodeNum)
    fun askEveryone()
    /** Find is open for this person. Null when it closes. */
    fun seek(node: NodeNum?)
    /** Asks them to hold up their phone while it blinks. Rings loudly there. */
    fun askLight(node: NodeNum)
    /** Found them, or no longer needed. */
    fun stopLight()
    /** Answers [lightRequest]. No also ends a light that's on. */
    fun answerLight(yes: Boolean)
    /** The Find screen is open on this person and in front, or null when it isn't. */
    fun setFinding(node: NodeNum?)
    /** Asks everyone, or asks again when mine is still open. */
    fun startCheckIn()
    fun answerCheckIn(ok: Boolean)
    /** Takes it off this phone only. */
    fun closeCheckIn()
    fun clearReach()
    fun mergeMembers(old: NodeNum, new: NodeNum)
    fun dismissSamePerson()
    fun removeMember(node: NodeNum)
    fun addPlace(kind: PlaceKind, name: String, point: GeoPoint, hours: Int?)
    fun removePlace(id: Long)

    // SOS
    fun startSos()
    /** Tells everyone you're safe and stops resending. */
    fun endSos()
    fun respondToSos(node: NodeNum)
    fun silenceSos(node: NodeNum)
    fun closeSos(node: NodeNum)

    // Compass runs only while something on screen needs it.
    fun setCompass(on: Boolean)
}

const val MAX_TEXT_BYTES = 200
