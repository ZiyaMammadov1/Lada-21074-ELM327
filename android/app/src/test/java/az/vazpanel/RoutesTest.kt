package az.vazpanel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class RoutesTest {
    private val home = Pt(40.40, 49.80); private val work = Pt(40.40, 49.90)

    /** bend: yolun ortasinin simala eyilmesi (derece). */
    private fun path(a: Pt, b: Pt, bend: Double) = (0..60).map { i ->
        val f = i / 60.0
        Pt(a.lat + (b.lat - a.lat) * f + bend * Math.sin(Math.PI * f), a.lon + (b.lon - a.lon) * f)
    }

    private fun at(day: Int, h: Int, m: Int) = Calendar.getInstance().apply { clear(); set(2026, Calendar.DECEMBER, day, h, m) }.timeInMillis
    private fun trip(id: String, start: Long, minutes: Int, bend: Double = 0.0, a: Pt = home, b: Pt = work) =
        RouteTrip(id, start, minutes * 60_000.0, 8.5, 0.8, 60_000.0, false, path(a, b, bend))

    @Test fun groupsByDirectionAndRoad() {
        val book = RouteBook(listOf(trip("1", at(7, 8, 0), 40), trip("2", at(8, 8, 0), 30, bend = 0.02),
            trip("3", at(9, 8, 0), 44, bend = 0.0005), trip("4", at(9, 18, 0), 35, a = work, b = home)),
            mapOf("p:40.4001,49.8001" to "Ev", "v:2" to "Dairəvi"))
        assertEquals(2, book.directions.size)
        val d = book.directions.first()
        assertEquals("Ev → Yer B", d.name)
        assertEquals(listOf("Yol 1" to 2, "Dairəvi" to 1), d.variants.map { it.name to it.trips.size })
        assertEquals(42 * 60_000.0, d.variants[0].dur, 1.0)
    }

    @Test fun adviceNeedsThreeTripsPerSlot() {
        val mondays = listOf(7, 14, 21)
        val list = mondays.map { trip("a$it", at(it, 7, 40), 28) } + mondays.map { trip("b$it", at(it, 8, 10), 42) }
        assertEquals(listOf("B.e.: 07:30 çıxışı 08:00 çıxışından 14 dəq tezdir"), slotAdvice(RouteBook(list).directions.single()))
        assertTrue(slotAdvice(RouteBook(list.drop(1)).directions.single()).isEmpty())
    }

    @Test fun calendarPeriods() {
        val now = at(23, 15, 0)                  // cersenbe
        assertEquals(at(23, 0, 0) to at(24, 0, 0), period(0, 0, now))
        assertEquals(at(14, 0, 0) to at(21, 0, 0), period(1, -1, now))
        assertEquals(at(1, 0, 0), period(2, 0, now).first)
    }

    @Test fun pathFromTripLog() {
        val t = Trip("x").apply { start = 0.0; end = 6e5; km = 4.0; gapKm = 4.0; liters = 0.4 }
        val s = path(home, work, 0.0).mapIndexed { i, p -> Sample(i * 1000L, mapOf("lat" to p.lat, "lon" to p.lon)) }
        val r = routeTrip(t, TripLog(s, emptyList()))!!
        assertEquals(0.8, r.liters, 1e-9); assertTrue(r.approx)
        assertNull(routeTrip(t, TripLog(emptyList(), emptyList())))
    }

    @Test fun autoTripStartsAndStops() {
        val a = AutoTrip()
        assertNull(a.feed(true, false, false, 0.0, 1000))
        assertTrue(a.feed(true, true, false, 0.0, 2000)!!.start)
        assertNull(a.feed(true, false, true, 2.0, 10_000))
        assertNull(a.feed(null, true, true, 2.0, 400_000))              // baglanti yoxdur, GPS terpenir
        assertNull(a.feed(false, false, true, 2.0, 600_000))
        assertEquals(400_000L, a.feed(null, false, true, 2.0, 700_000)!!.endAt)
        a.stoppedByUser()
        assertNull(a.feed(true, true, false, 0.0, 800_000))             // elle bitirilib
        a.feed(false, false, false, 0.0, 900_000)
        assertTrue(a.feed(true, true, false, 0.0, 910_000)!!.start)
    }
}
