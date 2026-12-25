package az.vazpanel

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.MotionEvent
import android.graphics.RectF
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Butun sehifeler heqiqi srift olculeri ile cekilir: yazilar ekrandan cixmamali ve ust-uste dusmemelidir. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w844dp-h390dp-land")
class ScreenTest {
    private val sink = object : TripRecorder.Sink {
        val lines = ArrayList<String>()
        override fun line(id: String, line: String) { lines += line }
        override fun summary(t: Trip) {}
    }
    private val host = object : TripHost {
        override val recorder = TripRecorder(sink)
        override fun publicStorage() = false
        override fun gpsReady() = true
        override fun startTrip() {}
        override fun stopTrip() {}
        override fun loadTrip(id: String, done: (TripLog) -> Unit) = done(parseLog(sink.lines.asSequence()))
        override fun askStorage() {}
        override fun loadHealth() {}
        override fun calibrate() {}
        override val book = ServiceBook()
        override fun odoDialog() {}
        override fun serviceDone(id: String) {}
        override fun serviceEdit(id: String?) {}
        override fun loadRoutes() {}
        override fun rename(fields: List<Triple<String, String, String>>) {}
        override fun pauseTrip() {}
        override fun resumeTrip() {}
        override fun renameTrip(t: Trip) {}
        override fun joinTrips(first: Trip, second: Trip) {}
        override fun tile(z: Int, x: Int, y: Int): android.graphics.Bitmap? =
            android.graphics.Bitmap.createBitmap(256, 256, android.graphics.Bitmap.Config.ARGB_8888)
        var parked: Park? = null
        override fun park() = parked
        override fun parkWhere(): String? = "≈1.4 km, şimal-qərb"
        override fun openPark() {}
        override fun sharePark() {}
        override fun editParkNote() {}
        override fun editFanTemp() {}
        override fun lastPoint(): Pt? = null
        override fun setPark(at: Pt) { picked = at }
        override fun parkHere() {}
        override fun tripMenu(t: Trip, previous: Trip?) {}
        override fun parkMenu(pick: () -> Unit) {}
        override var rideSleep = true
        override fun dimScreen(dim: Boolean) {}
        var finished = 0
        override fun finishNow() { finished++ }
        var picked: Pt? = null
    }
    private val now = System.currentTimeMillis()

    private fun snap(at: Long, i: Int, ok: Boolean = true) = Snap(
        phone = if (ok) Link.OK else Link.NO, ecu = if (ok) Link.OK else Link.NO, device = "OBDII", elm = "ELM327 v2.1",
        proto = "ISO 14230-4 KWP (fast)", ecuId = listOf("identifikasiya alınmadı"), supported = "01 03 04 05 06 07 0C 0D 0E 0F 10 11 13 14 15 1C 20 21",
        mil = true, dtcs = listOf("P0505", "P0130"), fuelSys = fuelSystem(1), volt = "14.1V", cycleMs = 2385, spdAt = at, mafAt = at,
        values = mapOf("0C" to 2450.0, "0D" to 40.0 + i % 80, "05" to 104.0, "11" to 45.0, "04" to 62.0, "10" to 22.0, "14" to 0.62,
            "15" to 0.71, "0E" to 24.5, "06" to -3.9, "07" to 1.2, "0F" to 49.0, "1F" to 754.0, "21" to 31.0),
        stages = List(4) { if (ok) St.OK else St.ERR }, conState = if (ok) 2 else 1,
        console = listOf(CLine(12.4f, LK.ERR, "ECU ilə əlaqə itdi")), conTotal = 1,
    )

    private fun check(name: String, v: DashView) {
        val texts = ArrayList<Pair<String, RectF>>()
        val c = Canvas(Bitmap.createBitmap(1688, 780, Bitmap.Config.ARGB_8888))
        v.draw(c)
        v.probe = { s, r -> if (s.isNotBlank()) texts += s to r }
        v.draw(c)
        v.probe = null
        assertTrue("$name bosdur", texts.size > 5)
        // srift olculeri heqiqi olmalidir, yoxsa ust-uste dusme yoxlamasi hec ne tutmaz
        if (v.screen != 12) assertTrue("srift olculmur", texts.first { it.first == "Diaqnoz" }.second.width() in 30f..60f)
        val bad = ArrayList<String>()
        for ((s, r) in texts) if (r.left < 0 || r.right > 844 || r.top < 0 || r.bottom > 390) bad += "kenar '$s' $r"
        for (i in texts.indices) for (j in 0 until i) {
            val a = texts[i].second; val b = texts[j].second
            if (minOf(a.right, b.right) - maxOf(a.left, b.left) > 1f && minOf(a.bottom, b.bottom) - maxOf(a.top, b.top) > 1f)
                bad += "'${texts[j].first}' x '${texts[i].first}'"
        }
        assertEquals("$name: ", "", bad.joinToString(" | "))
    }

