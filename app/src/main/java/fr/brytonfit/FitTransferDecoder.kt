package fr.brytonfit

/** Result of one transfer seen on the Rider One data channel. */
sealed interface Transfer {
    class Complete(val command: Int, val data: ByteArray) : Transfer
    class Failed(val reason: String) : Transfer
}

/**
 * Rebuilds answers (ride list, rides...) from data channel notifications.
 *
 * Header: 0000, packet count (2), last packet size (1), command (1), ...
 * Data:   sequence 1..N (2), up to 18 bytes
 * Footer: N+1 (2), type (1), sum of all payload bytes (4)
 */
class FitTransferDecoder {
    private var parts: Array<ByteArray?> = emptyArray()
    private var lastSize = 0
    private var command = 0
    private var active = false

    fun onPacket(packet: ByteArray): Transfer? {
        if (packet.size < 3) return null
        val seq = u16(packet, 0)
        if (seq == 0) return onHeader(packet)
        if (!active) return null
        if (seq <= parts.size) {
            parts[seq - 1] = packet.copyOfRange(2, packet.size)
            return null
        }
        if (seq != parts.size + 1 || packet.size != 7) return null
        active = false
        return finish(sum = i32(packet, 3))
    }

    /** True for the data packets after which the device waits for "continue". */
    fun groupEnds(packet: ByteArray): Boolean {
        val seq = if (packet.size < 3) 0 else u16(packet, 0)
        return active && seq in 1..parts.size && seq % Protocol.GROUP == Protocol.GROUP - 1
    }

    /** Call when the link drops. */
    fun abort(): Transfer? {
        if (!active) return null
        active = false
        return Transfer.Failed("transfert interrompu, ${received()}/${parts.size} paquets")
    }

    private fun onHeader(packet: ByteArray): Transfer? {
        val interrupted = abort()
        if (packet.size < 6) return interrupted
        parts = arrayOfNulls(u16(packet, 2))
        lastSize = packet[4].toInt() and 0xFF
        command = packet[5].toInt() and 0xFF
        active = parts.isNotEmpty()
        return interrupted ?: if (active) null else Transfer.Complete(command, ByteArray(0))
    }

    private fun finish(sum: Int): Transfer {
        val missing = parts.size - received()
        if (missing > 0) return Transfer.Failed("$missing paquets manquants sur ${parts.size}")
        val sizesOk = parts.withIndex().all { (i, p) ->
            p!!.size == if (i == parts.lastIndex) lastSize else PAYLOAD
        }
        if (!sizesOk) return Transfer.Failed("taille de paquet inattendue")
        val data = ByteArray((parts.size - 1) * PAYLOAD + lastSize)
        parts.forEachIndexed { i, p -> p!!.copyInto(data, i * PAYLOAD) }
        if (data.sumOf { it.toInt() and 0xFF } != sum) return Transfer.Failed("somme de contrôle incorrecte")
        if (command == Protocol.GET_FILE && !FitFile.isValid(data)) return Transfer.Failed("CRC FIT incorrect")
        return Transfer.Complete(command, data)
    }

    private fun received() = parts.count { it != null }

    private companion object {
        const val PAYLOAD = 18
        fun u16(b: ByteArray, o: Int) = (b[o].toInt() and 0xFF shl 8) or (b[o + 1].toInt() and 0xFF)
        fun i32(b: ByteArray, o: Int) = (u16(b, o) shl 16) or u16(b, o + 2)
    }
}
