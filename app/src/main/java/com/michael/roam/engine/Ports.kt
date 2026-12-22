package com.michael.roam.engine

import com.michael.roam.model.*
import com.michael.roam.radio.LoraInfo
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow

/** What [RoamEngine] needs from the phone. Keeping Android behind these lets the whole engine run in a plain test. */

interface Clock {
    fun now(): Long
    suspend fun sleep(ms: Long)

    object System : Clock {
        override fun now() = java.lang.System.currentTimeMillis()
        override suspend fun sleep(ms: Long) = delay(ms)
    }
}

/** Writes return at once and happen in order on another thread. */
interface Storage {
    fun load(): Saved
    fun save(saved: Saved)
    fun members(): List<Member>
    fun messages(): List<Message>
    fun places(): List<Place>
    fun crewSos(): List<CrewSos>
    fun reach(): List<ReachCell>
    fun put(member: Member)
    fun put(message: Message)
    fun put(place: Place)
    fun put(sos: CrewSos)
    fun put(cell: ReachCell)
    fun deleteReach(id: Long)
    fun wipeReach()
    fun deleteMember(node: NodeNum)
    fun deleteMessage(id: Long)
    fun deletePlace(id: Long)
    fun deleteSos(node: NodeNum)
    /** Members, messages, places, SOS calls and the range log. */
    fun wipeCrewData()
}

interface Vault {
    /** 32 random bytes. */
    fun newKey(): ByteArray
    /** Encrypts for storage. Throws when the phone's keystore is broken. */
    fun seal(secret: ByteArray): String
    /** Null when it can't be opened on this phone any more. */
    fun open(sealed: String): ByteArray?
}

interface LocationSource {
    val fix: StateFlow<Fix?>
    val problem: StateFlow<LocationProblem?>
    val heading: StateFlow<Float?>
    /** In the background, the GPS runs only while [sharing] or [urgent] (my own SOS). */
    fun setPace(pace: LocationPace, urgent: Boolean, sharing: Boolean)
    fun setCompass(on: Boolean)
    /** After a permission change. */
    fun refresh()
}

interface Alerts {
    /** The unread messages of one thread, oldest first. */
    fun messages(thread: ThreadId, title: String, group: Boolean, unread: List<Message>)
    fun clearThread(thread: ThreadId)
    fun place(place: Place)
    fun clearPlace(id: Long)
    /** Shows every open SOS and sounds the alarm while [alarm] is true. */
    fun sos(open: List<CrewSos>, alarm: Boolean)
    /** My own SOS can't go out right now. Null when it can. */
    fun mySosStuck(reason: String?)
    /** My own SOS has been repeated for as long as it will be. False takes the notification away. */
    fun mySosStopped(stopped: Boolean)
    /** Someone wants this phone to light up. Null when that's over. Rings while [ring] is true. */
    fun light(request: LightRequest?, ring: Boolean)
    /** Null takes the warning away. */
    fun lowRadioBattery(percent: Int?)
    /** Someone asks if everyone is OK. Null takes it away. */
    fun checkIn(open: CheckIn?)
    /** One quiet notification per [key]. A null [title] takes it away. */
    fun note(key: String, title: String?, text: String = "", target: String = "home")
    fun clearAll()
}

interface Host {
    fun inFront(): Boolean
    fun phoneBattery(): Int?
    /** True while my SOS is on or someone else's is still sounding: nothing may restart the app. */
    fun sosActive(on: Boolean)
    /** Keeps the processor running, so an SOS is repeated on time. Called often: it has to be cheap. */
    fun keepAwake(on: Boolean)
    /** Starts or stops the background service. */
    fun keepRunning(on: Boolean)
}

/** Small state that is saved as one piece. Keys are already encrypted here. */
data class Saved(
    val name: String = "",
    val color: Int = 0,
    val status: String = "",
    val sharing: Boolean = true,
    val settings: Settings = Settings(),
    /** 0 until made. */
    val userId: Long = 0,
    val node: NodeNum = 0,
    val radioAddress: String? = null,
    /** False after the user disconnects, so the app doesn't reconnect behind their back. */
    val radioWanted: Boolean = false,
    val crew: SavedCrew? = null,
    /** Bluetooth address to the channel that radio had before ROAM. */
    val backups: Map<String, SavedChannel> = emptyMap(),
    val readMarks: Map<ThreadId, Long> = emptyMap(),
    val mutes: Set<ThreadId> = emptySet(),
    val mySos: MySos? = null,
    val mySosFirstSentMs: Long? = null,
    val mySosMessage: Long = 0,
    /** Handed to the radio at least once, so someone may have heard it even if the radio never confirmed. */
    val mySosTried: Boolean = false,
    val safe: SafeOwed? = null,
    /** Node to the number of its last call that is over, and of the one that's open. */
    val closedSos: Map<NodeNum, Long> = emptyMap(),
    val sosCalls: Map<NodeNum, Long> = emptyMap(),
    val notSamePerson: Set<Pair<NodeNum, NodeNum>> = emptySet(),
    val hiddenPlaces: Set<Long> = emptySet(),
    /** Places whose removal still has to be told to the crew. */
    val placeRemovals: List<Place> = emptyList(),
    /** What the crew was last told about me, and when. */
    val profileSent: String = "",
    val profileSentMs: Long = 0,
    val sentPoint: GeoPoint? = null,
    val sentPointMs: Long = 0,
    val lastFix: Fix? = null,
    val checkIn: CheckIn? = null,
)

data class SavedCrew(
    val name: String,
    val sealedKey: String,
    val channelName: String = "",
    val lora: LoraInfo? = null,
    /** Made on this phone, so this radio's settings are the crew's settings. */
    val mine: Boolean = false,
    /** The link it was joined with, when that link can't be rebuilt from the key alone. */
    val sealedLink: String? = null,
)

/** What a radio was like before ROAM changed it. Each part is taken once, and dropped once it's back. */
data class SavedChannel(
    val role: Int = 1, val name: String = "", /** Empty when there's no channel to put back. */ val sealedPsk: String = "", val positionPrecision: Int? = null, val sealedRaw: String? = null,
    /** Set only when joining changed the radio's LoRa settings. */
    val lora: LoraInfo? = null,
    /** Failed attempts to put it back. Each one wears the radio's memory a little, so they end. */
    val tries: Int = 0,
)

/** "I'm safe" goes out until it's relayed, a few times at most. [times] counts what the radio accepted. */
data class SafeOwed(val message: Long, val times: Int = 0, val nextMs: Long = 0)
