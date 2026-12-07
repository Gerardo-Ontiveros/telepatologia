package com.example.telepatologia.protocol

import java.nio.ByteBuffer

/** Frame binario: [tipo u8][id u32][timestamp ms u64][JPEG...], big endian. Ver PROTOCOL.md. */
class Frame(val type: Int, val id: Long, val timestamp: Long, val jpeg: ByteArray)

object FrameCodec {
    const val HEADER_BYTES = 13
    const val TYPE_LIVE = 1
    const val TYPE_SNAPSHOT = 2

    fun encode(type: Int, id: Long, timestamp: Long, jpeg: ByteArray, jpegLen: Int = jpeg.size): ByteArray {
        val buf = ByteBuffer.allocate(HEADER_BYTES + jpegLen) // big endian por defecto
        buf.put(type.toByte())
        buf.putInt(id.toInt())
        buf.putLong(timestamp)
        buf.put(jpeg, 0, jpegLen)
        return buf.array()
    }

    fun decode(bytes: ByteArray): Frame? {
        if (bytes.size <= HEADER_BYTES + 2) return null
        val buf = ByteBuffer.wrap(bytes)
        val type = buf.get().toInt()
        if (type != TYPE_LIVE && type != TYPE_SNAPSHOT) return null
        val id = buf.getInt().toLong() and 0xFFFFFFFFL
        val ts = buf.getLong()
        return Frame(type, id, ts, bytes.copyOfRange(HEADER_BYTES, bytes.size))
    }
}
