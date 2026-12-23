package fr.brytonfit

import java.io.File
import java.time.ZoneId
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Uses the real rides in /fit, which stay on this computer. */
class FitTransferDecoderTest {
    private val rides = File("../fit").listFiles { f -> f.extension == "fit" }.orEmpty().sorted()

    private fun packets(data: ByteArray): List<ByteArray> {
        val chunks = data.toList().chunked(18) { it.toByteArray() }
        fun u16(v: Int) = byteArrayOf((v shr 8).toByte(), v.toByte())
        val sum = data.sumOf { it.toInt() and 0xFF }
        val header = u16(0) + u16(chunks.size) + byteArrayOf(chunks.last().size.toByte(), 12, 0, 1)
        val footer = u16(chunks.size + 1) + byteArrayOf(0) + u16(sum ushr 16) + u16(sum)
        return listOf(header) + chunks.mapIndexed { i, c -> u16(i + 1) + c } + listOf(footer)
    }

    private fun decode(packets: List<ByteArray>) = FitTransferDecoder().let { d -> packets.mapNotNull(d::onPacket) }

    private fun ride(i: Int = 0): ByteArray {
        assumeTrue(rides.size > i)
        return rides[i].readBytes()
    }

    @Test fun everyRideIsRebuiltWithTheRightName() {
        assumeTrue(rides.isNotEmpty())
        for (f in rides) {
            val result = decode(packets(f.readBytes())).single()
            assertArrayEquals(f.name, f.readBytes(), (result as Transfer.Complete).data)
            assertEquals(f.name, FitFile.fileName(result.data, ZoneId.of("Europe/Paris")))
        }
    }

    @Test fun consecutiveRidesAreSeparated() {
        assertEquals(2, decode(packets(ride(0)) + packets(ride(1))).count { it is Transfer.Complete })
    }

    @Test fun missingPacketIsReported() {
        assertTrue(decode(packets(ride()).filterIndexed { i, _ -> i != 5 }).single() is Transfer.Failed)
    }

    @Test fun duplicateAndReorderedPacketsAreAccepted() {
        val p = packets(ride()).toMutableList()
        p.add(4, p[3])
        p[7] = p[8].also { p[8] = p[7] }
        assertTrue(decode(p).single() is Transfer.Complete)
    }

    @Test fun corruptedPacketIsRejected() {
        val p = packets(ride())
        p[20][6] = (p[20][6] + 1).toByte()
        assertTrue(decode(p).single() is Transfer.Failed)
    }

    @Test fun joiningMidTransferIsIgnoredThenRecovers() {
        val p = packets(ride())
        assertTrue(decode(p.drop(10) + p).single() is Transfer.Complete)
    }

    @Test fun interruptedTransferIsReportedOnce() {
        val d = FitTransferDecoder()
        packets(ride()).take(10).forEach { assertNull(d.onPacket(it)) }
        assertTrue(d.abort() is Transfer.Failed)
        assertNull(d.abort())
    }
}