    private fun view(): DashView {
        val v = DashView(RuntimeEnvironment.getApplication(), host, {}, {}, {})
        v.layout(0, 0, 1688, 780); v.conOpen = false
        return v
    }

    private fun drive(n: Int) {
        val start = now - n * 1000L
        host.recorder.start(start, snap(start, 0))
        for (i in 0..n) {
            val at = start + i * 1000L
            host.recorder.onFix(Fix(at, 40.4 + i * 1e-4, 49.8 + i * 2e-4, 15f, 60f, 5f), at)
            host.recorder.onSnap(snap(if (i in 100..130) start + 99_000 else at, i, i !in 100..130), at)
        }
    }

    @Test fun mainPages() {
        val v = view()
        for (ok in listOf(true, false)) for (s in 0..3) {
            v.update(snap(now, 5, ok)); v.conOpen = false; v.screen = s
            check("sehife $s ok=$ok", v)
        }
    }

    @Test fun activeTrip() {
        drive(300)
        val v = view()
        v.update(snap(now, 5)); v.conOpen = false
        for (s in listOf(0, 3)) { v.screen = s; check("aktiv trip $s", v) }
        host.recorder.onSnap(snap(now, 5, false), now)
        for (s in listOf(0, 3)) { v.screen = s; check("aktiv trip kesilib $s", v) }
    }

    @Test fun historyAndDetail() {
        drive(300)
        val t = host.recorder.finish(now)!!
        val v = view()
        v.update(snap(now, 5)); v.conOpen = false; v.screen = 3
        v.trips.list = listOf(t, Trip("trip_b").apply { name = "Gündüz gedişi, cənub-şərq · 21 dek 13:05"; start = 1.0; end = 5e6; km = 12.0; liters = 1.1; score = 8.4 })
        check("gedisler", v)
        v.trips.open(t)
        check("detal xerite ve qrafik", v)
        tap(v, 600f, 310f)
        check("detal kursor", v)
        press(v, "Xal ›")
        assertEquals(true, v.trips.scoreOpen)
        check("xal sebebleri", v)
        press(v, "✕ Bağla")
        tap(v, 600f, 325f)
        check("xeberdarliq zolagi", v)
        press(v, "⤢")
        assertEquals(true, v.trips.wide)
        tap(v, 300f, 310f)
        check("genis kursor", v)
    }

    @Test fun pauseCompareAndBigMap() {
        drive(300)
        val v = view()
        v.update(snap(now, 5)); v.conOpen = false; v.screen = 3
        host.recorder.pause(now)
        check("fasile kart", v)
        v.screen = 0
        check("fasile panel", v)
        host.recorder.unpause(now + 1000)
        var t = now + 1000
        for (i in 0..200) {
            t += 1000
            host.recorder.onFix(Fix(t, 40.4 + i * 0.0002, 49.8 + i * 0.0001, 8f, 30f, 5f), t)
            host.recorder.onSnap(snap(t, i), t)
        }
        val trip = host.recorder.finish(t)!!
        v.screen = 3
        v.trips.list = listOf(trip, Trip("trip_b").apply { name = "x"; start = trip.start - 86_400_000; end = start + 3_000_000; km = 12.0 })
        check("siyahi", v)
        press(v, "Analiz"); assertEquals(1, v.section.tab)
        check("muqayise", v)
        press(v, "Çıxış saatları"); check("cixis bos", v)
        press(v, "Probka müqayisəsi")
        press(v, "Gedişlər")
        v.trips.open(trip)
        check("detal xerite", v)
        press(v, "⤢")
        check("genis xerite", v)
        pinchAndDrag(v)
        check("xerite surusdurulub", v)
        assertEquals(true, v.trips.back())
        check("geri", v)
    }

