package az.vazpanel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TaxiTest {
    private val t0 = 1_766_400_000_000L

    @Test fun taxiTripIsGpsOnlyAndStaysOutOfCarData() {
        val lines = ArrayList<String>()
        val r = TripRecorder(object : TripRecorder.Sink {
            override fun line(id: String, line: String) { lines += line }
            override fun summary(t: Trip) {}
        })
        r.startTaxi(t0)
        // 100 san gedis (20 m/san), sonra 60 san dayanma
        for (i in 0..160) {
            val at = t0 + i * 1000L
            val m = minOf(i, 100) * 20.0
            r.onFix(Fix(at, 40.0 + m / 111_195.0, 49.0, if (i <= 100) 20f else 0f, 0f, 5f), at)
            r.onSnap(Snap(ecu = Link.OK, spdAt = at, mafAt = at, values = mapOf("0D" to 80.0, "10" to 20.0)), at)
        }
        val t = r.finish(t0 + 160_000)!!
        assertEquals(2.0, t.totalKm, 0.03)
        assertEquals(0.0, t.km, 0.0); assertEquals(0.0, t.liters, 0.0); assertEquals(0.0, t.score, 0.0)
        assertEquals(60_000.0, t.idleMs, 2000.0)
        assertTrue(t.name.startsWith("Taksi · "))
        assertTrue(Trip.fromJson(t.toJson()).taxi)
        assertNull(fuelTrip(t))
        assertEquals(0.0, KmCounter().feed(Snap(), 0.0), 0.0)
        val rt = routeTrip(t, parseLog(lines.asSequence()))!!
        assertTrue(rt.taxi)
        assertNull(Variant("Yol 1", "v:1", listOf(rt)).liters)
    }
}
