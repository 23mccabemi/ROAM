package com.michael.roam.radio

import com.michael.roam.model.*
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Base64
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** Which part of the radio's settings a Config message carries. The number is its field in Config. */
internal object ConfigPart {
    const val DEVICE = 1
    const val DISPLAY = 5
    const val LORA = 6
    const val SECURITY = 8
}

internal object Role {
    const val DISABLED = 0
    const val PRIMARY = 1
}

/** Routing results, plus the firmware's own send errors where they mean something different. */
internal object Err {
    const val NONE = 0
    const val MAX_RETRANSMIT = 5
    const val TOO_LARGE = 7
    const val QUEUE_FULL = 32
    const val NO_INTERFACE = 33
    const val TX_OFF = 34
    const val HANDLED_LOCALLY = 35
    const val RATE_LIMIT = 38
}

internal class DataIn(
    val port: Int, val payload: ByteArray, val wantResponse: Boolean,
    val requestId: Long, val replyId: Long, val emoji: Boolean,
)

internal class PacketIn(
    val from: Long, val to: Long, val channel: Int, val id: Long, val data: DataIn?,
    val rxTime: Long, val snr: Float?, val hopLimit: Int, val hopStart: Int, val viaMqtt: Boolean, val pki: Boolean,
) {
    /** Relays used. Old firmware doesn't send hop_start, and then nobody knows. */
    val hops: Int? get() = if (hopStart == 0 || hopStart < hopLimit) null else hopStart - hopLimit
}

internal class NodeIn(
    val num: Long, val userRaw: ByteArray?, val longName: String, val shortName: String, val hasKey: Boolean,
    val lastHeard: Long, val hops: Int?, val battery: Int?, val fix: Fix?,
)

internal sealed interface FromRadio {
    class MyInfo(val node: Long) : FromRadio
    class Node(val node: NodeIn) : FromRadio
    class Config(val part: Int, val raw: ByteArray) : FromRadio
    class Channel(val channel: ChannelInfo) : FromRadio
    class Metadata(val firmware: String) : FromRadio
    class Queue(val res: Int, val packetId: Long) : FromRadio
    class Complete(val nonce: Long) : FromRadio
    class Notification(val text: String) : FromRadio
    class Packet(val packet: PacketIn) : FromRadio
    /** Anything this app doesn't use, and anything it can't read. */
    data object Other : FromRadio
}

/** Meshtastic's messages, written and read by field number. */
internal object Wire {
    const val MAX_PAYLOAD = 233

    // To the radio

    fun toRadio(packet: ByteArray) = proto { bytes(1, packet) }
    fun wantConfig(nonce: Long) = proto { int(3, nonce) }
    fun heartbeat(nonce: Long) = proto { message(7) { int(1, nonce) } }

    fun meshPacket(id: Long, to: Long, port: Int, payload: ByteArray, hopLimit: Int = 0, wantAck: Boolean = false,
        wantResponse: Boolean = false, priority: Int = 0, replyId: Long = 0, emoji: Boolean = false) = proto {
        fixed(2, to)
        message(4) {
            int(1, port)
            bytes(2, payload)
            bool(3, wantResponse)
            fixed(7, replyId)
            fixed(8, if (emoji) 1 else 0)
        }
        fixed(6, id)
        int(9, hopLimit)
        bool(10, wantAck)
        int(11, priority)
    }

    fun setTime(epochSeconds: Long) = proto { fixed(43, epochSeconds) }
    fun getChannel(index: Int) = proto { int(1, index + 1) }
    fun getOwner() = proto { bool(3, true) }
    /** The request enum counts from 0 where Config's fields count from 1. */
    fun getConfig(part: Int) = proto { int(5, part - 1, always = true) }
    fun setOwner(user: ByteArray) = proto { bytes(32, user, always = true) }
    fun setChannel(channel: ChannelInfo) = proto { bytes(33, channel(channel), always = true) }
    fun setConfig(part: Int, raw: ByteArray) = proto { message(34) { bytes(part, raw, always = true) } }

    fun channel(c: ChannelInfo) = proto {
        int(1, c.index)
        bytes(2, channelSettings(c), always = true)
        int(3, c.role)
    }

    /** Starts from the original bytes when there are any, and touches only what differs. */
    fun channelSettings(c: ChannelInfo): ByteArray {
        var raw = c.settingsRaw ?: ByteArray(0)
        val now = ProtoIn(raw)
        if (!now.bytes(2).contentEquals(c.psk)) raw = patch(raw, 2) { bytes(2, c.psk) }
        if (now.string(3) != c.name) raw = patch(raw, 3) { string(3, c.name) }
        val precision = c.positionPrecision
        if (precision != null && now.message(7)?.int(1) != precision)
            raw = patch(raw, 7, 1) { int(1, precision) }
        return raw
    }

