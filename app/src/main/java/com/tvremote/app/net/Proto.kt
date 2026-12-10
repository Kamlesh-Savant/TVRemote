package com.tvremote.app.net

import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * Minimal protobuf wire-format writer/reader. The Android TV Remote protocol
 * only uses varints and length-delimited fields, so a full protobuf runtime
 * (and its code generator) is not needed. Keeps the APK tiny.
 */
class ProtoWriter {
    private val out = ByteArrayOutputStream()

    fun varint(field: Int, value: Long): ProtoWriter {
        tag(field, 0)
        writeVarint(value)
        return this
    }

    fun varint(field: Int, value: Int): ProtoWriter = varint(field, value.toLong())

    fun bytes(field: Int, value: ByteArray): ProtoWriter {
        tag(field, 2)
        writeVarint(value.size.toLong())
        out.write(value)
        return this
    }

    fun string(field: Int, value: String): ProtoWriter = bytes(field, value.toByteArray(Charsets.UTF_8))

    fun message(field: Int, block: ProtoWriter.() -> Unit): ProtoWriter =
        bytes(field, ProtoWriter().apply(block).toByteArray())

    fun toByteArray(): ByteArray = out.toByteArray()

    private fun tag(field: Int, wireType: Int) = writeVarint(((field shl 3) or wireType).toLong())

    private fun writeVarint(value: Long) {
        var v = value
        while (true) {
            if ((v and 0x7FL.inv()) == 0L) {
                out.write(v.toInt())
                return
            }
            out.write(((v and 0x7F) or 0x80).toInt())
            v = v ushr 7
        }
    }
}

/** A parsed protobuf message: field number -> last value seen (Long or ByteArray). */
class ProtoMessage(data: ByteArray) {
    private val fields = HashMap<Int, Any>()

    init {
        var pos = 0
        fun readVarint(): Long {
            var result = 0L
            var shift = 0
            while (true) {
                if (pos >= data.size) throw IOException("Truncated varint")
                val b = data[pos++].toInt() and 0xFF
                result = result or ((b and 0x7F).toLong() shl shift)
                if ((b and 0x80) == 0) return result
                shift += 7
                if (shift > 63) throw IOException("Varint too long")
            }
        }
        while (pos < data.size) {
            val key = readVarint()
            val field = (key ushr 3).toInt()
            when ((key and 7).toInt()) {
                0 -> fields[field] = readVarint()
                1 -> pos += 8
                2 -> {
                    val len = readVarint().toInt()
                    if (len < 0 || pos + len > data.size) throw IOException("Bad length")
                    fields[field] = data.copyOfRange(pos, pos + len)
                    pos += len
                }
                5 -> pos += 4
                else -> throw IOException("Unsupported wire type")
            }
        }
    }

    fun has(field: Int): Boolean = fields.containsKey(field)
    fun long(field: Int): Long = fields[field] as? Long ?: 0L
    fun int(field: Int): Int = long(field).toInt()
    fun bool(field: Int): Boolean = long(field) != 0L
    fun bytes(field: Int): ByteArray? = fields[field] as? ByteArray
    fun string(field: Int): String = bytes(field)?.toString(Charsets.UTF_8) ?: ""
    fun message(field: Int): ProtoMessage? = bytes(field)?.let { ProtoMessage(it) }
}

/** Messages on the wire are prefixed with their length as a varint. */
object Framing {
    private const val MAX_SIZE = 1 shl 20

    fun write(out: OutputStream, body: ByteArray) {
        val frame = ByteArrayOutputStream(body.size + 5)
        var len = body.size
        while (len >= 0x80) {
            frame.write((len and 0x7F) or 0x80)
            len = len ushr 7
        }
        frame.write(len)
        frame.write(body)
        out.write(frame.toByteArray()) // one write -> one TLS record
        out.flush()
    }

    /** Returns null on clean end of stream. */
    fun read(input: InputStream): ByteArray? {
        var len = 0
        var shift = 0
        while (true) {
            val b = input.read()
            if (b < 0) {
                if (shift == 0) return null
                throw EOFException()
            }
            len = len or ((b and 0x7F) shl shift)
            if ((b and 0x80) == 0) break
            shift += 7
            if (shift > 28) throw IOException("Bad frame length")
        }
        if (len > MAX_SIZE) throw IOException("Frame too large")
        val buf = ByteArray(len)
        var read = 0
        while (read < len) {
            val n = input.read(buf, read, len - read)
            if (n < 0) throw EOFException()
            read += n
        }
        return buf
    }
}
