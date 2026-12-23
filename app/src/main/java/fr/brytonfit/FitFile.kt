package fr.brytonfit

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Minimal FIT support: integrity check and creation time. */
object FitFile {
    private const val FIT_EPOCH = 631065600L
    private const val FIELD_TIME_CREATED = 4
    private val NAME = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss")
    private val CRC_TABLE = intArrayOf(
        0x0000, 0xCC01, 0xD801, 0x1400, 0xF001, 0x3C00, 0x2800, 0xE401,
        0xA001, 0x6C00, 0x7800, 0xB401, 0x5000, 0x9C01, 0x8801, 0x4400,
    )

    fun isValid(d: ByteArray): Boolean =
        d.size > 14 &&
            String(d, 8, 4, Charsets.US_ASCII) == ".FIT" &&
            u8(d, 0) + u32(d, 4) + 2 == d.size.toLong() &&
            crc(d) == 0

    /** File name from the ride start in local time, or null if the file has no creation time. */
    fun fileName(d: ByteArray, zone: ZoneId = ZoneId.systemDefault()): String? =
        timeCreated(d)?.let { NAME.format(Instant.ofEpochSecond(it).atZone(zone)) + ".fit" }

    /** Reads time_created from the file_id message, which FIT requires to come first. */
    private fun timeCreated(d: ByteArray): Long? {
        val def = u8(d, 0)
        if (def + 6 > d.size || u8(d, def) and 0xC0 != 0x40) return null
        val littleEndian = u8(d, def + 2) == 0
        if (u8(d, def + 3) != 0 || u8(d, def + 4) != 0) return null // not file_id
        val fields = u8(d, def + 5)
        var value = def + 6 + fields * 3 + 1
        if (value > d.size) return null
        for (i in 0 until fields) {
            val field = def + 6 + i * 3
            val size = u8(d, field + 1)
            if (u8(d, field) == FIELD_TIME_CREATED && size == 4 && value + 4 <= d.size) {
                val raw = if (littleEndian) u32(d, value) else java.lang.Long.reverseBytes(u32(d, value)) ushr 32
                return raw + FIT_EPOCH
            }
            value += size
        }
        return null
    }

    private fun crc(d: ByteArray): Int {
        var c = 0
        for (b in d) {
            val v = b.toInt() and 0xFF
            c = (c shr 4) xor CRC_TABLE[c and 15] xor CRC_TABLE[v and 15]
            c = (c shr 4) xor CRC_TABLE[c and 15] xor CRC_TABLE[v shr 4]
        }
        return c
    }

    private fun u8(b: ByteArray, o: Int) = b[o].toInt() and 0xFF
    private fun u32(b: ByteArray, o: Int) =
        u8(b, o).toLong() or (u8(b, o + 1).toLong() shl 8) or (u8(b, o + 2).toLong() shl 16) or (u8(b, o + 3).toLong() shl 24)
}