    /** Compares two ChannelSettings by meaning: field order and written-out defaults don't matter. */
    fun sameButPrecision(a: ByteArray, b: ByteArray): Boolean {
        fun flat(raw: ByteArray, under: Int = 0): Map<Int, List<Any>> = buildMap {
            for (f in ProtoIn(raw).fields) when {
                under == 0 && f.number == 7 -> putAll(flat(f.bytes, 1_000_000))
                under != 0 && f.number == 1 -> Unit
                f.value != 0L || f.bytes.isNotEmpty() -> put(under + f.number, listOf(f.type, f.value, f.bytes.toList()))
                else -> remove(under + f.number)
            }
        }
        return try { flat(a) == flat(b) } catch (e: BadProto) { false }
    }

    fun loraPatched(raw: ByteArray, region: Int): ByteArray =
        patch(patch(raw, 7) { int(7, region) }, 9) { bool(9, true) }

    fun loraPatched(raw: ByteArray, l: LoraInfo): ByteArray {
        var out = patch(raw, 1) { bool(1, l.usePreset) }
        out = patch(out, 2) { int(2, l.preset) }
        if (l.region != 0) out = patch(out, 7) { int(7, l.region) }
        out = patch(out, 9) { bool(9, true) }
        out = patch(out, 11) { int(11, l.channelNum) }
        // A fixed frequency overrides the slot, which would leave this radio alone on it.
        return patch(out, 14) {}
    }

    fun displayPatched(raw: ByteArray, seconds: Int) = patch(raw, 1) { int(1, seconds) }

    fun userPatched(raw: ByteArray, long: String, short: String) =
        patch(patch(raw, 2) { string(2, long) }, 3) { string(3, short) }

    // From the radio

    fun fromRadio(b: ByteArray): FromRadio = try {
        read(ProtoIn(b))
    } catch (e: BadProto) {
        FromRadio.Other
    }

    private fun read(m: ProtoIn): FromRadio {
        val field = m.fields.lastOrNull { it.number != 1 } ?: return FromRadio.Other
        return when (field.number) {
            2 -> FromRadio.Packet(packet(ProtoIn(field.bytes)))
            3 -> FromRadio.MyInfo(ProtoIn(field.bytes).uint(1))
            4 -> FromRadio.Node(node(ProtoIn(field.bytes)))
            5 -> ProtoIn(field.bytes).fields.lastOrNull()?.let { FromRadio.Config(it.number, it.bytes) } ?: FromRadio.Other
            7 -> FromRadio.Complete(m.uint(7))
            10 -> FromRadio.Channel(readChannel(ProtoIn(field.bytes)))
            11 -> ProtoIn(field.bytes).let { FromRadio.Queue(it.int(1), it.uint(4)) }
            13 -> FromRadio.Metadata(ProtoIn(field.bytes).string(1))
            16 -> FromRadio.Notification(ProtoIn(field.bytes).string(4))
            else -> FromRadio.Other
        }
    }

    private fun packet(m: ProtoIn) = PacketIn(
        from = m.fixed(1), to = m.fixed(2), channel = m.int(3), id = m.fixed(6),
        data = m.message(4)?.let {
            DataIn(it.int(1), it.bytes(2), it.bool(3), it.fixed(6), it.fixed(7), it.fixed(8) != 0L)
        },
        rxTime = m.fixed(7), snr = m.floatOrNull(8), hopLimit = m.int(9), hopStart = m.int(15),
        viaMqtt = m.bool(14), pki = m.bool(17),
    )

    private fun node(m: ProtoIn): NodeIn {
        val user = m.message(2)
        val lastHeard = m.fixed(5)
        return NodeIn(
            num = m.uint(1), userRaw = user?.raw, longName = user?.string(2).orEmpty(), shortName = user?.string(3).orEmpty(),
            hasKey = user != null && user.bytes(8).isNotEmpty(), lastHeard = lastHeard,
            hops = if (m.has(9)) m.int(9) else null,
            battery = m.message(6)?.let { if (it.has(1)) it.int(1) else null },
            fix = m.bytesOrNull(3)?.let { Codec.readPosition(it) }?.let { if (it.timeMs == 0L) it.copy(timeMs = lastHeard * 1000) else it },
        )
    }

    fun readChannel(m: ProtoIn): ChannelInfo = readSettings(m.int(1), m.int(3), m.bytes(2))

    fun readSettings(index: Int, role: Int, raw: ByteArray): ChannelInfo {
        val s = ProtoIn(raw)
        return ChannelInfo(index, role, s.string(3), s.bytes(2), s.message(7)?.int(1), raw)
    }

