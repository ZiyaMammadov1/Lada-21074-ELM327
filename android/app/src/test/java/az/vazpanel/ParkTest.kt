package az.vazpanel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ParkTest {
    private fun trip(f: (Trip) -> Unit = {}) = Trip("x").apply { lat1 = 40.4; lon1 = 49.8; km = 2.0; end = 1_000_000.0; lastT = 990_000.0; done = true; f(this) }

    @Test fun onlyOwnRealTripsSetThePlace() {
        assertEquals(40.4, Park.of(trip())!!.lat, 0.0)
        assertNull(Park.of(trip { it.taxi = true }))
        assertNull(Park.of(trip { it.demo = true }))
        assertNull(Park.of(trip { it.lat1 = 0.0 }))
        assertNull(Park.of(trip { it.km = 0.1 }))
        assertTrue(Park.of(trip { it.lastT = 700_000.0 })!!.weak)
    }

    @Test fun drivingPointWinsOverLateFinish() {
        // surulmeyen yeni trip yeri deyismir
        assertNull(Park.of(trip { it.n["pv"] = 1.0 }))
        val p = Park.of(trip { it.n["pv"] = 1.0; it.n["pT"] = 500_000.0; it.n["pLat"] = 40.5; it.n["pLon"] = 49.9 })!!
        assertEquals(500_000L, p.at); assertEquals(40.5, p.lat, 0.0)
    }

    @Test fun deletedTripsPlaceIsForgotten() {
        val real = trip()
        val old = Park(1.0, 2.0, 9_000_000, false, "B2")
        assertEquals(1_000_000L, Park.latest(listOf(real), old)!!.at)
        assertEquals("", Park.latest(listOf(real), old)!!.note)
        assertEquals("B2", Park.latest(listOf(real), Park(40.4, 49.8, 1_000_000, false, "B2"))!!.note)
        assertNull(Park.latest(emptyList(), old))
    }

    @Test fun unmeasuredRoadIsEstimatedInTripFuel() {
        val t = Trip("x").apply { km = 5.3; gapKm = 26.1; liters = 0.79 }
        assertTrue(t.estimated)
        assertEquals(17, t.coverage)
        assertEquals(4.68, t.totalLiters, 0.02)
        assertEquals(0.79, Trip("y").apply { km = 5.3; liters = 0.79 }.totalLiters, 0.001)
    }

    @Test fun manualAndDeletedRecordsSurviveOldTrips() {
        val real = trip()                                   // 1_000_000-de bitib
        val manual = Park(1.0, 2.0, 2_000_000, false, manual = true)
        assertEquals(1.0, Park.latest(listOf(real), manual)!!.lat, 0.0)
        assertEquals(1.0, Park.latest(emptyList(), manual)!!.lat, 0.0)
        val cleared = Park(0.0, 0.0, 2_000_000, false, manual = true, cleared = true)
        assertTrue(Park.fromJson(Park.latest(listOf(real), cleared)!!.toJson()).cleared)
        // sonraki surus elle yazilani evez edir
        assertEquals(40.4, Park.latest(listOf(trip { it.end = 3_000_000.0 }), manual)!!.lat, 0.0)
    }

    @Test fun recorderNeedsSeveralFastFixes() {
        val rec = TripRecorder(object : TripRecorder.Sink {
            override fun line(id: String, line: String) {}
            override fun summary(t: Trip) {}
        })
        val t = rec.startTaxi(0)
        rec.onFix(Fix(1000, 40.4, 49.8, 8f, null, 5f), 1000)
        rec.onFix(Fix(2000, 40.4001, 49.8, 1f, null, 5f), 2000)
        assertNull(t.n["pT"])
        for (i in 3..5) rec.onFix(Fix(i * 1000L, 40.4 + i * 0.0001, 49.8, 8f, null, 5f), i * 1000L)
        assertEquals(5000.0, t.n["pT"]!!, 0.0)
        rec.onFix(Fix(9000, 40.401, 49.8, 1f, null, 5f), 9000)
        assertEquals(5000.0, t.n["pT"]!!, 0.0)
    }

    @Test fun distanceAndSaving() {
        val p = Park(40.4, 49.8, 5, false).withNote("B2")
        assertEquals("Yanındasınız", p.from(40.4, 49.8))
        assertTrue(p.from(40.3969, 49.8).startsWith("≈340 m"))
        val r = Park.fromJson(p.toJson())
        assertEquals("B2", r.note); assertEquals(p.lat, r.lat, 0.0)
    }
}