    @Test fun filtersByWeekdayAndStoppedObd() {
        val v = view()
        v.update(snap(now, 5)); v.conOpen = false; v.screen = 3
        val day = java.util.Calendar.getInstance().apply { clear(); set(2026, 11, 23, 8, 0) }.timeInMillis   // cersenbe
        v.trips.list = (0..3).map { Trip("t$it").apply { name = "x"; start = (day - it * 86_400_000L).toDouble(); end = start + 1_800_000; km = 5.0 } }
        check("siyahi", v)
        val f = chipX(v, "Filtr")
        tap(v, f.first, f.second)
        assertEquals(true, v.trips.filterOpen)
        check("filtr", v)
        tap(v, 411f, 181f)          // Cer.
        tap(v, 726f, 355f)          // Goster
        assertEquals(false, v.trips.filterOpen)
        check("yalniz cersenbe", v)
        for (s in listOf("Gün", "Həftə", "Ay", "Hamısı")) { val at = chipX(v, s); tap(v, at.first, at.second); check("dovr $s", v) }
        press(v, "Analiz")
        check("muqayise filtrli", v)
        v.screen = 0
        v.setObdOff(true); check("obd sonduruLub", v)
        assertEquals(true, v.obdOff)
    }

    /** Ekrandaki yazinin merkezi: duymenin yerini tapmaq ucun. */
    private fun chipX(v: DashView, label: String): Pair<Float, Float> {
        val c = Canvas(Bitmap.createBitmap(1688, 780, Bitmap.Config.ARGB_8888))
        v.draw(c)
        var found: Pair<Float, Float>? = null
        v.probe = { s, r -> if (s == label && found == null) found = r.centerX() to r.centerY() }
        v.draw(c)
        v.probe = null
        return found ?: error("yazi yoxdur: $label")
    }

    private fun pinchAndDrag(v: DashView) {
        fun send(a: Int, x: Float, y: Float) = v.onTouchEvent(android.view.MotionEvent.obtain(0, 0, a, x * 2, y * 2, 0))
        send(android.view.MotionEvent.ACTION_DOWN, 400f, 200f)
        send(android.view.MotionEvent.ACTION_MOVE, 460f, 240f)
        send(android.view.MotionEvent.ACTION_UP, 460f, 240f)
    }

    private fun tap(v: DashView, x: Float, y: Float) {
        for (a in listOf(android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_UP))
            v.onTouchEvent(android.view.MotionEvent.obtain(0, 0, a, x * 2, y * 2, 0))
    }

    @Test fun generatorPageOpensFromVoltageCardAndGoesBack() {
        val v = view()
        v.update(snap(now, 5)); v.conOpen = false; v.screen = 0
        check("panel", v)
        tap(v, 740f, 100f)
        assertEquals(4, v.screen)
        check("generator bos", v)
        v.health = HealthInfo(VoltHistory((0..15).map { VoltTrip(it.toLong(), if (it < 13) 14.2 else 13.7) }), -0.4, 12.5, now)
        v.voltAlert = VoltAlert.HIGH
        check("generator dolu", v)
        tap(v, 100f, 32f)
        assertEquals(0, v.screen)
    }

    @Test fun fuelPageOpensFromSummaryCard() {
        val v = view()
        v.update(snap(now, 5)); v.conOpen = false; v.screen = 0
        check("panel", v)
        tap(v, 740f, 280f)
        assertEquals(5, v.screen)
        check("yanacaq bos", v)
        fun t(i: Int, g: FuelGroup, x: Double, idle: Double) = FuelTrip(i.toLong(), 10.0, x / 10, idle, i >= 10, g)
        v.health = HealthInfo(fuel = FuelHistory((0..19).map { t(it, FuelGroup.CITY, if (it < 10) 10.4 else 13.1, if (it < 10) 0.1 else 0.45) } +
            (0..12).map { t(it, FuelGroup.ROAD, 7.2, 0.0) }))
        check("yanacaq seher", v)
        tap(v, 760f, 87f)
        check("yanacaq trassa", v)
        v.screen = 0
        check("panel xulase", v)
    }