    fun readLora(raw: ByteArray): LoraInfo {
        val m = ProtoIn(raw)
        // A frequency set by hand (field 14) beats the preset, and LoraInfo can't carry it. It counts as custom, so it's never overwritten.
        val byHand = (m.floatOrNull(14) ?: 0f) != 0f
        return LoraInfo(m.bool(1) && !byHand, m.int(2), m.int(7), m.int(8), m.int(11))
    }

    /** 0 is success. An empty payload means that too. */
    fun routingError(payload: ByteArray): Int = try {
        ProtoIn(payload).int(3)
    } catch (e: BadProto) {
        Err.NONE
    }

    /** What went wrong, for a person. */
    fun reason(error: Int, broadcast: Boolean): String = when (error) {
        1, 2, 3 -> if (broadcast) "The radio couldn't send this." else "Couldn't reach their radio."
        4 -> "This radio's transmitter isn't working."
        Err.MAX_RETRANSMIT -> if (broadcast) "No other radio was heard repeating this." else "No reply from their radio."
        6 -> "Their radio isn't on this group's channel."
        Err.TOO_LARGE -> "This is too long for the radio to send."
        8 -> "Their radio got this but had no answer."
        9 -> "The legal limit on airtime was reached. Try again later."
        32, 33 -> "The radio refused this."
        34 -> "Encryption failed. Their key may have changed."
        35 -> "Their radio doesn't have your key yet. Try again in a minute."
        Err.RATE_LIMIT -> "The radio is still busy with earlier messages. Try again in a moment."
        39 -> "Your radio doesn't have their key yet. It arrives when their radio is next heard."
        else -> "The radio refused this (code $error)."
    }

    /** Codes 32 to 34 in a queue status come from the transmitter, not from the mesh. */
    fun queueReason(res: Int, broadcast: Boolean): String = when (res) {
        Err.QUEUE_FULL -> "The radio is too busy to send right now."
        Err.NO_INTERFACE -> "This radio's transmitter isn't working."
        Err.TX_OFF -> "This radio's transmitter is turned off."
        else -> reason(res, broadcast)
    }

    /** Cuts at a character boundary, because the firmware cuts at a byte. */
    fun fit(text: String, maxBytes: Int): String {
        val out = StringBuilder()
        var used = 0
        var i = 0
        while (i < text.length) {
            val c = text.codePointAt(i)
            val s = String(Character.toChars(c))
            used += s.encodeToByteArray().size
            if (used > maxBytes) break
            out.append(s)
            i += s.length
        }
        return out.toString()
    }
}

data class WaypointInfo(val id: Long, val name: String, val icon: Int, val point: GeoPoint?, val expireMs: Long?)

/** [lora] is null when the link only adds a channel. */
data class Invite(val crewName: String?, val psk: ByteArray, val channelName: String, val lora: LoraInfo?) {
    override fun equals(other: Any?) = other is Invite && crewName == other.crewName && psk.contentEquals(other.psk) && channelName == other.channelName && lora == other.lora
    override fun hashCode() = psk.contentHashCode()
}

/** Packet contents and invites. Reading never throws: anything unusable is null. */
object Codec {
    /** Position precision: coordinates as they are. */
    const val EXACT = 32
    /** Position precision: the radio removes the coordinates from anything it sends. */
    const val HIDDEN = 0
    private const val SOURCE_EXTERNAL = 3

    fun position(fix: Fix): ByteArray = proto {
        fixed(1, degrees(fix.point.lat), always = true)
        fixed(2, degrees(fix.point.lon), always = true)
        fix.altitudeM?.let { int(3, it) }
        fixed(4, fix.timeMs / 1000)
        int(5, SOURCE_EXTERNAL)
        fix.accuracyM?.let { int(14, (it * 1000).roundToInt()) }
    }

    /** [Fix.timeMs] is 0 when the sender gave no time. */
    fun readPosition(b: ByteArray): Fix? = reading {
        val m = ProtoIn(b)
        val point = point(m, 1, 2) ?: return@reading null
        val time = m.fixed(7).takeIf { it != 0L } ?: m.fixed(4)
        val gps = m.uint(14).takeIf { it > 0 }?.let { it / 1000f }
        // A channel can round positions to a grid. The point is then only as good as half a grid cell.
        val bits = m.int(23)
        val grid = if (bits in 1 until EXACT) (1L shl (EXACT - bits)) * 1e-7f * 111_320f / 2 else null
        val accuracy = if (gps != null && grid != null) max(gps, grid) else gps ?: grid
        Fix(point, time * 1000, accuracy, if (m.has(3)) m.int(3) else null)
    }

