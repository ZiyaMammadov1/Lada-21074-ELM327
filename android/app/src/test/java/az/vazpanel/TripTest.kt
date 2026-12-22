package az.vazpanel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.CountDownLatch

class TripTest {
    private class Mem : TripRecorder.Sink {
        val lines = ArrayList<String>(); var last = ""
        override fun line(id: String, line: String) { lines += line }
        override fun summary(t: Trip) { last = t.toJson() }
        fun log() = parseLog(lines.asSequence())
    }

    private val t0 = 1_766_400_000_000L
    private fun snap(at: Long, spd: Double, rpm: Double = 2000.0, maf: Double = 10.0, tmp: Double = 90.0, ok: Boolean = true) = Snap(
        ecu = if (ok) Link.OK else Link.NO, spdAt = at, mafAt = at, volt = "14.1V",
        values = mapOf("0D" to spd, "0C" to rpm, "10" to maf, "05" to tmp),
    )

    @Test fun distanceAndFuelAreIntegrated() {
        val r = TripRecorder(Mem())
        r.start(t0, snap(t0, 60.0))
        for (i in 0..600) r.onSnap(snap(t0 + i * 1000, 60.0), t0 + i * 1000)
        val t = r.finish(t0 + 600_000)!!
        assertEquals(10.0, t.km, 0.01)
        assertEquals(TripRecorder.litersPerHour(10.0) / 6, t.liters, 0.001)
        assertEquals(0.0, t.lostN, 0.0)
    }

    @Test fun staleValueIsNotCountedTwice() {
        val r = TripRecorder(Mem())
        r.start(t0, snap(t0, 60.0))
        r.onSnap(snap(t0 + 1000, 60.0), t0 + 1000)
        r.onSnap(snap(t0 + 2000, 60.0), t0 + 2000)
        val km = r.trip!!.km
        for (i in 3..20) r.onSnap(snap(t0 + 2000, 60.0), t0 + i * 1000)   // suret oxunmur, kohne deyer qalir
        assertEquals(km, r.trip!!.km, 1e-9)
    }

    @Test fun lostLinkContinuesSameTripAndFillsFromGps() {
        val m = Mem(); val r = TripRecorder(m)
        r.start(t0, snap(t0, 72.0))
        fun gps(i: Int) = r.onFix(Fix(t0 + i * 1000L, 40.0 + i * 20 / 111_195.0, 49.0, 20f, 0f, 5f), t0 + i * 1000L)
        for (i in 0..200) {
            gps(i)
            val at = t0 + i * 1000L
            if (i in 61..120) r.onSnap(snap(t0 + 60_000, 72.0, ok = false), at) else r.onSnap(snap(at, 72.0), at)
        }
        val t = r.finish(t0 + 200_000)!!
        assertEquals(1.0, t.lostN, 0.0)
        assertEquals(4.0, t.totalKm, 0.08)          // 200 san * 20 m/san
        assertTrue("gap ${t.gapKm}", t.gapKm in 1.1..1.35)
        assertEquals(60_000.0, t.lostMs, 1500.0)
        assertEquals(listOf(Ev.START, Ev.LOST, Ev.BACK, Ev.END), m.log().events.map { it.type })
        assertTrue(t.name, t.name.contains("şimal"))
        // fasilede OBD deyerleri uydurulmur
        assertTrue(m.log().samples.filter { it.t in (t0 + 63_000)..(t0 + 118_000) }.all { "spd" !in it.v && "lat" in it.v })
    }

    @Test fun startBeforeAdapterConnects() {
        val m = Mem(); val r = TripRecorder(m)
        r.start(t0, Snap())
        r.onSnap(snap(t0 + 5000, 0.0), t0 + 5000)
        assertTrue(r.linked)
        assertEquals(0.0, r.trip!!.lostN, 0.0)
    }

    @Test fun resumeKeepsTotals() {
        val m = Mem(); val r = TripRecorder(m)
        r.start(t0, snap(t0, 60.0))
        for (i in 0..60) r.onSnap(snap(t0 + i * 1000, 60.0), t0 + i * 1000)
        val saved = Trip.fromJson(m.last)
        assertTrue(!saved.done && saved.km > 0.8)
        val r2 = TripRecorder(m)
        r2.resume(saved, t0 + 90_000)
        for (i in 91..151) r2.onSnap(snap(t0 + i * 1000, 60.0), t0 + i * 1000)
        val t = r2.finish(t0 + 151_000)!!
        assertEquals(saved.id, t.id)
        assertTrue("km ${t.km}", t.km > 1.8)
    }

    @Test fun brokenLastLineIsSkipped() {
        val l = parseLog(sequenceOf(sampleLine(1, mapOf("spd" to 5.0)), eventLine(TripEvent(2, Ev.LOST, "a \"b\"")), "{\"k\":\"s\",\"t\":3,\"sp"))
        assertEquals(1, l.samples.size); assertEquals("a \"b\"", l.events.single().msg)
    }

    private fun trip(f: (Trip) -> Unit) = Trip("x").apply { km = 20.0; dataMs = 1.8e6; liters = 1.8; maxTemp = 92.0; f(this) }

    @Test fun scoreRewardsCalmDriving() {
        val calm = scoreTrip(trip {}).total!!
        val hard = scoreTrip(trip { it.acc = 14.0; it.brk = 12.0; it.hiRpmMs = 4e5; it.liters = 3.0; it.maxTemp = 108.0 }).total!!
        assertEquals(10.0, calm, 0.0)
        assertTrue("hard $hard", hard in 1.0..4.0)
        assertEquals(calm, scoreTrip(trip { it.lostN = 5.0 }).total!!, 0.0)
        assertNull(scoreTrip(trip { it.km = 0.2 }).total)
    }

    @Test fun harshBrakeIsDetectedOnce() {
        val r = TripRecorder(Mem())
        r.start(t0, snap(t0, 60.0))
        val v = listOf(60, 60, 45, 30, 30, 30, 30, 30)
        for ((i, x) in v.withIndex()) r.onSnap(snap(t0 + i * 1000, x.toDouble()), t0 + i * 1000)
        assertEquals(1.0, r.trip!!.brk, 0.0)
    }

    @Test fun storeSavesListsMovesAndDeletes() {
        val a = File.createTempFile("vaz", "a").apply { delete() }; val b = File.createTempFile("vaz", "b").apply { delete() }
        val err = ArrayList<String>()
        val st = TripStore(a) { err += it }
        fun sync(f: () -> Unit) { val l = CountDownLatch(1); st.run { try { f() } finally { l.countDown() } }; l.await() }
        val r = TripRecorder(st)
        r.start(t0, snap(t0, 60.0))
        for (i in 0..30) r.onSnap(snap(t0 + i * 1000, 60.0), t0 + i * 1000)
        val t = r.finish(t0 + 30_000)!!
        sync { assertEquals(listOf(t.id), st.list().map { it.id }); assertTrue(st.load(t.id).samples.size > 10) }
        sync { st.dir = b; st.moveFrom(a) }
        var n = -1; var left = -1
        sync { n = st.list().size; left = a.listFiles()!!.size }
        assertEquals(1, n); assertEquals(0, left)
        sync { st.delete(t.id) }
        sync { n = st.list().size }
        assertEquals(0, n); assertEquals(emptyList<String>(), err)
    }
}
