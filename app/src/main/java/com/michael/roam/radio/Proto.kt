package com.michael.roam.radio

import java.io.ByteArrayOutputStream

/** The bytes aren't a protobuf message. */
class BadProto(message: String) : Exception(message)

private const val VARINT = 0
private const val FIXED64 = 1
private const val LENGTH = 2
private const val FIXED32 = 5

private const val U32 = 0xFFFFFFFFL

/** One field as it sits in the message: [start] until [end] covers its tag and value. */
class ProtoField(val number: Int, val type: Int, val value: Long, val bytes: ByteArray, val start: Int, val end: Int)

/** A parsed message. Fields nobody asks for are simply never looked at, so newer firmware can't break it. */
class ProtoIn(val raw: ByteArray) {
    val fields: List<ProtoField> = parse(raw)

    private fun last(number: Int, type: Int) = fields.lastOrNull { it.number == number && it.type == type }

    fun has(number: Int) = fields.any { it.number == number }
    /** int32, uint32, enum. Negative int32 values arrive as 64-bit varints, so this truncates on purpose. */
    fun int(number: Int): Int = (last(number, VARINT)?.value ?: 0).toInt()
    fun uint(number: Int): Long = (last(number, VARINT)?.value ?: 0) and U32
    fun bool(number: Int): Boolean = (last(number, VARINT)?.value ?: 0) != 0L
    fun fixed(number: Int): Long = last(number, FIXED32)?.value ?: 0
    fun sfixedOrNull(number: Int): Int? = last(number, FIXED32)?.value?.toInt()
    fun floatOrNull(number: Int): Float? = last(number, FIXED32)?.let { Float.fromBits(it.value.toInt()) }
    fun bytesOrNull(number: Int): ByteArray? = last(number, LENGTH)?.bytes
    fun bytes(number: Int): ByteArray = bytesOrNull(number) ?: ByteArray(0)
    fun string(number: Int): String = bytes(number).decodeToString()
    fun message(number: Int): ProtoIn? = bytesOrNull(number)?.let { ProtoIn(it) }

    private companion object {
        fun parse(b: ByteArray): List<ProtoField> {
            val out = ArrayList<ProtoField>()
            var i = 0

            fun varint(): Long {
                var result = 0L
                var shift = 0
                while (true) {
                    if (i >= b.size || shift > 63) throw BadProto("bad varint")
                    val x = b[i++].toInt()
                    result = result or ((x and 0x7F).toLong() shl shift)
                    if (x and 0x80 == 0) return result
                    shift += 7
                }
            }

            fun little(count: Int): Long {
                if (b.size - i < count) throw BadProto("cut short")
                var result = 0L
                repeat(count) { result = result or ((b[i++].toLong() and 0xFF) shl (8 * it)) }
                return result
            }

            while (i < b.size) {
                val start = i
                val tag = varint()
                val number = ((tag and U32) ushr 3).toInt()
                if (number == 0) throw BadProto("field number 0")
                val type = (tag and 7).toInt()
                var value = 0L
                var bytes = EMPTY
                when (type) {
                    VARINT -> value = varint()
                    FIXED64 -> value = little(8)
                    FIXED32 -> value = little(4)
                    LENGTH -> {
                        val size = varint()
                        if (size < 0 || size > b.size - i) throw BadProto("cut short")
                        bytes = b.copyOfRange(i, i + size.toInt())
                        i += size.toInt()
                    }
                    else -> throw BadProto("wire type $type")
                }
                out += ProtoField(number, type, value, bytes, start, i)
            }
            return out
        }

        val EMPTY = ByteArray(0)
    }
}

/** Writes fields in the order called. Defaults (0, false, empty) are left out unless [always] is set, as proto3 does. */
class ProtoOut {
    private val out = ByteArrayOutputStream()

    fun done(): ByteArray = out.toByteArray()

    private fun varint(v: Long) {
        var x = v
        while (x and 0x7FL.inv() != 0L) {
            out.write(((x and 0x7F) or 0x80).toInt())
            x = x ushr 7
        }
        out.write(x.toInt())
    }

    private fun tag(number: Int, type: Int) = varint((number.toLong() shl 3) or type.toLong())

    fun int(number: Int, v: Long, always: Boolean = false) {
        if (v == 0L && !always) return
        tag(number, VARINT); varint(v)
    }

    fun int(number: Int, v: Int, always: Boolean = false) = int(number, v.toLong(), always)

    fun bool(number: Int, v: Boolean, always: Boolean = false) = int(number, if (v) 1L else 0L, always)

    fun fixed(number: Int, v: Long, always: Boolean = false) {
        if (v == 0L && !always) return
        tag(number, FIXED32)
        repeat(4) { out.write((v shr (8 * it)).toInt() and 0xFF) }
    }

    fun bytes(number: Int, v: ByteArray, always: Boolean = false) {
        if (v.isEmpty() && !always) return
        tag(number, LENGTH); varint(v.size.toLong()); out.write(v, 0, v.size)
    }

    fun string(number: Int, v: String) = bytes(number, v.encodeToByteArray())

    /** Always written: an empty message still means "this one". */
    fun message(number: Int, build: ProtoOut.() -> Unit) = bytes(number, proto(build), always = true)
}

fun proto(build: ProtoOut.() -> Unit): ByteArray = ProtoOut().apply(build).done()

/**
 * Changes one field and copies everything else exactly as it was, including fields this app has never heard of.
 * [path] leads through nested messages to the field; [value] writes the new field, or nothing to remove it.
 */
fun patch(message: ByteArray, vararg path: Int, value: ProtoOut.() -> Unit): ByteArray {
    require(path.isNotEmpty())
    val number = path[0]
    val old = ProtoIn(message).fields.filter { it.number == number }
    val replacement = if (path.size == 1) proto(value) else {
        // A message that appears twice means both halves merged, so join them before changing anything.
        val inner = old.fold(ByteArray(0)) { all, f -> all + f.bytes }
        val changed = patch(inner, *path.copyOfRange(1, path.size), value = value)
        proto { bytes(number, changed, always = true) }
    }
    val out = ByteArrayOutputStream()
    var from = 0
    old.forEachIndexed { n, f ->
        out.write(message, from, f.start - from)
        if (n == 0) out.write(replacement, 0, replacement.size)
        from = f.end
    }
    out.write(message, from, message.size - from)
    if (old.isEmpty()) out.write(replacement, 0, replacement.size)
    return out.toByteArray()
}
