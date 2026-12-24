package az.vazpanel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ServiceTest {
    private val day = 86_400_000L

    private fun book() = ServiceBook().apply { addOdo(50_000.0, 0) }

    @Test fun missedKilometresAreScaledByOdometer() {
        val b = book()
        b.counted = 100.0; b.addOdo(50_300.0, day)          // tetbiq 300 km-den 100-nu gorub
        assertEquals(3.0, b.factor(), 1e-9)
        b.counted = 110.0
        assertEquals(50_330.0, b.current(day)!!, 1e-6)
    }

    @Test fun daysFillInWhenAppWasNotUsed() {
        val b = book()
        b.addOdo(50_400.0, 10 * day)
        assertEquals(40.0, b.daily()!!, 1e-9)
        assertEquals(50_600.0, b.current(15 * day)!!, 1e-6)
    }

    @Test fun rolloverAndCorrections() {
        val b = ServiceBook().apply { addOdo(99_800.0, 0) }
        assertNull(b.doubt(150.0))
        b.addOdo(150.0, day)
        assertEquals(100_150.0, b.odo.last().km, 1e-9)
        assertNotNull(b.doubt(100.0))
        assertEquals(99_900.0, b.pastTotal(99_900.0, day)!!, 1e-9)
        val c = book()
        c.addOdo(58_000.0, day); c.addOdo(50_800.0, day)    // sehv yazi duzeldilir
        assertEquals(listOf(50_000.0, 50_800.0), c.odo.map { it.km })
    }

    @Test fun dueLevelsAndDone() {
        val b = book()
        assertEquals(-1, b.due(0).first().level)
        b.markDone("oil", 45_400.0, 0)      // 400 km qalib
        b.markDone("oilf", 44_000.0, 0)     // kecib
        b.markDone("airf", 49_000.0, 0)
        assertEquals(listOf(1, 2, -1, 0, -1), b.due(0).map { it.level })
        assertNull(b.pastTotal(60_000.0, 0))
        assertEquals(3, b.history.size)
    }

    @Test fun baselineStaysAndLaggingEstimateIsCorrected() {
        val b = book()
        // tetbiq geri qalib: paneldeki reqem texminden boyukdur
        assertTrue(b.recordDone("oil", 50_200.0, day))
        assertEquals(50_200.0, b.current(day)!!, 1e-9)
        b.addOdo(52_294.0, 2 * day)
        val oil = b.due(2 * day).first()
        assertEquals(50_200.0, oil.item.lastKm!!, 1e-9)            // odometr yazisi bunu deyismir
        assertEquals(2_906.0, oil.left!!, 1e-9)
        assertTrue(!b.recordDone("oil", 90_000.0, 2 * day))
        val r = ServiceBook().apply { addOdo(99_990.0, 0) }
        assertTrue(r.recordDone("oil", 20.0, day))                 // 99 999-dan sonra sifirdan
        assertEquals(100_020.0, r.current(day)!!, 1e-9)
    }

    @Test fun survivesSaveAndLoad() {
        val b = book()
        b.markDone("plug", 49_000.0, 5)
        b.items.removeAll { it.id == "airf" }
        b.items += ServiceItem("x1", "Antifriz", 40_000.0)
        b.counted = 12.5
        val r = ServiceBook.fromJson(b.toJson())
        assertEquals(b.items.map { it.name to it.lastKm }, r.items.map { it.name to it.lastKm })
        assertEquals(12.5, r.counted, 1e-9)
        assertEquals(50_000.0, r.odo.single().km, 1e-9)
        assertEquals("Şamlar", r.history.single().name)
    }

    @Test fun counterUsesSpeedAndGpsGaps() {
        val k = KmCounter()
        fun s(at: Long, demo: Boolean = false) = Snap(ecu = Link.OK, demo = demo, spdAt = at, values = mapOf("0D" to 72.0))
        var km = 0.0
        for (i in 1..51) km += k.feed(s(i * 1000L), 0.0)
        assertEquals(1.0, km, 1e-9)
        assertEquals(0.0, k.feed(s(52_000, demo = true), 0.0), 1e-9)
        assertEquals(2.0, k.feed(Snap(), 2.0), 1e-9)          // adaptersiz GPS mesafesi
        assertEquals(0.0, k.gps(2.0), 1e-9)                   // bir defe sayilir
        assertEquals(0.5, k.gps(2.5), 1e-9)
    }
}
