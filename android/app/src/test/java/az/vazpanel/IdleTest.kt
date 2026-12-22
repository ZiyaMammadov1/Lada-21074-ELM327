package az.vazpanel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IdleTest {
    private fun s(i: Int, rpm: Double, spd: Double = 0.0, thr: Double = 12.0, tmp: Double = 90.0) =
        Sample(i * 2000L, mapOf("rpm" to rpm, "spd" to spd, "thr" to thr, "tmp" to tmp))

    private fun trip(x: List<Sample>) = tripIdle(TripLog(x, emptyList()), 0)

    @Test fun measuresWobbleOfWarmStandingEngine() {
        val t = trip((0..28).map { s(it, if (it % 2 == 0) 750.0 else 950.0) })
        assertEquals(850.0, t.mean!!, 1.0)
        assertEquals(100.0, t.dev!!, 1.0)
    }

    @Test fun ignoresColdMovingRevvingAndShortStops() {
        assertNull(trip((0..29).map { s(it, 1400.0, tmp = 50.0) }).mean)
        assertNull(trip((0..29).map { s(it, 2500.0, spd = 50.0) }).mean)
        assertNull(trip((0..8).map { s(it, 850.0) }).mean)
        // qaz basilan anlar dayanmani bolur ve hesaba qatilmir
        val t = trip((0..14).map { s(it, 850.0) } + (15..18).map { s(it, 3000.0, thr = 40.0) } + (19..34).map { s(it, 850.0) })
        assertEquals(850.0, t.mean!!, 1e-9)
        assertEquals(0.0, t.dev!!, 1e-9)
    }

    private fun h(mean: Double, dev: Double, n: Int = 3, lean: Boolean = false) =
        IdleHistory(List(n) { IdleTrip(it.toLong(), mean, dev) }, lean).verdict

    @Test fun verdicts() {
        assertEquals(-1, h(850.0, 300.0, n = 2).level)
        assertEquals(0, h(850.0, 70.0).level)
        assertEquals(1, h(850.0, 100.0).level)
        assertEquals(2, h(850.0, 160.0).level)
        assertEquals("Boş gediş yüksəkdir", h(1100.0, 20.0).title)
        assertEquals("Boş gediş aşağıdır", h(650.0, 20.0).title)
        assertTrue(h(850.0, 100.0, lean = true).advice.first().contains("hava sızmasını"))
    }
}
