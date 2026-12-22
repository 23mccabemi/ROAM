package com.michael.roam.radio

import com.michael.roam.model.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/** One Meshtastic radio over Bluetooth. Knows the protocol; knows nothing about crews' data or screens. */
interface Radio {
    /** Everything except crewChannelActive, which the engine works out from [channels]. */
    val status: StateFlow<RadioStatus>
    val found: StateFlow<List<FoundRadio>>
    /** True while searching. A search ends by itself; [found] keeps its results. */
    val scanning: StateFlow<Boolean>
    /** The radio's 8 channels, once read. */
    val channels: StateFlow<List<ChannelInfo>>
    val lora: StateFlow<LoraInfo?>
    val events: Flow<RadioEvent>

    fun startScan()
    fun stopScan()
    /** Connects and keeps reconnecting until [disconnect], for as long as it takes. */
    fun connect(address: String)
    fun reconnectNow()
    fun disconnect()
    /** After a permission change or Bluetooth being switched on. */
    fun recheck()

    /**
     * Queues a packet and returns its id. The queue paces itself to the firmware's limits. SOS jumps it.
     * The result arrives as [RadioEvent.Sending], [RadioEvent.Relayed], [RadioEvent.Delivered] or [RadioEvent.Failed].
     */
    fun send(packet: OutPacket): Long
    /** Drops matching packets the radio hasn't taken yet, including ones due for another try. No event follows for those. */
    fun clearQueue(match: (OutPacket) -> Boolean = { true })

    /** Makes sure the radio has this channel, by reading it back. Writes nothing when it's already there. */
    suspend fun writeChannel(channel: ChannelInfo): Boolean
    /** Changes only the region (and turns transmit on). Everything else in the config is kept. */
    suspend fun setRegion(code: Int): Boolean
    /** Matches preset, region and slot to an invite. */
    suspend fun writeLora(lora: LoraInfo): Boolean
    suspend fun setOwner(longName: String, shortName: String): Boolean
    suspend fun setScreenSeconds(seconds: Int): Boolean
}

/** [settingsRaw] keeps the full original message, so putting a backup back loses nothing. */
data class ChannelInfo(val index: Int, val role: Int, val name: String, val psk: ByteArray, val positionPrecision: Int?, val settingsRaw: ByteArray? = null) {
    override fun equals(other: Any?) = other is ChannelInfo && index == other.index && role == other.role && name == other.name && psk.contentEquals(other.psk) && positionPrecision == other.positionPrecision
    override fun hashCode() = index * 31 + name.hashCode()
}

data class LoraInfo(val usePreset: Boolean, val preset: Int, val region: Int, val hopLimit: Int, val channelNum: Int)

enum class Lane { SOS, NORMAL, BACKGROUND }

data class OutPacket(
    val port: Int,
    val payload: ByteArray,
    val to: NodeNum = BROADCAST,
    val wantAck: Boolean = false,
    /** Null uses the radio's own setting. */
    val hopLimit: Int? = null,
    val lane: Lane = Lane.NORMAL,
    val replyId: Long? = null,
    val emoji: Boolean = false,
    val wantResponse: Boolean = false,
    /**
     * The key this may be sent under. It waits until the radio's channel 0 has exactly this key, so nothing meant for the
     * group goes out on a public channel after a radio swap or reset. Needed on everything the channel key protects:
     * all broadcasts, and positions sent to one person. Null sends under whatever key the radio has.
     */
    val channelKey: ByteArray? = null,
) {
    override fun equals(other: Any?) = other is OutPacket && port == other.port && payload.contentEquals(other.payload) && to == other.to &&
        wantAck == other.wantAck && hopLimit == other.hopLimit && lane == other.lane && replyId == other.replyId && emoji == other.emoji &&
        wantResponse == other.wantResponse && channelKey.contentEquals(other.channelKey)
    override fun hashCode() = (port * 31 + payload.contentHashCode()) * 31 + to.hashCode()
}

object Port {
    const val TEXT = 1
    const val POSITION = 3
    const val NODEINFO = 4
    const val ROUTING = 5
    const val ADMIN = 6
    const val WAYPOINT = 8
    const val ALERT = 11
    const val TELEMETRY = 67
    /** ROAM's own small messages (see RoamPacket). Ordinary Meshtastic apps ignore it. */
    const val PRIVATE = 256
}

sealed interface RadioEvent {
    /** Synced and ready to send. Also fires after every reconnect. */
    data class Ready(val node: NodeNum) : RadioEvent
    /** A packet from someone else, on [channel]. */
    data class Packet(
        val id: Long, val from: NodeNum, val to: NodeNum, val channel: Int, val port: Int, val payload: ByteArray,
        /** Null when the radio had no clock. Old packets replayed after a sync have an old time. */
        val rxTimeMs: Long?,
        val hops: Int?, val snr: Float?, val viaMqtt: Boolean,
        val replyId: Long?, val emoji: Boolean, val pkiEncrypted: Boolean,
    ) : RadioEvent
    /** What the radio itself knows about a node, from its database. */
    data class NodeKnown(val node: NodeNum, val longName: String, val shortName: String, val hasKey: Boolean, val lastHeardMs: Long?, val hops: Int?, val battery: Int?, val fix: Fix?) : RadioEvent
    data class Sending(val id: Long) : RadioEvent
    data class Relayed(val id: Long) : RadioEvent
    data class Delivered(val id: Long, val by: NodeNum) : RadioEvent
    /** [heardNoRelay]: transmitted but nobody was heard repeating it. For broadcasts that isn't a failure. */
    data class Failed(val id: Long, val reason: String, val heardNoRelay: Boolean) : RadioEvent
    /** A sentence from the radio's own firmware. */
    data class Notice(val text: String) : RadioEvent
}
