package az.vazpanel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HealthTest {
    @Test fun alertNeedsThirtySecondsWithEngineRunning() {
        val m = VoltMonitor()
        for (i in 0..29) assertNull(m.feed(12.6, 900.0, i * 1000L))
        assertEquals(VoltAlert.LOW, m.feed(12.6, 900.0, 30_000))
        assertNull(m.feed(12.6, 900.0, 31_000))           // bir defe xeber verir
        assertNull(m.feed(14.1, 900.0, 32_000))
        assertEquals(VoltAlert.NONE, m.alert)
        for (i in 40..100) assertNull(m.feed(12.3, 0.0, i * 1000L))   // muherrik sonulu
        m.feed(15.4, 2000.0, 200_000)
        assertEquals(VoltAlert.HIGH, m.feed(15.4, 2000.0, 230_000))
    }

    @Test fun tripVoltIgnoresWarmupAndStoppedEngine() {
        fun s(sec: Int, v: Double, rpm: Double) = Sample(sec * 1000L, mapOf("vlt" to v, "rpm" to rpm))
        val log = TripLog((0..300 step 2).map { s(it, if (it < 120) 14.9 else 14.0, if (it > 280) 0.0 else 900.0) }, emptyList())
        assertEquals(14.0, tripVolt(log, 0)!!, 1e-9)
        assertNull(tripVolt(TripLog(log.samples.take(70), emptyList()), 0))
    }

    private fun history(vararg v: Double) = VoltHistory(v.mapIndexed { i, x -> VoltTrip(i.toLong(), x) })

    @Test fun baselineFromFirstTenAndDropFromLastThree() {
        assertNull(history(14.2, 14.2).baseline)
        val base = DoubleArray(10) { 14.2 }
        assertEquals(14.2, history(*base).baseline!!, 1e-9)
        assertTrue(!history(*base, 13.9, 13.9).dropped)
        assertTrue(history(*base, 13.9, 13.9, 13.9).dropped)
        assertTrue(!history(*base, 13.9, 14.2, 13.9).dropped)
    }

    @Test fun calibration() {
        assertEquals(-1.0, voltOffset(15.3, 14.3)!!, 1e-9)
        assertNull(voltOffset(15.3, 12.0)); assertNull(voltOffset(14.0, 142.0))
        assertEquals("14.3V", shiftVolt("15.3V", -1.0))
        assertNull(shiftVolt(null, 1.0))
    }
}
