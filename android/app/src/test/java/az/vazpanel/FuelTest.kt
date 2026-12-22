package az.vazpanel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FuelTest {
    private fun trip(f: (Trip) -> Unit = {}) = Trip("x").apply {
        start = 1000.0; end = 1000.0 + 1.2e6; km = 10.0; dataMs = 1.2e6; liters = 1.0; f(this)
    }

    @Test fun groupsAndExclusions() {
        assertEquals(FuelGroup.MIXED, fuelTrip(trip())!!.group)                                  // 30 km/s
        assertEquals(FuelGroup.CITY, fuelTrip(trip { it.km = 6.0 })!!.group)
        assertEquals(FuelGroup.ROAD, fuelTrip(trip { it.km = 30.0 })!!.group)
        assertNull(fuelTrip(trip { it.km = 2.0 }))
        assertNull(fuelTrip(trip { it.lostMs = 6e5 }))
        assertNull(fuelTrip(trip { it.liters = 0.0 }))
        assertTrue(fuelTrip(trip { it.n["tmp0"] = 20.0 })!!.cold)
    }

    private fun stats(vararg l100: Double, idle: (Int) -> Double = { 0.1 }) = FuelGroupStats(FuelGroup.MIXED,
        l100.mapIndexed { i, x -> FuelTrip(i.toLong(), 10.0, x / 10, idle(i), false, FuelGroup.MIXED) })

    @Test fun needsFifteenTripsThenCompares() {
        val base = DoubleArray(10) { 10.0 }
        assertEquals(-1, stats(*base, 13.0, 13.0, 13.0, 13.0).level)
        assertEquals("Toplanır 14/15", stats(*base, 13.0, 13.0, 13.0, 13.0).short)
        assertEquals("Öyrənilir 3/10", stats(10.0, 10.0, 10.0).short)
        fun after(v: Double) = stats(*base, v, v, v, v, v)
        assertEquals(0, after(10.9).level)
        assertEquals(1, after(11.0).level)
        assertEquals("+14% artıb", after(11.4).short)
        assertEquals(2, after(12.0).level)
    }

    @Test fun explainsNaturalCauses() {
        val s = stats(*DoubleArray(15) { if (it < 10) 10.0 else 12.0 }) { if (it < 10) 0.1 else 0.4 }
        assertTrue(s.causes.single().startsWith("Boş dayanma"))
    }

    @Test fun summaryShowsWorstGroup() {
        fun t(i: Int, g: FuelGroup, x: Double) = FuelTrip(i.toLong(), 10.0, x / 10, 0.1, false, g)
        val h = FuelHistory((0..14).map { t(it, FuelGroup.CITY, if (it < 10) 10.0 else 12.5) } + (0..19).map { t(it, FuelGroup.ROAD, 7.0) })
        assertEquals(FuelGroup.CITY, h.main!!.group)
        assertNull(FuelHistory().main)
    }
}