    @Test fun mixturePageOpensFromSensorCard() {
        val v = view()
        v.update(snap(now, 5)); v.conOpen = false; v.screen = 1
        check("sensorlar", v)
        tap(v, 200f, 300f)
        assertEquals(6, v.screen)
        check("qarisiq bos", v)
        v.health = HealthInfo(mix = MixHistory((0..24).map { MixTrip(it.toLong(), 9.0 + it % 5, -1.0) }))
        check("qarisiq dolu", v)
        tap(v, 100f, 32f)
        assertEquals(1, v.screen)
    }

    @Test fun idlePageOpensFromRpmDial() {
        val v = view()
        v.update(snap(now, 5)); v.conOpen = false; v.screen = 0
        check("panel", v)
        tap(v, 367f, 220f)
        assertEquals(7, v.screen)
        check("bos gedis bos", v)
        v.health = HealthInfo(idle = IdleHistory((0..24).map { IdleTrip(it.toLong(), 1050.0 + it, 120.0 + it * 4) }, lean = true))
        check("bos gedis dolu", v)
        tap(v, 100f, 32f)
        assertEquals(0, v.screen)
        check("panel xeberdarliqla", v)
    }

    @Test fun servicePageFromMenu() {
        val v = view()
        v.update(snap(now, 5)); v.conOpen = false
        tap(v, 36f, 300f)
        v.draw(Canvas(Bitmap.createBitmap(1688, 780, Bitmap.Config.ARGB_8888)))
        tap(v, 36f, 300f)
        assertEquals(8, v.screen)
        check("servis bos", v)
        host.book.addOdo(123_000.0, now - 20 * 86_400_000L); host.book.counted = 40.0; host.book.addOdo(123_600.0, now)
        host.book.markDone("oil", 118_000.0, now); host.book.markDone("oilf", 119_000.0, now); host.book.markDone("airf", 120_000.0, now)
        host.book.items += ServiceItem("x", "Qazpaylayıcı mexanizmin zəncirinin dartılması", 10_000.0)
        check("servis dolu", v)
        tap(v, 214f, 342f)
        check("servis tarixce", v)
    }

    private fun press(v: DashView, label: String) { val at = chipX(v, label); tap(v, at.first, at.second) }

    private fun routeBook(names: Map<String, String>): RouteBook {
        fun path(bend: Double) = (0..40).map { Pt(40.4 + bend * Math.sin(Math.PI * it / 40), 49.8 + it * 0.0025) }
        return RouteBook((0..30).map { RouteTrip("t$it", now - it * 43_200_000L, (30.0 + it % 9) * 60_000, 8.6, 0.9, 240_000.0, it % 4 == 0, path(if (it % 3 == 0) 0.02 else 0.0)) }, names)
    }

    @Test fun analysisGroupsByDayAndScrolls() {
        val v = view()
        v.update(snap(now, 5)); v.conOpen = false; v.screen = 3
        v.trips.list = (0..30).map { Trip("t$it").apply { start = (now - it * 30_000_000L).toDouble(); end = start + 1_500_000; km = 9.0 } }
        check("siyahi uzun", v)
        swipe(v, 220f, 340f, 250f)
        check("siyahi surusdurulub", v)
        press(v, "Analiz"); assertEquals(1, v.section.tab)
        check("gunler", v)
        swipe(v, 450f, 340f, 200f)
        check("gunler surusdurulub", v)
        press(v, "Çıxış saatları"); check("cixis bos", v)
        v.section.book = routeBook(mapOf("p:40.4,49.8" to "Mənzil yerləşən bina", "p:40.4,49.9" to "İş yeri, Nizami küçəsi"))
        check("cixis saatlari", v)
        press(v, "⋯")
        press(v, "Gedişlər"); assertEquals(0, v.section.tab)
    }

    private fun swipe(v: DashView, x: Float, fromY: Float, toY: Float) {
        for ((action, y) in listOf(MotionEvent.ACTION_DOWN to fromY, MotionEvent.ACTION_MOVE to toY, MotionEvent.ACTION_UP to toY)) {
            val e = MotionEvent.obtain(0, 0, action, x * 2, y * 2, 0)
            v.onTouchEvent(e); e.recycle()
        }
    }

