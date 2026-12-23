package fr.brytonfit

/** Command channel messages of the Rider One, as sent by Bryton Active 3.0.113. */
object Protocol {
    const val GET_LIST = 11
    const val GET_FILE = 12

    /** The device pauses during a ride transfer until it gets "continue" after each group. */
    const val GROUP = 10

    private const val TYPE_STATUS = 1
    private const val STATUS_OK = 2
    private const val START = 3
    private const val START_FILE = 5
    private const val CONTINUE = 6
    private const val ENTRY_SIZE = 36

    class Status(val command: Int, val seq: Int, val code: Int) {
        val ok get() = code == STATUS_OK
    }

    fun requestList(seq: Int) = bytes(GET_LIST, seq shl 2)

    fun requestFile(seq: Int, id: Int) =
        bytes(GET_FILE, seq shl 2, id ushr 24, id ushr 16, id ushr 8, id, 1)

    /** Confirms an accepted request, which makes the device send its answer. */
    fun start(command: Int, seq: Int) =
        if (command == GET_FILE) bytes(command, action(seq), START_FILE, 0, GROUP) else bytes(command, action(seq), START)

    fun next(command: Int, seq: Int) = bytes(command, action(seq), CONTINUE)

    fun parseStatus(p: ByteArray): Status? {
        if (p.size < 3) return null
        val head = p[1].toInt() and 0xFF
        if (head shr 5 != TYPE_STATUS) return null
        return Status(p[0].toInt() and 0xFF, head shr 2 and 7, p[2].toInt() and 0xFF)
    }

    /** Ride identifiers in device order: most recent first. */
    fun rideIds(list: ByteArray): List<Int> = (0 until list.size / ENTRY_SIZE).map { i ->
        (1..4).fold(0) { id, k -> (id shl 8) or (list[i * ENTRY_SIZE + k].toInt() and 0xFF) }
    }

    private fun action(seq: Int) = 0x40 or (seq shl 2)
    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }
}
