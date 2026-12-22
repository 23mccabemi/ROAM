package com.michael.roam.engine

import com.michael.roam.model.GeoPoint
import com.michael.roam.model.NodeNum
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale

/** ROAM's own messages on port 256. Layout in docs/ARCHITECTURE.md. */
sealed interface RoamPacket {
    data class Profile(val userId: Long, val color: Int, val phoneBattery: Int?, val name: String, val status: String) : RoamPacket
    data object AskLocation : RoamPacket
    data class SosSeen(val sosNode: NodeNum, val coming: Boolean) : RoamPacket
    /** "Everyone OK?" */
    data class AskOk(val id: Int) : RoamPacket
    data class Ok(val id: Int, val ok: Boolean) : RoamPacket

    /** Asking a phone to light up, and the answers. [session] ties them together. */
    data class Light(val session: Int, val what: Int) : RoamPacket {
        companion object {
            const val ASK = 1
            const val YES = 2
            const val NO = 3
            const val END = 4
        }
    }
    /** Broadcast over Bluetooth so I can find you up close, or stop. */
    data class Beacon(val on: Boolean) : RoamPacket

    fun encode(): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf('R'.code.toByte(), 'M'.code.toByte(), VERSION))
        when (this) {
            is Profile -> {
                val nameBytes = clipUtf8(name, MAX_NAME_BYTES).toByteArray()
                out.write(1)
                out.write(little(8).putLong(userId).array())
                out.write(color and 0xFF)
                out.write(phoneBattery?.coerceIn(0, 100) ?: UNKNOWN)
                out.write(nameBytes.size)
                out.write(nameBytes)
                out.write(clipUtf8(status, MAX_STATUS_BYTES).toByteArray())
            }
            AskLocation -> out.write(2)
            is SosSeen -> {
                out.write(3)
                out.write(little(4).putInt(sosNode.toInt()).array())
                out.write(if (coming) 1 else 0)
            }
            is Light -> {
                out.write(10)
                out.write(little(4).putInt(session).array())
                out.write(what)
            }
            is Beacon -> {
                out.write(11)
                out.write(if (on) 1 else 0)
            }
            is AskOk -> { out.write(4); out.write(little(2).putShort(id.toShort()).array()) }
            is Ok -> { out.write(5); out.write(little(2).putShort(id.toShort()).array()); out.write(if (ok) 1 else 0) }
        }
        return out.toByteArray()
    }

    companion object {
        const val MAX_NAME_BYTES = 24
        const val MAX_STATUS_BYTES = 60
        private const val VERSION: Byte = 1
        private const val UNKNOWN = 255

        /** Null for anything that isn't a complete ROAM packet: other apps use port 256 too. */
        fun decode(bytes: ByteArray): RoamPacket? {
            if (bytes.size < 4 || bytes[0] != 'R'.code.toByte() || bytes[1] != 'M'.code.toByte() || bytes[2] != VERSION) return null
            val body = ByteBuffer.wrap(bytes, 4, bytes.size - 4).order(ByteOrder.LITTLE_ENDIAN)
            return when (bytes[3].toInt()) {
                1 -> {
                    if (body.remaining() < 11) return null
                    val userId = body.long
                    val color = body.get().toInt() and 0xFF
                    val battery = body.get().toInt() and 0xFF
                    val nameLen = body.get().toInt() and 0xFF
                    if (nameLen > body.remaining()) return null
                    val name = ByteArray(nameLen).also { body.get(it) }
                    val status = ByteArray(body.remaining()).also { body.get(it) }
                    Profile(userId, color, battery.takeIf { it <= 100 }, cleanLine(String(name), MAX_NAME_BYTES), cleanLine(String(status), MAX_STATUS_BYTES))
                }
                2 -> AskLocation
                3 -> if (body.remaining() < 5) null else SosSeen(body.int.toLong() and 0xFFFFFFFFL, body.get().toInt() and 1 == 1)
                10 -> if (body.remaining() < 5) null else Light(body.int, body.get().toInt())
                11 -> if (body.remaining() < 1) null else Beacon(body.get().toInt() and 1 == 1)
                4 -> if (body.remaining() < 2) null else AskOk(body.short.toInt() and 0xFFFF)
                5 -> if (body.remaining() < 3) null else Ok(body.short.toInt() and 0xFFFF, body.get().toInt() and 1 == 1)
                else -> null
            }
        }

        private fun little(size: Int) = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)
    }
}