    @Test fun rideScreenSleepsAndReturns() {
        val v = view()
        drive(120)
        v.update(snap(now, 5)); v.conOpen = false
        v.openRide()
        check("yazma ekrani", v)
        press(v, "⚙"); check("ayar", v)
        press(v, "Yuxu rejimi"); assertEquals(false, host.rideSleep)
        v.ride.sleepNow(); assertEquals(false, v.ride.asleep)
        press(v, "Yuxu rejimi"); assertEquals(true, host.rideSleep)
        v.ride.sleepNow(); assertTrue(v.ride.asleep)
        tap(v, 87f, 42f)                       // oyadir, duymeni basmir
        assertEquals(12, v.screen)
        assertEquals(false, v.ride.asleep)
        press(v, "⚙")
        press(v, "Bitir · basıb saxlayın"); assertEquals(0, host.finished)   // qisa toxunus bitirmir
        press(v, "‹ Tətbiq"); assertEquals(3, v.screen)
        for (s in listOf(0, 1, 2, 3, 8)) {
            v.screen = s; check("yazilir, sehife $s", v)
            tap(v, v.rideBtn.centerX(), v.rideBtn.centerY())
            assertEquals(12, v.screen)
        }
    }

    @Test fun parkingButton() {
        val v = view()
        v.update(snap(now, 5)); v.conOpen = false; v.screen = 3
        press(v, "Maşın"); assertEquals(true, v.trips.parking)
        check("yer yoxdur", v)
        press(v, "Xəritədən seç"); check("secim", v)
        press(v, "Burada saxla")
        assertTrue(host.picked != null)
        host.parked = Park(40.4, 49.8, now, false, "Yeraltı parkinq, ikinci mərtəbə, lift yanında 14-cü yer")
        check("yer var", v)
        host.parked = Park(40.4, 49.8, now, true)
        check("gps zeif", v)
        press(v, "Maşın"); assertEquals(false, v.trips.parking)
    }

    @Test fun ecoPageOpensFromSpeedDial() {
        val v = view()
        v.update(snap(now, 5)); v.conOpen = false; v.screen = 0
        check("panel", v)
        tap(v, 550f, 220f)
        assertEquals(10, v.screen)
        check("qenaet bos", v)
        v.health = HealthInfo(eco = EcoHistory(ECO_BINS.map { EcoBin(it, 10.0, 0.7 + Math.abs(it - 60) * 0.006, if (it > 90) 120.0 else 900.0) }))
        check("qenaet dolu", v)
        tap(v, 100f, 32f)
        assertEquals(0, v.screen)
        check("panel ipucu", v)
    }

    @Test fun thermoPageOpensFromTemperatureCard() {
        val v = view()
        v.update(snap(now, 5)); v.conOpen = false; v.screen = 0
        check("panel", v)
        tap(v, 170f, 110f)
        assertEquals(11, v.screen)
        check("termostat bos", v)
        v.health = HealthInfo(thermo = ThermoHistory(List(12) { ThermoTrip(it.toLong(), true, 15.0, if (it < 9) 8.0 else 13.5, false, true, it == 11) }))
        check("termostat dolu", v)
        tap(v, 100f, 32f)
        assertEquals(0, v.screen)
        check("panel xeberdarliqla", v)
    }

    @Test fun iconsMoveOnlyWithRealData() {
        val v = view()
        v.update(Snap(ecu = Link.OK, demo = true)); v.conOpen = false; check("demo", v)
        assertTrue("demoda sabit", !v.live)
        v.update(Snap(ecu = Link.NO)); check("elaqe yox", v)
        assertTrue("elaqesiz sabit", !v.live)
        v.update(Snap(ecu = Link.OK)); check("real", v)
        assertTrue("real melumatda hereket", v.live)
    }

    @Test fun consoleOpensOnEveryPage() {
        val v = view()
        v.update(snap(now, 5)); v.update(snap(now, 5, false))
        assertTrue(v.conOpen)
        for (s in 0..3) {
            v.screen = s
            val seen = ArrayList<String>()
            repeat(60) { v.draw(Canvas(Bitmap.createBitmap(1688, 780, Bitmap.Config.ARGB_8888))); Thread.sleep(10) }
            v.probe = { t, _ -> seen += t }
            v.draw(Canvas(Bitmap.createBitmap(1688, 780, Bitmap.Config.ARGB_8888)))
            v.probe = null
            assertTrue("sehife $s", "Qoşulma konsolu" in seen)
        }
    }
}
