package az.vazpanel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ThermoTest {
    private fun log(n: Int, spd: Double, tmp: (Int) -> Double) =
        TripLog((0 until n).map { Sample(it * 2000L, mapOf("tmp" to tmp(it), "spd" to spd)) }, emptyList())

    @Test fun warmUpTimeFromEngineStart() {
        val t = tripThermo(log(400, 0.0) { minOf(90.0, 30.0 + it * 0.25) }, 0, -120_000, 20.0)
        assertTrue(t.cold)
        assertEquals((220 * 2 + 120) / 60.0, t.minutes!!, 0.01)     // 85 C: 220-ci numune
        assertTrue(tripThermo(log(500, 0.0) { 60.0 }, 0, 0, 20.0).late)
        assertTrue(!tripThermo(log(100, 0.0) { 90.0 }, 0, null, null).cold)
    }

    @Test fun highwayDropNeedsTwoMinutes() {
        assertTrue(tripThermo(log(100, 80.0) { if (it < 20) 90.0 else 72.0 }, 0, null, null).dropped)
        assertTrue(!tripThermo(log(100, 80.0) { if (it in 20..50) 72.0 else 90.0 }, 0, null, null).dropped)
        assertTrue(!tripThermo(log(100, 20.0) { if (it < 20) 90.0 else 72.0 }, 0, null, null).dropped)
    }

    private fun cold(i: Int, min: Double) = ThermoTrip(i.toLong(), true, 15.0, min, false, false, false)

    @Test fun verdicts() {
        assertEquals(-1, ThermoHistory(List(7) { cold(it, 8.0) }).verdict.level)
        assertEquals("Normal", ThermoHistory(List(8) { cold(it, 8.0) }).verdict.title)
        assertEquals("Gec qızır", ThermoHistory(List(5) { cold(it, 8.0) } + List(3) { cold(10 + it, 12.0) }).verdict.title)
        val open = ThermoTrip(99, false, 80.0, null, false, true, true)
        assertEquals(2, ThermoHistory(List(8) { cold(it, 8.0) } + open).verdict.level)
        assertNull(ThermoHistory().baseline)
    }

    @Test fun fanAndEngineStart() {
        val f = FanMonitor()
        assertTrue(!f.feed(101.0, 95.0, 1000))
        assertTrue(!f.feed(101.0, 95.0, 60_000))
        assertTrue(f.feed(102.0, 95.0, 61_000))
        assertTrue(!f.feed(102.0, 95.0, 70_000))          // bir defe
        f.feed(96.0, 95.0, 80_000); assertTrue(!f.alert)
        val e = EngineStart()
        e.feed(true, 18.0, 1000); e.feed(null, null, 5000); e.feed(true, 30.0, 10_000)
        assertEquals(1000L, e.at); assertEquals(18.0, e.tmp, 0.0)
        e.feed(false, 40.0, 20_000); assertEquals(0L, e.at)
    }
}
