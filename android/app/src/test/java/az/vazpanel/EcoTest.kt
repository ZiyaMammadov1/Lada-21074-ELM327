package az.vazpanel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EcoTest {
    private fun log(n: Int, spd: (Int) -> Double, lh: Double = 4.5, thr: (Int) -> Double = { 20.0 }, tmp: Double = 90.0) =
        TripLog((0 until n).map { Sample(it * 2000L, mapOf("spd" to spd(it), "lh" to lh, "thr" to thr(it), "tmp" to tmp)) } +
            Sample(n * 2000L + 60_000, mapOf("thr" to 12.0)), emptyList())

    @Test fun oscillatingSpeedStillCounts() {
        val b = tripEco(log(180, { listOf(62.0, 68.0, 59.0, 65.0)[it % 4] })).single()
        assertEquals(60, b.from)
        assertTrue("sec ${b.sec}", b.sec > 300)
        assertEquals(4.5 / 63.5 * 100, b.l100!!, 0.1)
    }

    @Test fun acceleratingColdAndGlidingAreSkipped() {
        assertTrue(tripEco(log(90, { 20.0 + it })).isEmpty())
        assertTrue(tripEco(log(90, { 60.0 }, tmp = 50.0)).isEmpty())
        assertTrue(tripEco(log(90, { 60.0 }, thr = { 12.0 })).isEmpty())
        // tek sensor sicrayisi parcani pozmur
        assertEquals(60, tripEco(log(90, { if (it == 40) 110.0 else 64.0 })).single().from)
    }

    @Test fun bestNeedsTwoRanges() {
        fun b(from: Int, l100: Double, sec: Double = 600.0) = EcoBin(from, 10.0, l100 / 10, sec)
        assertNull(EcoHistory(listOf(b(60, 7.4))).best)
        assertNull(EcoHistory(listOf(b(60, 7.4), b(90, 9.2, 100.0))).best)
        val h = EcoHistory(listOf(b(40, 8.8), b(60, 7.4), b(90, 9.2)))
        assertEquals(60, h.best!!.from); assertEquals(90, h.other!!.from)
        assertEquals(1.8, h.saving!!, 1e-9)
    }
}
