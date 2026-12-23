package fr.brytonfit

import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Plays the Rider One: checks each command byte and pauses until it gets "continue". */
class SyncSessionTest {
    private val rides = File("../fit").listFiles { f -> f.extension == "fit" }.orEmpty().sorted()
        .take(3).mapIndexed { i, f -> 1798042371 + i to f.readBytes() }.toMap()

    private class Phone : SyncSession.Io {
        val sent = ArrayDeque<ByteArray>()
        val saved = linkedMapOf<Int?, ByteArray>()
        val logs = mutableListOf<String>()
        var timer = false
        override fun send(command: ByteArray) = sent.addLast(command)
        override fun startTimer() { timer = true }
        override fun stopTimer() { timer = false }
        override fun isSaved(id: Int) = id in saved
        override fun save(id: Int?, ride: ByteArray): Boolean { saved[id] = ride; return true }
        val progress = mutableListOf<String>()
        override fun progress(current: Int, total: Int) { progress += "$current/$total" }
        override fun log(message: String) { logs += message }
    }

    private val phone = Phone()
    private val session = SyncSession(phone)
    private val requested = mutableListOf<Int>()

    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    private fun u16(v: Int) = byteArrayOf((v shr 8).toByte(), v.toByte())
    private fun u32(v: Int) = u16(v ushr 16) + u16(v)

    private fun packets(command: Int, data: ByteArray): List<ByteArray> {
        val chunks = data.toList().chunked(18) { it.toByteArray() }
        val header = u16(0) + u16(chunks.size) + byteArrayOf(chunks.last().size.toByte(), command.toByte(), 0, 1)
        return listOf(header) + chunks.mapIndexed { i, c -> u16(i + 1) + c } +
            listOf(u16(chunks.size + 1) + byteArrayOf(0) + u32(data.sumOf { it.toInt() and 0xFF }))
    }

    private fun list() = rides.keys.map { byteArrayOf(0x13) + u32(it) + ByteArray(31) }.reduce(ByteArray::plus)

    /** Answers requests until the phone stops asking. */
    private fun runDevice(refuse: Set<Int> = emptySet(), silent: Set<Int> = emptySet()) {
        while (true) {
            val request = phone.sent.removeFirstOrNull() ?: return
            val command = request[0].toInt()
            val head = request[1].toInt()
            assertEquals("request type", 0, head shr 5)
            val id = if (command == 12) request.drop(2).take(4).fold(0) { a, b -> (a shl 8) or (b.toInt() and 0xFF) } else 0
            if (command == 12) {
                requested += id
                assertEquals(7, request.size)
                assertEquals(1, request[6].toInt())
            }
            if (id in silent) { session.onTimeout(); continue }
            session.onCommand(byteArrayOf(command.toByte(), (0x20 or head).toByte(), if (id in refuse) 4 else 2))
            if (id in refuse) continue
            val action = "%02x".format(0x40 or head)
            assertEquals(if (command == 12) "0c${action}05000a" else "0b${action}03", hex(phone.sent.removeFirst()))
            packets(command, if (command == 12) rides.getValue(id) else list()).forEachIndexed { n, p ->
                val last = n == packets(command, if (command == 12) rides.getValue(id) else list()).lastIndex
                session.onData(p)
                if (command == 12 && !last && n % 10 == 9) assertEquals("0c${action}06", hex(phone.sent.removeFirst()))
                else if (!last) assertTrue("unexpected command after packet $n", phone.sent.isEmpty())
            }
        }
    }

    @Test fun commandBytesMatchBrytonActive() {
        assertEquals("0b0c", hex(Protocol.requestList(3)))
        assertEquals("0c106b2bf30301", hex(Protocol.requestFile(4, 1798042371)))
        assertEquals("0c5005000a", hex(Protocol.start(12, 4)))
        val s = Protocol.parseStatus(byteArrayOf(12, 48, 2))!! // captured on 2026-12-23
        assertEquals(listOf(12, 4, 2), listOf(s.command, s.seq, s.code))
    }

    @Test fun downloadsEveryRide() {
        assumeTrue(rides.size == 3)
        session.start()
        runDevice()
        assertEquals(rides.keys, phone.saved.keys)
        rides.forEach { (id, data) -> assertArrayEquals(data, phone.saved[id]) }
        assertFalse(session.busy)
        assertFalse(phone.timer)
    }

    @Test fun countsRidesAndClearsTheCounterAtTheEnd() {
        assumeTrue(rides.size == 3)
        session.start()
        runDevice()
        assertEquals(listOf("1/3", "2/3", "3/3", "0/0"), phone.progress)
    }

    @Test fun retryDoesNotExceedTheTotal() {
        assumeTrue(rides.size == 3)
        session.start()
        runDevice(refuse = setOf(rides.keys.first()))
        assertEquals(listOf("1/3", "1/3", "2/3", "3/3", "0/0"), phone.progress)
    }

    @Test fun skipsSavedRides() {
        assumeTrue(rides.size == 3)
        phone.saved[rides.keys.first()] = ByteArray(0)
        session.start()
        runDevice()
        assertEquals(rides.keys.drop(1), requested)
    }

    @Test fun refusedRideIsRetriedOnceThenSkipped() {
        assumeTrue(rides.size == 3)
        val bad = rides.keys.first()
        session.start()
        runDevice(refuse = setOf(bad))
        assertEquals(2, requested.count { it == bad })
        assertEquals(rides.keys - bad, phone.saved.keys)
        assertFalse(session.busy)
    }

    @Test fun stopsWhenTheDeviceNoLongerAnswers() {
        assumeTrue(rides.size == 3)
        session.start()
        runDevice(silent = rides.keys)
        assertEquals(3, requested.size)
        assertFalse(session.busy)
    }

    @Test fun givesWayToBrytonActiveButKeepsItsRides() {
        assumeTrue(rides.size == 3)
        session.start()
        phone.sent.clear()
        session.onCommand(byteArrayOf(6, 36, 2))
        assertFalse(session.busy)
        packets(12, rides.values.first()).forEach(session::onData)
        assertTrue(phone.sent.isEmpty())
        assertArrayEquals(rides.values.first(), phone.saved[null])
    }

    @Test fun linkLossStopsTheSessionAndItCanRestart() {
        assumeTrue(rides.size == 3)
        session.start()
        session.stop()
        assertFalse(session.busy)
        phone.sent.clear()
        session.start()
        runDevice()
        assertEquals(3, phone.saved.size)
    }
}