    /** An [expireMs] in the past deletes the place everywhere. */
    fun waypoint(id: Long, name: String, icon: Int, point: GeoPoint, expireMs: Long?): ByteArray = proto {
        int(1, id)
        fixed(2, degrees(point.lat), always = true)
        fixed(3, degrees(point.lon), always = true)
        // 0 would mean it never expires.
        if (expireMs != null) int(4, (expireMs / 1000).coerceIn(1, NEVER))
        string(6, Wire.fit(name, 29))
        fixed(8, icon.toLong())
    }

    fun readWaypoint(b: ByteArray): WaypointInfo? = reading {
        val m = ProtoIn(b)
        if (m.uint(1) == 0L) return@reading null
        val expire = m.uint(4).takeIf { it != 0L && it < NEVER }
        WaypointInfo(m.uint(1), m.string(6), m.fixed(8).toInt(), point(m, 2, 3), expire?.let { it * 1000 })
    }

    fun readUserName(b: ByteArray): Pair<String, String>? = reading {
        val m = ProtoIn(b)
        if (m.has(2) || m.has(3)) m.string(2) to m.string(3) else null
    }

    /** 101 means it's plugged in. */
    fun readBattery(b: ByteArray): Int? = reading {
        ProtoIn(b).message(2)?.let { if (it.has(1)) it.int(1) else null }
    }

    internal fun userHasKey(b: ByteArray): Boolean = reading { ProtoIn(b).bytes(8).isNotEmpty() } ?: false

    /** A blank name keeps the radio on the frequency other people's nodes use, so they relay for the crew. */
    fun crewChannel(psk: ByteArray, channelName: String = "", precision: Int = EXACT): ChannelInfo =
        ChannelInfo(0, Role.PRIMARY, Wire.fit(channelName, 11), psk, precision)

    fun invite(crewName: String, psk: ByteArray, lora: LoraInfo?): String {
        val set = proto {
            bytes(1, Wire.channelSettings(crewChannel(psk)), always = true)
            // The importing app replaces all its radio settings with these, so incomplete ones are left out.
            if (lora != null && lora.usePreset && lora.region != 0) message(2) {
                bool(1, true)
                int(2, lora.preset)
                int(7, lora.region)
                int(8, lora.hopLimit.takeIf { it in 1..7 } ?: DEFAULT_HOPS)
                bool(9, true)
                int(11, lora.channelNum)
            }
        }
        val crew = if (crewName.isBlank()) "" else "?crew=" + URLEncoder.encode(crewName.trim(), "UTF-8").replace("+", "%20")
        return "https://meshtastic.org/e/$crew#" + Base64.getUrlEncoder().withoutPadding().encodeToString(set)
    }

    private val LINK = Regex("""(?i)https?://(?:www\.)?meshtastic\.org/(?:[a-z]+/)*e/?(?:\?([^#\s]*))?#([a-z0-9_+/=\-]+)(?:\?(\S*))?""")

    /** Also finds a link inside a longer message. */
    fun readInvite(text: String): Invite? = reading {
        val (query, payload, tail) = LINK.find(text)?.destructured ?: return@reading null
        val set = ProtoIn(Base64.getUrlDecoder().decode(payload.trimEnd('=').replace('+', '-').replace('/', '_')))
        val first = set.fields.firstOrNull { it.number == 1 } ?: return@reading null
        val channel = Wire.readSettings(0, Role.PRIMARY, first.bytes)
        // Shorter keys are the public ones, or none at all.
        if (channel.psk.size != 16 && channel.psk.size != 32) return@reading null
        val adding = listOf(tail, query).any { q -> q.split('&').any { it.lowercase() == "add=true" || it.lowercase() == "add=1" } }
        val crew = query.split('&').firstOrNull { it.startsWith("crew=") }?.substringAfter('=')
            ?.let { reading { URLDecoder.decode(it, "UTF-8").trim() } }?.takeIf { it.isNotEmpty() }
        Invite(crew, channel.psk, channel.name, if (adding) null else set.message(2)?.let { Wire.readLora(it.raw) })
    }

    const val DEFAULT_HOPS = 3
    private const val NEVER = 0x7FFFFFFFL

    private fun degrees(d: Double) = (d * 1e7).roundToLong()

    private fun point(m: ProtoIn, lat: Int, lon: Int): GeoPoint? {
        val la = m.sfixedOrNull(lat) ?: return null
        val lo = m.sfixedOrNull(lon) ?: return null
        // 0,0 is what radios without a fix send.
        if (la == 0 && lo == 0) return null
        return GeoPoint(la / 1e7, lo / 1e7).takeIf { abs(it.lat) <= 90 && abs(it.lon) <= 180 }
    }

    private inline fun <T> reading(read: () -> T?): T? = try {
        read()
    } catch (e: BadProto) {
        null
    } catch (e: IllegalArgumentException) {
        null
    }
}
