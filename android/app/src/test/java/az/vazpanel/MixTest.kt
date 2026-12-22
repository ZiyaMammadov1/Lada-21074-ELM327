package az.vazpanel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MixTest {
    private fun s(i: Int, rpm: Double, spd: Double, st: Double, tmp: Double = 90.0, cl: Double = 1.0) =
        Sample(i * 2000L, mapOf("rpm" to rpm, "spd" to spd, "st" to st, "lt" to 2.0, "tmp" to tmp, "cl" to cl))

    @Test fun onlyWarmClosedLoopSamplesCount() {
        val idle = (0..19).map { s(it, 850.0, 0.0, 9.0) }
        val load = (0..19).map { s(100 + it, 2800.0, 60.0, -1.0) }
        val bad = (0..19).map { s(200 + it, 850.0, 0.0, -30.0, tmp = 40.0) } + (0..19).map { s(300 + it, 2800.0, 60.0, 30.0, cl = 0.0) }
        val m = tripMix(TripLog(idle + load + bad, emptyList()), 0)
        assertEquals(11.0, m.idle!!, 1e-9)
        assertEquals(1.0, m.load!!, 1e-9)
        assertNull(tripMix(TripLog(idle.take(10), emptyList()), 0).idle)
    }

    private fun h(vararg x: Pair<Double, Double>) = MixHistory(x.mapIndexed { i, p -> MixTrip(i.toLong(), p.first, p.second) })

    @Test fun verdictPointsToTheCause() {
        assertEquals(-1, h(9.0 to 0.0, 9.0 to 0.0).verdict.level)
        assertEquals("Normal", h(1.0 to 2.0, 2.0 to 1.0, 0.0 to 0.0).verdict.title)
        assertEquals("Hava sızması ehtimalı", h(9.0 to 1.0, 10.0 to 2.0, 9.0 to 0.0).verdict.title)
        assertEquals("Benzin çatmır", h(1.0 to 9.0, 2.0 to 13.0, 0.0 to 12.5).verdict.title)
        assertEquals(2, h(1.0 to 9.0, 2.0 to 13.0, 0.0 to 12.5).verdict.level)
        assertEquals("Forsunka və ya hava sensoru", h(9.0 to 9.0, 9.0 to 9.0, 9.0 to 9.0).verdict.title)
        assertEquals("Qarışıq zəngindir", h(-9.0 to -9.0, -10.0 to -8.0, -9.0 to -9.0).verdict.title)
        assertEquals("Normal", h(0.0 to 0.0, 15.0 to 0.0, 1.0 to 0.0).verdict.title)   // tek sicrayis
    }
}
