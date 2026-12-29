package com.maildock.android.transfer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QrChunkCollectorTest {

    @Test
    fun singleChunkCompletesImmediately() {
        val collector = QrChunkCollector()
        val raw = "MD1:1/1:a1b2:eyJ2IjoxfQ"
        val res = collector.accept(raw)

        assertTrue(res is QrAcceptResult.Accepted)
        val progress = collector.progress
        assertTrue(progress.isComplete)
        assertEquals("a1b2", progress.transferId)
        assertEquals(1, progress.scannedCount)
        assertEquals(1, progress.totalCount)
        assertEquals(listOf(raw), progress.chunks)
    }

    @Test
    fun multiChunkOutOfOrderAssemblesInIndexOrder() {
        val collector = QrChunkCollector()
        val c1 = "MD1:1/3:0f9a:partOne"
        val c2 = "MD1:2/3:0f9a:partTwo"
        val c3 = "MD1:3/3:0f9a:partThree"

        assertTrue(collector.accept(c3) is QrAcceptResult.Accepted)
        assertFalse(collector.progress.isComplete)
        assertEquals(1, collector.progress.scannedCount)
        assertEquals(setOf(3), collector.progress.scannedIndices)

        assertTrue(collector.accept(c1) is QrAcceptResult.Accepted)
        assertFalse(collector.progress.isComplete)
        assertEquals(2, collector.progress.scannedCount)
        assertEquals(setOf(1, 3), collector.progress.scannedIndices)

        // Duplicate scan is ignored cleanly
        val dup = collector.accept(c3)
        assertTrue(dup is QrAcceptResult.Duplicate)
        assertEquals(2, collector.progress.scannedCount)

        // Final chunk completes and orders chunks 1..3
        assertTrue(collector.accept(c2) is QrAcceptResult.Accepted)
        assertTrue(collector.progress.isComplete)
        assertEquals(listOf(c1, c2, c3), collector.progress.chunks)
    }

    @Test
    fun switchingTransferIdResetsPreviousProgress() {
        val collector = QrChunkCollector()
        collector.accept("MD1:1/4:aaaa:chunkA1")
        collector.accept("MD1:2/4:aaaa:chunkA2")
        assertEquals(2, collector.progress.scannedCount)

        val switched = collector.accept("MD1:2/2:bbbb:chunkB2")
        assertTrue(switched is QrAcceptResult.ResetAndAccepted)
        assertEquals("bbbb", collector.progress.transferId)
        assertEquals(1, collector.progress.scannedCount)
        assertEquals(2, collector.progress.totalCount)
        assertEquals(setOf(2), collector.progress.scannedIndices)
        assertFalse(collector.progress.isComplete)
    }

    @Test
    fun malformedPayloadsRejectedWithoutWipingInProgressSession() {
        val collector = QrChunkCollector()
        collector.accept("MD1:1/2:cafe:validPart")

        val invalidSamples = listOf(
            "",
            "https://example.com",
            "MD2:1/2:cafe:wrongPrefix",
            "MD1:0/2:cafe:zeroIndex",
            "MD1:3/2:cafe:indexGreaterThanTotal",
            "MD1:1/2:zz11:nonHexId",
            "MD1:1/2:caf:shortId",
            "MD1:1/2:cafe:",
            "MD1:1/2:cafe:part:extraColon",
            "MD1:a/2:cafe:nonNumericIndex",
        )

        for (sample in invalidSamples) {
            val res = collector.accept(sample)
            assertTrue("Expected Invalid for '$sample'", res is QrAcceptResult.Invalid)
        }

        // Session remained intact
        assertEquals("cafe", collector.progress.transferId)
        assertEquals(1, collector.progress.scannedCount)
        assertFalse(collector.progress.isComplete)

        collector.reset()
        assertNull(collector.progress.transferId)
        assertEquals(0, collector.progress.scannedCount)
    }

    @Test
    fun conflictingPayloadForSameIndexRejected() {
        val collector = QrChunkCollector()
        assertTrue(collector.accept("MD1:1/2:abcd:original") is QrAcceptResult.Accepted)
        assertTrue(collector.accept("MD1:1/2:abcd:tampered") is QrAcceptResult.Invalid)
        assertEquals(1, collector.progress.scannedCount)
    }
}
