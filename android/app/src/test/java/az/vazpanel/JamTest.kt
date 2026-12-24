package az.vazpanel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class JamTest {
    private val t0 = Calendar.getInstance().apply { clear(); set(2026, Calendar.DECEMBER, 23, 7, 29) }.timeInMillis
    private fun min(m: Int) = t0 + m * 60_000L

    private fun trip(end: Long, km: Double) = Trip("a").apply { start = t0.toDouble(); this.end = end.toDouble(); this.km = km }

    @Test fun findsJamBetweenFreeRoad() {
        // 5 deq 60 km/s, 10 deq 3 km/s, 5 deq 18 km/s
        val speed = { m: Int -> if (m < 5) 60.0 else if (m < 15) 3.0 else 18.0 }
        var km = 0.0
        val s = ArrayList<Sample>()
        for (m in 0 until 20) { km += speed(m) / 60; s += Sample(min(m + 1), mapOf("km" to km)) }
        val g = jamSegments(trip(min(20), km), TripLog(s, emptyList()))
        assertEquals(listOf(Flow.FREE, Flow.JAM, Flow.SLOW), g.map { it.kind })
        assertEquals(600_000L, flowMs(g, Flow.JAM))
        assertEquals(min(5), g[1].from)
    }

    @Test fun pauseIsNotAJam() {
        val s = listOf(Sample(min(5), mapOf("km" to 5.0)), Sample(min(35), mapOf("km" to 5.0)), Sample(min(40), mapOf("km" to 10.0)))
        val e = listOf(TripEvent(min(5), Ev.PAUSE, ""), TripEvent(min(35), Ev.PLAY, ""))
        val g = jamSegments(trip(min(40), 10.0), TripLog(s, e))
        assertEquals(listOf(Flow.FREE, Flow.PAUSE, Flow.FREE), g.map { it.kind })
        assertEquals(0L, flowMs(g, Flow.JAM))
    }

    @Test fun pausedTripSkipsTimeAndDistance() {
        val r = TripRecorder(object : TripRecorder.Sink {
            override fun line(id: String, line: String) {}
            override fun summary(t: Trip) {}
        })
        val t = r.startTaxi(t0)
        r.onFix(Fix(min(1), 40.40, 49.80, 10f, 0f, 5f), min(1))
        r.onFix(Fix(min(2), 40.41, 49.80, 10f, 0f, 5f), min(2))
        val before = t.totalKm
        r.pause(min(2))
        r.onFix(Fix(min(10), 40.45, 49.80, 10f, 0f, 5f), min(10))
        r.unpause(min(32))
        r.onFix(Fix(min(32), 40.50, 49.80, 10f, 0f, 5f), min(32))
        assertEquals(before, t.totalKm, 1e-9)                  // fasiledeki yer deyismesi sayilmir
        r.onFix(Fix(min(33), 40.51, 49.80, 10f, 0f, 5f), min(33))
        assertTrue(t.totalKm > before + 1)
        val done = r.finish(min(33))!!
        assertEquals(180_000.0, done.durMs, 1.0)
        assertTrue(done.name.endsWith("07:29–08:02"))
    }

    @Test fun mercatorTileNumbers() {
        assertEquals(41846, (mercX(49.8671, 16) / 256).toInt())
        assertTrue(mercY(40.5, 16) < mercY(40.4, 16))
        assertEquals(128.0, mercY(0.0, 0), 1e-6)
    }
}

/** OBD hec qosulmayanda GPS kifayet etmelidir. */
class GpsOnlyTest {
    private val t0 = 1_700_000_000_000L

    @Test fun speedDistanceAndStopsComeFromGps() {
        val lines = ArrayList<String>()
        val r = TripRecorder(object : TripRecorder.Sink {
            override fun line(id: String, line: String) { lines += line }
            override fun summary(t: Trip) {}
        })
        val t = r.start(t0, Snap())
        var now = t0
        var lat = 40.40
        for (i in 1..60) { now += 1000; lat += 0.0002; r.onFix(Fix(now, lat, 49.8, 22f, 0f, 5f), now) }
        for (i in 1..120) { now += 1000; r.onFix(Fix(now, lat, 49.8, 0f, null, 5f), now) }
        assertTrue(r.blindKm > 1.0)
        r.finish(now)
        assertEquals(r.blindKm, t.totalKm, 1e-6)
        assertEquals(80.0, t.maxSpd, 2.0)
        assertTrue(t.idleMs >= 100_000)
        val log = parseLog(lines.asSequence())
        assertTrue(log.samples.count { it.v["gs"] != null } > 60)
        assertTrue(flowMs(jamSegments(t, log), Flow.JAM) >= 60_000)
    }
}

class MergeTest {
    private val t0 = 1_700_000_000_000L
    private fun min(m: Int) = t0 + m * 60_000L
    private fun trip(id: String, from: Int, to: Int, dist: Double) = Trip(id).apply {
        start = min(from).toDouble(); end = min(to).toDouble(); km = dist; done = true; maxSpd = dist * 10
    }

    @Test fun twoHalvesBecomeOneTripWithPause() {
        val a = trip("trip_a", 0, 10, 5.0); val b = trip("trip_b", 30, 40, 3.0)
        assertEquals("trip_a", previousOf(b, listOf(a, b))?.id)
        assertEquals(null, previousOf(a, listOf(a, b)))
        val la = TripLog((1..10).map { Sample(min(it), mapOf("km" to it * 0.5)) }, listOf(TripEvent(min(0), Ev.START, "a"), TripEvent(min(10), Ev.END, "a")))
        val lb = TripLog((31..40).map { Sample(min(it), mapOf("km" to (it - 30) * 0.3)) }, listOf(TripEvent(min(30), Ev.START, "b"), TripEvent(min(40), Ev.END, "b")))
        val (t, lines) = mergeTrips(a, la, b, lb)
        assertEquals("trip_a", t.id)
        assertEquals(8.0, t.totalKm, 1e-9)
        assertEquals(50.0, t.maxSpd, 1e-9)
        assertEquals(1_200_000.0, t.pausedMs, 1.0)
        assertEquals(1_200_000.0, t.durMs, 1.0)
        val log = parseLog(lines.asSequence())
        assertEquals(8.0, log.samples.last().v["km"]!!, 1e-9)
        assertEquals(listOf(Ev.START, Ev.PAUSE, Ev.PLAY, Ev.END), log.events.map { it.type })
        assertEquals(listOf(Flow.FREE, Flow.PAUSE, Flow.SLOW), jamSegments(t, log).map { it.kind })
    }

    @Test fun finishedTripCanBeReopened() {
        val r = TripRecorder(object : TripRecorder.Sink {
            override fun line(id: String, line: String) {}
            override fun summary(t: Trip) {}
        })
        r.start(t0, Snap())
        val t = r.finish(min(10))!!
        r.reopen(t, Snap(), min(25))
        assertTrue(!t.done && !t.paused)
        assertEquals(900_000.0, t.pausedMs, 1.0)
        r.finish(min(35))
        assertEquals(1_200_000.0, t.durMs, 1.0)
    }
}
