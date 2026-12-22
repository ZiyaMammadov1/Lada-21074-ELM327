package az.vazpanel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ParkTest {
    private fun trip(f: (Trip) -> Unit = {}) = Trip("x").apply { lat1 = 40.4; lon1 = 49.8; end = 1_000_000.0; lastT = 990_000.0; f(this) }

    @Test fun onlyOwnRealTripsSetThePlace() {
        assertEquals(40.4, Park.of(trip(), 995_000)!!.lat, 0.0)
        assertNull(Park.of(trip { it.taxi = true }, 0))
        assertNull(Park.of(trip { it.demo = true }, 0))
        assertNull(Park.of(trip { it.lat1 = 0.0 }, 0))
        assertTrue(Park.of(trip(), 700_000)!!.weak)
    }

    @Test fun distanceAndSaving() {
        val p = Park(40.4, 49.8, 5, false).withNote("B2")
        assertEquals("Yanındasınız", p.from(40.4, 49.8))
        assertTrue(p.from(40.3969, 49.8).startsWith("≈340 m"))
        val r = Park.fromJson(p.toJson())
        assertEquals("B2", r.note); assertEquals(p.lat, r.lat, 0.0)
    }
}