/** What an ALERT packet (port 11) says. Readable on any Meshtastic screen. */
sealed interface AlertText {
    /** [other] is the whole text when it wasn't written by ROAM. It still counts as an SOS. */
    data class Sos(val name: String?, val point: GeoPoint?, val other: String? = null, /** Which call this is a repeat of. */ val call: Long? = null) : AlertText
    data class Safe(val name: String) : AlertText

    companion object {
        // Makes nodes with a buzzer sound it.
        private const val BELL = "\u0007"
        private const val NO_LOCATION = "no location yet"
        private val withPoint = Regex("""^SOS (.*?) ?(-?\d{1,2}\.\d+),(-?\d{1,3}\.\d+)$""", RegexOption.DOT_MATCHES_ALL)

        private val withCall = Regex(""" #([0-9a-f]{3})$""")

        /** The same for every repeat of one call, and different for the next one. */
        fun callOf(startedMs: Long): Long = startedMs / 1000 and 0xFFF

        fun sos(name: String, point: GeoPoint?, call: Long): String {
            val where = point?.let { String.format(Locale.US, "%.6f,%.6f", it.lat, it.lon) } ?: NO_LOCATION
            return "SOS $name $where #${call.toString(16).padStart(3, '0')} $BELL"
        }

        fun safe(name: String) = "SAFE $name"

        fun parse(raw: String): AlertText {
            val whole = raw.replace(BELL, "").trim()
            val tag = withCall.find(whole)?.takeIf { whole.startsWith("SOS ") }
            val call = tag?.groupValues?.get(1)?.toLong(16)
            val text = if (tag == null) whole else whole.substring(0, tag.range.first)
            if (text == "SAFE" || text.startsWith("SAFE ")) return Safe(cleanLine(text.drop(5), RoamPacket.MAX_NAME_BYTES))
            withPoint.find(text)?.let { m ->
                val point = GeoPoint(m.groupValues[2].toDouble(), m.groupValues[3].toDouble())
                return Sos(nameOf(m.groupValues[1]), point.takeIf { it.isSane() }, call = call)
            }
            if (text.startsWith("SOS ") && text.endsWith(NO_LOCATION)) return Sos(nameOf(text.removePrefix("SOS ").removeSuffix(NO_LOCATION)), null, call = call)
            return Sos(null, null, clipUtf8(whole, MAX_TEXT_BYTES).ifBlank { null })
        }

        private fun nameOf(s: String) = cleanLine(s, RoamPacket.MAX_NAME_BYTES).ifEmpty { null }
    }
}

fun GeoPoint.isSane() = lat in -90.0..90.0 && lon in -180.0..180.0 && !(lat == 0.0 && lon == 0.0)

/** Cuts to [max] UTF-8 bytes without splitting a character. */
fun clipUtf8(text: String, max: Int): String {
    var bytes = 0
    var i = 0
    while (i < text.length) {
        val cp = text.codePointAt(i)
        bytes += when { cp < 0x80 -> 1; cp < 0x800 -> 2; cp < 0x10000 -> 3; else -> 4 }
        if (bytes > max) return text.substring(0, i)
        i += Character.charCount(cp)
    }
    return text
}

/** One line, no control characters: names and statuses come from other people's phones. */
fun cleanLine(text: String, maxBytes: Int): String =
    clipUtf8(text.map { if (it.isISOControl()) ' ' else it }.joinToString("").trim(), maxBytes).trim()

/** Breaks text into pieces that fit a packet, at a space where there is one. */
fun splitText(text: String, max: Int = MAX_TEXT_BYTES): List<String> {
    val out = mutableListOf<String>()
    var rest = text.trim()
    while (rest.isNotEmpty()) {
        var piece = clipUtf8(rest, max)
        if (piece.isEmpty()) break
        if (piece.length < rest.length && !rest[piece.length].isWhitespace()) {
            val space = piece.indexOfLast { it.isWhitespace() }
            if (space > piece.length / 2) piece = piece.substring(0, space)
        }
        out += piece.trim()
        rest = rest.substring(piece.length).trim()
    }
    return out
}
