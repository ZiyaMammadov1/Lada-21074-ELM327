package az.vazpanel

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.provider.Settings
import android.view.MotionEvent
import android.view.View
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Deyerin 0.9 san erzinde yumsaq kecidi (eksponensial). */
class Smooth {
    var v = 0f
    var target = 0f
    var seen = false
    fun set(x: Float) { target = x; if (!seen) { v = x; seen = true } }
    fun step(dt: Float, instant: Boolean) { v = if (instant) target else v + (target - v) * (1f - exp(-dt / 0.3f)) }
}

/**
 * Butun panel bir View-da cekilir: dizayn olculeri 844x390 vahiddir,
 * ekrana gore miqyaslanir. Ekranlar: 0 Panel, 1 Sensor, 2 Diaqnoz, 3 Trip,
 * 4 Generator (menyuda yoxdur, Paneldeki gerginlik kartindan acilir),
 * 5 Yanacaq serfiyyati (Paneldeki serfiyyat kartindan acilir),
 * 6 Yanacaq qarisigi (Sensorlar sehifesindeki birlesmis kartdan acilir),
 * 7 Bos gedis (Paneldeki dovr sayi gostericisinden acilir),
 * 8 Servis (menyuda), 9 Marsrutlar (Trip sehifesinden acilir),
 * 10 Qenaetli suret (Paneldeki suret gostericisinden acilir),
 * 11 Termostat ve ventilyator (Paneldeki temperatur kartindan acilir).
 */
class DashView(
    ctx: Context,
    private val host: TripHost,
    private val onAdapter: () -> Unit,
    private val onReconnect: () -> Unit,
    private val onClear: () -> Unit,
    private val onStopObd: () -> Unit = {},
) : View(ctx) {
    private val W = 844f
    private val H = 390f
    var screen = 0

    internal val section = TripSection(this, host)
    internal val trips get() = section.trips
    private val service = ServiceScreen(this, host)
    internal var snap = Snap()
        private set
    private var lastSnapAt = 0L
    private var gpsKmh = 0f; private var gpsKmhAt = 0L

    /** OBD olmayanda suret GPS-den gosterilir. */
    fun onGps(kmh: Float) {
        gpsKmh = if (kmh < 2f) 0f else kmh; gpsKmhAt = System.currentTimeMillis()
        if (!obdSpeed()) { maxSpd = max(maxSpd, gpsKmh); invalidate() }
    }

    private fun obdSpeed() = snap.ecu == Link.OK && has("0D")
    private val ic = Icons()

    // yumsaq deyerler
    private val rpm = Smooth(); private val spd = Smooth(); private val temp = Smooth()
    private val thr = Smooth(); private val load = Smooth(); private val volt = Smooth()
    private val lph = Smooth(); private val l100 = Smooth(); private val maf = Smooth()
    private val adv = Smooth(); private val lam1 = Smooth(); private val lam2 = Smooth()
    private val stft = Smooth(); private val ltft = Smooth(); private val iat = Smooth()
    private val all = listOf(rpm, spd, temp, thr, load, volt, lph, l100, maf, adv, lam1, lam2, stft, ltft, iat)
    private var hasVolt = false
    private var voltNow: Double? = null
    internal var health = HealthInfo()
    internal var voltAlert = VoltAlert.NONE
    private val genCard = RectF(650f, 62f, 832f, 161f)
    private val calBtn = RectF(100f, 324f, 328f, 360f)
    private val fuelCardR = RectF(650f, 170.5f, 832f, 378f)
    private var fuelSel: FuelGroup? = null
    private val mixCardR = RectF(84f, 225f, 453.5f, 378f)
    private val rpmDialR = RectF(282f, 96f, 456f, 332f)
    private val spdDialR = RectF(464f, 96f, 638f, 332f)
    private val tempCardR = RectF(84f, 62f, 266f, 161f)
    private val fanBtn = RectF(100f, 328f, 328f, 362f)
    private var hasL100 = false
    private var maxSpd = 0f
    private var upBase = -1f
    private var upAt = 0L

    // animasiya fazalari
    private var t = 0f
    private var pPiston = 0f; private var pRoad = 0f; private var pAir = 0f; private var pDrop = 0f
    private var pPump = 0f; private var fanRot = 0f; private var pSpark = 0f; private var pWave1 = 0f
    private var pWave2 = 0f; private var pTrend = 0f; private var pIat = 0f; private var pHeat = 0f; private var pMilRoad = 0f
    private var lastFrame = 0L

    // jurnal
    private val journal = ArrayList<String>()
    private var lastJournal = 0L
    private val hms = SimpleDateFormat("HH:mm:ss", Locale.US)

    // ikonlar yalniz real canli melumat gelende hereket edir (demo ve qirilmis elaqede sabit)
    internal var live = false
    private var ta = 0f          // ikon animasiyasinin vaxti

    // hereketi azalt
    private var reduce = false
    private var reduceCheckedAt = 0L

    // ekran miqyasi ve toxunma
    private var k = 1f; private var ox = 0f; private var oy = 0f
    private val btn = RectF()
    private val tripBtn = RectF(291f, 338f, 625f, 368f)

    // yazma ekrani (screen 12)
    val ride = Ride(this, host)
    internal val rideBtn = RectF()
    private var dimmed = false
    private val tick = Runnable { invalidate() }
    fun openRide() { screen = 12; ride.open(); invalidate() }

    // qisa bildiris (mes. "Baglanti quruldu")
    private var noteText = ""; private var noteCol = 0; private var noteTill = 0L
    fun notice(s: String, col: Int) {
        noteText = s; noteCol = col; noteTill = System.currentTimeMillis() + 5000
        if (screen == 12) ride.wake()   // xeberdarliq yuxuda da gorunsun
        invalidate(); postDelayed({ invalidate() }, 5100)
    }

    /** Testler ucun: cekilen her yazinin yeri. */
    internal var probe: ((String, RectF) -> Unit)? = null
    /** Surusen siyahinin gorunen sahesi: kenarda kesilen yazilar gorunmur. */
    internal var textClip: RectF? = null

    // qosulma konsolu
    internal var conOpen = true
    private var conX = 0f
    private var shown = 0f
    private var hideAt = 0L
    private val cClose = RectF(); private val cRe = RectF(); private val cDev = RectF(); private val cStop = RectF()
    /** Istifadeci adapterden imtina edib: qosulmaga cehd yoxdur, konsol ozu acilmir. */
    var obdOff = false; private set

    fun setObdOff(off: Boolean) {
        obdOff = off
        if (off) { conOpen = false; hideAt = 0L; snap = Snap(); lastSnapAt = 0L } else conOpen = true
        invalidate()
    }

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tp = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rf = RectF()
    internal val reg = Typeface.create("sans-serif", Typeface.NORMAL)
    internal val med = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    internal val bold = Typeface.create("sans-serif", Typeface.BOLD)
    internal val mono = Typeface.MONOSPACE
    internal val soft = android.graphics.Color.rgb(190, 197, 206)

    private fun f(x: Float, d: Int) = String.format(Locale.US, "%.${d}f", x)

    // ================= melumat =================
    fun update(s: Snap) {
        val prevTotal = snap.conTotal
        val prevState = snap.conState
        snap = s
        val now = System.currentTimeMillis()
        lastSnapAt = now

        // konsol: yeni menbe (yeniden qosulma) -> sifirdan
        val fresh = s.conTotal < prevTotal
        if (fresh) { shown = 0f; conOpen = true; hideAt = 0L }
        val newCount = (s.conTotal - (if (fresh) 0 else prevTotal)).coerceIn(0, s.console.size)
        for (l in s.console.takeLast(newCount)) {
            if (l.kind == LK.OK || l.kind == LK.WARN || l.kind == LK.ERR) addJournal("${hms.format(Date(now))} ${l.text.trim()}")
        }
        if (s.conState != 2) hideAt = 0L
        if (prevState == 2 && s.conState != 2) conOpen = true   // elaqe itdi -> konsol yeniden acilir

        val v = s.values

        fun tg(sm: Smooth, id: String) { v[id]?.let { sm.set(it.toFloat()) } }
        tg(rpm, "0C"); tg(spd, "0D"); tg(temp, "05"); tg(thr, "11"); tg(load, "04"); tg(maf, "10")
        tg(adv, "0E"); tg(lam1, "14"); tg(lam2, "15"); tg(stft, "06"); tg(ltft, "07"); tg(iat, "0F")

        val vv = s.volt?.let { Regex("[0-9]+(\\.[0-9]+)?").find(it)?.value?.toFloatOrNull() }
        hasVolt = vv != null
        voltNow = TripRecorder.voltOf(s)?.takeIf { s.phone == Link.OK }
        if (vv != null) volt.set(vv)

        val m = v["10"]
        val sp = v["0D"]
        if (m != null) {
            val lh = (m * 3600 / (14.7 * 745)).toFloat()
            lph.set(lh)
            hasL100 = sp != null && sp > 3
            if (hasL100) l100.set(lh / sp!!.toFloat() * 100f)
        } else hasL100 = false
        if (sp != null) maxSpd = max(maxSpd, sp.toFloat())
        v["1F"]?.let { upBase = it.toFloat(); upAt = now }

        if (s.ecu == Link.OK && now - lastJournal > 2700) {
            addJournal("${hms.format(Date(now))} yeniləndi · dövr: ${s.cycleMs} ms")
            lastJournal = now
        }
        if (screen != 12) invalidate()   // yazma ekrani saniyede bir ozu cekilir
    }

    private fun addJournal(line: String) {
        journal += line
        while (journal.size > 40) journal.removeAt(0)
    }

    private fun has(id: String) = snap.values.containsKey(id)

    // ================= animasiya =================
    private fun checkReduce(now: Long) {
        if (now - reduceCheckedAt < 2000) return
        reduceCheckedAt = now
        reduce = try {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        } catch (_: Exception) { false }
    }

    private fun step(dt0: Float) {
        // konsol: surusme, setirlerin bir-bir dusmesi, ugurdan 3 san sonra gizlenme
        val total = snap.conTotal.toFloat()
        shown = if (reduce) total else min(total, max(shown + dt0 / 0.12f, total - 12f))
        val tgt = if (conOpen) 1f else 0f
        conX = if (reduce) tgt else conX + (tgt - conX) * (1f - exp(-dt0 / 0.1f))
        val nowMs = System.currentTimeMillis()
        if (snap.conState == 2 && conOpen && shown >= total && hideAt == 0L) {
            hideAt = nowMs + 3000
            if (reduce) postDelayed({ invalidate() }, 3100)
        }
        if (hideAt > 0L && nowMs >= hideAt) { conOpen = false; hideAt = -1L }
        val dt = if (reduce) 0f else dt0
        for (s in all) s.step(dt0, reduce)
        t += dt
        live = !reduce && !snap.demo && snap.ecu == Link.OK && nowMs - lastSnapAt < 6000
        val di = if (live) dt else 0f
        ta += di
        val r = rpm.v
        if (has("0C") && r > 200) pPiston += di / max(0.08f, 722f / r)
        if (spd.v >= 1f) pRoad += di * (0.4f + spd.v / 35f)
        val tf = (thr.v / 100f).coerceIn(0f, 1f)
        if (tf > 0.02f) pAir += di / (1.6f - 1.3f * tf)
        pDrop += di / (2.4f / max(lph.v, 0.4f)).coerceIn(0.25f, 3f)
        pPump += di * (0.3f + lph.v / 2.5f)
        fanRot += di * 72f * max(maf.v, 0f)
        if (r > 200) pSpark += di * r / 700f
        pWave1 += di * 1.6f; pWave2 += di * 0.35f; pTrend += di * 0.5f; pIat += di * 0.8f
        pHeat += di / (if (temp.v > 95f) 0.8f else 1.8f)
        pMilRoad += di * 0.6f
    }

    private fun fr(x: Float) = x - kotlin.math.floor(x)

    // ================= cekme =================
    override fun onDraw(c: Canvas) {
        val nowN = System.nanoTime()
        val dt = if (lastFrame == 0L) 0f else min(0.1f, (nowN - lastFrame) / 1e9f)
        lastFrame = nowN
        checkReduce(System.currentTimeMillis())
        step(dt)

        if (screen == 12 && host.recorder.trip == null) screen = 3
        val riding = screen == 12
        val sleeping = riding && ride.asleep
        if (sleeping != dimmed) { dimmed = sleeping; post { host.dimScreen(sleeping) } }
        c.drawColor(if (riding) android.graphics.Color.BLACK else Pal.bg)
        k = min(width / W, height / H)
        ox = (width - W * k) / 2f; oy = (height - H * k) / 2f
        c.save(); c.translate(ox, oy); c.scale(k, k)
        rideBtn.setEmpty()
        if (riding) {
            ride.draw(c)
            if (!sleeping && !ride.menu) drawNotice(c, 76f)   // duymelerin ustunu ortmesin
            c.restore()
            // animasiya yoxdur: enerji ucun saniyede bir cekilir
            removeCallbacks(tick)
            postDelayed(tick, if (ride.holding) 30L else 1000L)
            return
        }
        drawRail(c)
        drawHeader(c)
        when (screen) {
            0 -> drawPanel(c)
            1 -> drawSensors(c)
            2 -> drawDiag(c)
            4 -> drawGenerator(c)
            5 -> drawFuel(c)
            6 -> drawMix(c)
            7 -> drawIdle(c)
            8 -> service.draw(c)
            10 -> drawEco(c)
            11 -> drawThermo(c)
            else -> section.draw(c)
        }
        drawConsole(c)
        drawNotice(c)
        c.restore()
        if (!reduce) postInvalidateOnAnimation()
    }

    // ---------- komekciler ----------
    internal fun text(c: Canvas, s: String, x: Float, y: Float, size: Float, col: Int, tf: Typeface = reg, al: Paint.Align = Paint.Align.LEFT): Float {
        tp.textSize = size; tp.color = col; tp.typeface = tf; tp.textAlign = al
        c.drawText(s, x, y, tp)
        val w = tp.measureText(s)
        probe?.let {
            val l = when (al) { Paint.Align.CENTER -> x - w / 2; Paint.Align.RIGHT -> x - w; else -> x }
            val box = RectF(l, y - size * 0.72f, l + w, y + size * 0.1f)
            val clip = textClip
            if (clip == null || (box.top >= clip.top && box.bottom <= clip.bottom)) it(s, box)
        }
        return w
    }

    internal fun textW(s: String, size: Float, tf: Typeface = reg): Float {
        tp.textSize = size; tp.typeface = tf
        return tp.measureText(s)
    }

    internal fun fit(s: String, size: Float, w: Float, tf: Typeface = reg): String {
        if (textW(s, size, tf) <= w) return s
        var e = s
        while (e.length > 1 && textW("$e…", size, tf) > w) e = e.dropLast(1)
        return "$e…"
    }

    internal fun wrap(s: String, size: Float, w: Float): List<String> {
        if (textW(s, size) <= w) return listOf(s)
        val words = s.split(" ")
        for (i in words.size - 1 downTo 1) {
            val a = words.subList(0, i).joinToString(" ")
            if (textW(a, size) <= w) return listOf(a, fit(words.subList(i, words.size).joinToString(" "), size, w))
        }
        return listOf(fit(s, size, w))
    }

    internal fun rr(c: Canvas, l: Float, tt: Float, r: Float, b: Float, rad: Float, col: Int) {
        p.style = Paint.Style.FILL; p.color = col
        rf.set(l, tt, r, b); c.drawRoundRect(rf, rad, rad, p)
    }

    internal fun card(c: Canvas, l: Float, tt: Float, r: Float, b: Float) {
        rr(c, l, tt, r, b, 14f, Pal.card)
        p.style = Paint.Style.STROKE; p.strokeWidth = 1f; p.color = Pal.line
        rf.set(l, tt, r, b); c.drawRoundRect(rf, 14f, 14f, p)
    }

    private fun tile(c: Canvas, x: Float, y: Float, size: Float, col: Int) = rr(c, x, y, x + size, y + size, size * 0.24f, withAlpha(col, 0.13f))

    internal fun bar(c: Canvas, x: Float, y: Float, w: Float, fr: Float, col: Int) {
        rr(c, x, y, x + w, y + 4f, 2f, Pal.track)
        val f = fr.coerceIn(0f, 1f)
        if (f > 0.005f) rr(c, x, y, x + max(4f, w * f), y + 4f, 2f, col)
    }

    // ---------- menyu ----------
    private val navY = floatArrayOf(14f, 80f, 146f, 212f, 278f)
    private val navLabel = arrayOf("Panel", "Sensor", "Diaqnoz", "Trip", "Servis")
    /** QuraÅdirilmis versiya; menyunun altinda yazilir. */
    private val version = "v" + ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName

    private fun drawRail(c: Canvas) {
        p.style = Paint.Style.FILL; p.color = Pal.rail
        c.drawRect(-ox / k - 2f, -oy / k - 2f, 72f, H + oy / k + 2f, p)
        p.color = Pal.line; c.drawRect(72f, -oy / k - 2f, 73f, H + oy / k + 2f, p)
        text(c, version, 36f, 372f, 10f, Pal.muted, reg, Paint.Align.CENTER)
        for (i in navY.indices) {
            val y = navY[i]
            val on = i == (if (screen == 8) 4 else if (screen == 6) 1 else if (screen >= 4) 0 else screen)
            if (on) rr(c, 8f, y, 64f, y + 58f, 13f, withAlpha(Pal.green, 0.13f))
            val col = if (on) Pal.green else Pal.muted
            when (i) {
                0 -> ic.navGauge(c, 36f, y + 22f, 20f, col)
                1 -> ic.navPulse(c, 36f, y + 22f, 20f, col)
                2 -> ic.navEngine(c, 36f, y + 22f, 20f, col)
                3 -> ic.navTrip(c, 36f, y + 22f, 20f, col)
                else -> ic.navService(c, 36f, y + 22f, 20f, col)
            }
            text(c, navLabel[i], 36f, y + 46f, 10.5f, col, bold, Paint.Align.CENTER)
        }
    }

    // ---------- ust zolaq ----------
    /** Iki merhelenin birlikde veziyyeti: gozleyir -> axtarilir -> qosulub, xetada YOX. */
    private fun pill(c: Canvas, x: Float, label: String, a: St, b: St): Float {
        val (word, col) = when {
            a == St.ERR || b == St.ERR -> "YOX" to Pal.red
            a == St.OK && b == St.OK -> "qoşulub" to Pal.green
            a != St.WAIT || b != St.WAIT -> "axtarılır" to Pal.amber
            else -> "gözləyir" to Pal.muted
        }
        val s = "$label $word"
        val w = textW(s, 11f, bold) + 28f
        rr(c, x, 18f, x + w, 46f, 9f, withAlpha(col, 0.12f))
        p.color = col; c.drawCircle(x + 11f, 32f, 3f, p)
        text(c, s, x + 19f, 36f, 11f, col, bold)
        return w
    }

    private fun drawHeader(c: Canvas) {
        val titleEnd: Float
        when (screen) {
            0 -> {
                titleEnd = 88f + text(c, "VAZ Panel", 88f, 40f, 22f, Pal.ink, bold)
                var x = titleEnd + 12f
                val st = snap.stages
                x += pill(c, x, "Telefon ↔ ELM327", st[0], st[1]) + 6f
                pill(c, x, "ELM327 ↔ ECU", st[2], st[3])
            }
            1 -> text(c, "Sensorlar", 88f, 40f, 22f, Pal.ink, bold)
            3 -> section.title(c)
            10 -> {
                text(c, "‹ Geri", 88f, 38f, 13f, Pal.green, bold)
                text(c, "Qənaətli sürət", 142f, 38f, 15f, Pal.ink, bold)
            }
            11 -> {
                text(c, "‹ Geri", 88f, 38f, 13f, Pal.green, bold)
                text(c, "Termostat və ventilyator", 142f, 38f, 15f, Pal.ink, bold)
            }
            8 -> text(c, "Servis", 88f, 40f, 22f, Pal.ink, bold)
            4 -> {
                text(c, "‹ Geri", 88f, 38f, 13f, Pal.green, bold)
                text(c, "Generator və akkumulyator", 142f, 38f, 15f, Pal.ink, bold)
            }
            5 -> {
                text(c, "‹ Geri", 88f, 38f, 13f, Pal.green, bold)
                text(c, "Yanacaq sərfiyyatı", 142f, 38f, 15f, Pal.ink, bold)
            }
            6 -> {
                text(c, "‹ Geri", 88f, 38f, 13f, Pal.green, bold)
                text(c, "Yanacaq qarışığı", 142f, 38f, 15f, Pal.ink, bold)
            }
            7 -> {
                text(c, "‹ Geri", 88f, 38f, 13f, Pal.green, bold)
                text(c, "Boş gediş", 142f, 38f, 15f, Pal.ink, bold)
            }
            else -> {
                titleEnd = 88f + text(c, "Diaqnostika", 88f, 40f, 22f, Pal.ink, bold)
                val sub = listOf(snap.device, snap.elm, snap.proto).filter { it.isNotBlank() }.joinToString(" · ")
                text(c, fit(sub, 11.5f, 270f, med), titleEnd + 14f, 39f, 11.5f, Pal.muted, med)
            }
        }
        // sag terefde duyme
        val label = if (screen == 2) "Xətaları sil" else if (screen == 8) "Odometr yaz" else "Adapter"
        val bw = textW(label, 13f, bold) + 30f
        btn.set(832f - bw, 16f, 832f, 48f)
        rr(c, btn.left, btn.top, btn.right, btn.bottom, 10f, android.graphics.Color.rgb(28, 32, 38))
        val hot = conOpen && label == "Adapter"
        p.style = Paint.Style.STROKE; p.strokeWidth = if (hot) 1.6f else 1f; p.color = if (hot) Pal.amber else Pal.line
        c.drawRoundRect(btn, 10f, 10f, p)
        text(c, label, btn.centerX(), 37f, 13f, Pal.ink, bold, Paint.Align.CENTER)

        // trip yazilirsa: status evezine yazma ekranina qayidis
        val rec = host.recorder.trip
        if (rec != null) {
            val s = if (rec.paused) "● Fasilə ›" else "● ${ride.elapsed(rec, System.currentTimeMillis())} ›"
            val w = textW(s, 13f, bold) + 24f
            rideBtn.set(btn.left - 10f - w, 16f, btn.left - 10f, 48f)
            val col = if (rec.paused) Pal.amber else Pal.green
            rr(c, rideBtn.left, rideBtn.top, rideBtn.right, rideBtn.bottom, 10f, withAlpha(col, 0.18f))
            text(c, s, rideBtn.centerX(), 37f, 13f, col, bold, Paint.Align.CENTER)
            return
        }
        // CANLI + vaxt
        val (word, col) = when {
            obdOff -> "OBD söndürülüb" to Pal.muted
            snap.ecu == Link.OK -> (if (snap.demo) "CANLI · DEMO" else "CANLI") to Pal.green
            snap.phone != Link.NO || snap.ecu != Link.NO || snap.stages.any { it == St.RUN } -> "QOŞULUR" to Pal.amber
            else -> "QOŞULMAYIB" to Pal.red
        }
        val time = if (lastSnapAt == 0L) "--:--:--" else hms.format(Date(lastSnapAt))
        val tw = textW(time, 12.5f, med)
        val ww = textW(word, 11.5f, med)
        var x = btn.left - 14f - tw
        text(c, time, x, 37f, 12.5f, Pal.ink, med)
        x -= ww + 8f
        text(c, word, x, 37f, 11.5f, Pal.muted, med)
        val blink = if (reduce || snap.ecu != Link.OK) 1f else 0.35f + 0.65f * Icons.blink(t, 1.4f)
        p.style = Paint.Style.FILL; p.color = withAlpha(col, blink)
        c.drawCircle(x - 9f, 33f, 4f, p)
    }

    // ================= 1. Panel =================
    private fun tempStops(): List<Pair<Float, Int>> {
        val f = health.fanC.toFloat()
        return listOf(70f to android.graphics.Color.rgb(37, 99, 235), 82f to android.graphics.Color.rgb(125, 211, 252),
            87f to Pal.green, f + 3f to Pal.green, f + 5f to Pal.amber, f + 9f to Pal.red)
    }

    private inline fun metric(
        c: Canvas, x: Float, y: Float, w: Float, h: Float, col: Int, label: String,
        value: String, valueCol: Int, unit: String, barF: Float, barCol: Int, icon: (Float, Float) -> Unit,
    ) {
        card(c, x, y, x + w, y + h)
        val ts = 46f
        tile(c, x + 14f, y + h / 2 - ts / 2, ts, col)
        icon(x + 14f + ts / 2, y + h / 2)
        val tx = x + 74f
        val avail = x + w - 14f - tx
        val lines = wrap(label, 11.5f, avail)
        val blockH = lines.size * 14f + 30f + 12f
        val top = y + (h - blockH) / 2
        for ((i, l) in lines.withIndex()) text(c, l, tx, top + 11f + i * 14f, 11.5f, soft, reg)
        val vb = top + lines.size * 14f + 27f
        val vw = text(c, value, tx, vb, 27f, valueCol, bold)
        text(c, unit, tx + vw + 5f, vb, 11.5f, Pal.muted, reg)
        bar(c, tx, vb + 10f, avail, barF, barCol)
    }

    private fun gauge(
        c: Canvas, cx: Float, cy: Float, r: Float, fr: Float, col: Int,
        labels: List<String>, redFrom: Float, value: String, unit: String,
    ) {
        val f = fr.coerceIn(0f, 1f)
        rf.set(cx - r, cy - r, cx + r, cy + r)
        p.style = Paint.Style.STROKE; p.strokeWidth = 9f; p.strokeCap = Paint.Cap.ROUND
        p.color = Pal.track; c.drawArc(rf, 150f, 240f, false, p)
        if (redFrom < 1f) {
            p.strokeCap = Paint.Cap.BUTT; p.color = withAlpha(Pal.red, 0.35f)
            c.drawArc(rf, 150f + 240f * redFrom, 240f * (1f - redFrom), false, p)
            p.strokeCap = Paint.Cap.ROUND
        }
        if (f > 0.004f) { p.color = col; c.drawArc(rf, 150f, 240f * f, false, p) }
        val n = labels.size
        for ((i, l) in labels.withIndex()) {
            val a = Math.toRadians((150.0 + 240.0 * i / (n - 1)))
            val lr = r - 20f
            val lc = if (i.toFloat() / (n - 1) >= redFrom - 0.001f && redFrom < 1f) Pal.red else Pal.dim
            text(c, l, cx + (cos(a) * lr).toFloat(), cy + (sin(a) * lr).toFloat() + 4f, 10.5f, lc, med, Paint.Align.CENTER)
        }
        val a = Math.toRadians(150.0 + 240.0 * f)
        p.strokeWidth = 6f; p.color = col
        c.drawLine(
            cx + (cos(a) * r * 0.58f).toFloat(), cy + (sin(a) * r * 0.58f).toFloat(),
            cx + (cos(a) * (r + 5f)).toFloat(), cy + (sin(a) * (r + 5f)).toFloat(), p,
        )
        p.strokeCap = Paint.Cap.BUTT
        text(c, value, cx, cy + 11f, 31f, col, bold, Paint.Align.CENTER)
        text(c, unit, cx, cy + 28f, 10.5f, Pal.muted, reg, Paint.Align.CENTER)
    }

    private fun drawPanel(c: Canvas) {
        val lx = 84f; val cw = 182f; val ch = 99f
        val rows = floatArrayOf(62f, 170.5f, 279f)

        // muherrik temperaturu
        val tv = temp.v
        val tc = if (has("05")) colorScale(tv, tempStops()) else Pal.dim
        val th0 = health.thermo.verdict
        metric(c, lx, rows[0], cw, ch, tc, if (th0.level >= 1) "${th0.title} ›" else "Temperatur ›",
            if (has("05")) f(tv, 0) else "--", if (has("05")) tc else Pal.dim, "°C", tv / 110f, tc) { x, y ->
            ic.thermometer(c, x, y, 28f, tv / 110f, tc, fr(pHeat))
        }
        // drossel
        val th = thr.v.coerceIn(0f, 100f)
        metric(c, lx, rows[1], cw, ch, Pal.green, "Drossel",
            if (has("11")) f(th, 0) else "--", if (has("11")) Pal.ink else Pal.dim,
            "% · ${f(th * 0.9f, 0)}°", th / 100f, Pal.green) { x, y ->
            ic.throttle(c, x, y, 28f, th * 0.9f, th / 100f, Pal.green, fr(pAir))
        }
        // yuklenme
        val ld = load.v.coerceIn(0f, 100f)
        val lit = 1 + (if (ld > 25) 1 else 0) + (if (ld > 50) 1 else 0) + (if (ld > 75) 1 else 0)
        metric(c, lx, rows[2], cw, ch, Pal.purple, "Yüklənmə",
            if (has("04")) f(ld, 0) else "--", if (has("04")) Pal.ink else Pal.dim, "%", ld / 100f, Pal.purple) { x, y ->
            ic.load(c, x, y, 28f, if (has("04")) lit else 0, Pal.purple)
        }

        // orta kart: dovr sayi + suret
        card(c, 276f, 62f, 640f, 378f)
        val r = rpm.v
        val rc = when {
            !has("0C") -> Pal.dim
            r < 4500f -> Pal.green
            r < 5000f -> mix(Pal.green, Pal.red, (r - 4500f) / 500f)
            else -> Pal.red
        }
        val h1 = 367f; val h2 = 549f
        tile(c, h1 - 76f, 104f, 32f, rc)
        ic.piston(c, h1 - 60f, 120f, 22f, rc, fr(pPiston))
        text(c, "Dövr sayı", h1 - 34f, 125f, 13.5f, soft, med)
        text(c, "›", h1 + 76f, 126f, 18f, Pal.muted, bold, Paint.Align.RIGHT)
        gauge(c, h1, 222f, 66f, r / 7000f, rc, listOf("0", "1", "2", "3", "4", "5", "6", "7"), 5f / 7f,
            if (has("0C")) f(r, 0) else "--", "dövr/dəq")
        bar(c, h1 - 76f, 300f, 152f, r / 7000f, rc)
        val st = when { r >= 5000f -> "Qırmızı zona"; r >= 4500f -> "Yüksək dövr"; else -> "Normal" }
        // tarixcede bos gedis problemi varsa, adi "Normal" yazisinin yerinde gorunur
        val iv = health.idle.verdict
        if (iv.level >= 1 && r < 4500f) text(c, fit(iv.title, 12.5f, 160f, bold), h1 - 76f, 323f, 12.5f, levelCol(iv.level), bold)
        else text(c, if (has("0C")) st else "Məlumat yoxdur", h1 - 76f, 323f, 12.5f, rc, bold)

        val byGps = !obdSpeed() && System.currentTimeMillis() - gpsKmhAt < 5000
        val hasSpd = byGps || has("0D")
        val sv = if (byGps) gpsKmh else spd.v.coerceAtLeast(0f)
        tile(c, h2 - 76f, 104f, 32f, Pal.blue)
        ic.speedo(c, h2 - 60f, 120f, 22f, Pal.blue, -80f + 160f * (sv / 200f).coerceIn(0f, 1f), fr(pRoad))
        text(c, "Sürət", h2 - 34f, 125f, 13.5f, soft, med)
        gauge(c, h2, 222f, 66f, sv / 200f, if (hasSpd) Pal.blue else Pal.dim,
            listOf("0", "40", "80", "120", "160", "200"), 1f, if (hasSpd) f(sv, 0) else "--", if (byGps) "km/s · GPS" else "km/s")
        bar(c, h2 - 76f, 300f, 152f, sv / 200f, Pal.blue)
        val eb = health.eco.best
        if (eb != null) text(c, "Qənaətli: ${eb.range}", h2 - 76f, 323f, 12.5f, Pal.green, bold)
        else {
            val mw = text(c, "Maks: ", h2 - 76f, 323f, 12.5f, Pal.muted, med)
            text(c, "${f(maxSpd, 0)} km/s", h2 - 76f + mw, 323f, 12.5f, Pal.ink, bold)
        }
        text(c, "›", h2 + 76f, 126f, 18f, Pal.muted, bold, Paint.Align.RIGHT)

        // trip zolagi
        val rec = host.recorder
        val tr = rec.trip
        val now = System.currentTimeMillis()
        val tcol = if (tr == null) Pal.green else if (rec.linked && !tr.paused) Pal.blue else Pal.amber
        rr(c, tripBtn.left, tripBtn.top, tripBtn.right, tripBtn.bottom, 9f, withAlpha(tcol, 0.13f))
        val tl = if (tr == null) "Trip başlat" else {
            val sec = (((if (tr.paused) tr.pauseAt else now.toDouble()) - tr.start - tr.pausedMs) / 1000).toLong()
            (if (tr.taxi) String.format(Locale.US, "Taksi · %.1f km · %d:%02d:%02d", rec.kmNow(now), sec / 3600, sec % 3600 / 60, sec % 60)
            else String.format(Locale.US, "Trip · %.1f km · %d:%02d:%02d · %.2f L", rec.kmNow(now), sec / 3600, sec % 3600 / 60, sec % 60, tr.avg?.let { it * maxOf(rec.kmNow(now), tr.km) / 100 } ?: tr.liters)) +
                (if (tr.paused) " · fasilə" else if (rec.linked) "" else " · adaptersiz")
        }
        text(c, fit(tl, 12.5f, 320f, bold), tripBtn.centerX(), tripBtn.centerY() + 4.5f, 12.5f, tcol, bold, Paint.Align.CENTER)

        // sag sutun
        generatorCard(c)
        fuelCard(c)
    }

    // ---------- Generator: Paneldeki xulase karti ----------
    private fun genStatus() = voltStatus(voltNow, if (snap.ecu == Link.OK) snap.values["0C"] else null, voltAlert, health.history)

    private fun levelCol(level: Int) = when (level) { 0 -> Pal.green; 1 -> Pal.amber; 2 -> Pal.red; else -> Pal.dim }

    private fun generatorCard(c: Canvas) {
        val s = genStatus()
        val col = levelCol(s.level)
        val r = genCard
        val vf = (volt.v - 11f) / 4f
        card(c, r.left, r.top, r.right, r.bottom)
        tile(c, r.left + 14f, r.centerY() - 23f, 46f, col)
        ic.battery(c, r.left + 37f, r.centerY(), 28f, vf, col, if (!live) 1f else Icons.blink(ta, 1.2f))
        val x = r.left + 74f
        text(c, "Generator", x, r.top + 26f, 11.5f, soft, reg)
        text(c, "›", r.right - 16f, r.top + 27f, 17f, Pal.muted, bold, Paint.Align.RIGHT)
        val w = text(c, if (hasVolt) f(volt.v, 1) else "--", x, r.top + 58f, 27f, col, bold)
        text(c, "V", x + w + 5f, r.top + 58f, 11.5f, Pal.muted, reg)
        text(c, fit(s.short, 11.5f, r.right - 10f - x, bold), x, r.top + 80f, 11.5f, col, bold)
    }

    // ================= 4. Generator sehifesi =================
    private fun drawGenerator(c: Canvas) {
        val s = genStatus()
        val col = levelCol(s.level)
        val h = health.history

        card(c, 84f, 62f, 344f, 378f)
        text(c, "İndi", 100f, 86f, 11.5f, Pal.muted)
        val w = text(c, voltNow?.let { f(it.toFloat(), 1) } ?: "--", 100f, 128f, 36f, col, bold)
        text(c, "V", 106f + w, 128f, 13f, Pal.muted)
        text(c, s.short, 100f, 152f, 13f, col, bold)
        text(c, "İşə salmazdan əvvəl (sakit)", 100f, 190f, 11f, Pal.muted)
        val rest = health.restVolt?.let { "${f(it.toFloat(), 1)} V · ${dateLabel(health.restAt)}" } ?: "hələ ölçülməyib"
        text(c, fit(rest, 13f, 228f, bold), 100f, 209f, 13f, if (health.restVolt != null) Pal.ink else Pal.dim, bold)
        text(c, "Xəbərdarlıq həddi (30 saniyə)", 100f, 238f, 11f, Pal.muted)
        text(c, "13.0 V-dan aşağı, 15.0 V-dan yuxarı", 100f, 257f, 12f, Pal.ink, bold)
        text(c, "Multimetr düzəlişi", 100f, 286f, 11f, Pal.muted)
        val off = health.offset
        text(c, if (off == 0.0) "edilməyib" else String.format(Locale.US, "%+.1f V", off), 100f, 305f, 13f, if (off == 0.0) Pal.dim else Pal.green, bold)
        rr(c, calBtn.left, calBtn.top, calBtn.right, calBtn.bottom, 10f, withAlpha(Pal.green, 0.18f))
        text(c, "Multimetrlə kalibrlə", calBtn.centerX(), calBtn.centerY() + 5f, 13f, Pal.green, bold, Paint.Align.CENTER)

        card(c, 354f, 62f, 832f, 378f)
        text(c, "Gedişlər üzrə tipik gərginlik", 372f, 86f, 13.5f, Pal.ink, bold)
        val base = h.baseline
        val recent = h.recent
        val cells = listOf(
            "Normal səviyyə" to (base?.let { String.format(Locale.US, "%.1f V", it) } ?: "öyrənilir ${h.learned}/${VoltHistory.BASE}"),
            "Son 3 gediş" to (recent?.let { String.format(Locale.US, "%.1f V", it) } ?: "--"),
            "Fərq" to (if (base != null && recent != null) String.format(Locale.US, "%+.1f V", recent - base) else "--"),
        )
        for ((i, e) in cells.withIndex()) {
            val x = 372f + i * 152f
            text(c, e.first, x, 110f, 10.5f, Pal.muted)
            text(c, e.second, x, 130f, 15f, if (i == 2 && h.dropped) Pal.amber else Pal.ink, bold)
        }
        val shown = h.trips.takeLast(20)
        if (shown.isEmpty()) {
            text(c, "Hələ uyğun gediş yoxdur", 593f, 222f, 13f, Pal.dim, med, Paint.Align.CENTER)
        } else {
            val lo = min(12.8, shown.minOf { it.volt } - 0.2)
            val hi = max(15.0, shown.maxOf { it.volt } + 0.2)
            fun yOf(v: Double) = (306 - (v - lo) / (hi - lo) * 140).toFloat()
            fun xOf(i: Int) = if (shown.size == 1) 610f else 412f + 400f * i / (shown.size - 1)
            text(c, f(hi.toFloat(), 1), 402f, 170f, 10f, Pal.dim, mono, Paint.Align.RIGHT)
            text(c, f(lo.toFloat(), 1), 402f, 309f, 10f, Pal.dim, mono, Paint.Align.RIGHT)
            p.style = Paint.Style.FILL
            if (base != null) {
                p.color = Pal.muted; c.drawRect(412f, yOf(base), 812f, yOf(base) + 1f, p)
                p.color = Pal.amber; c.drawRect(412f, yOf(base - VoltHistory.DROP), 812f, yOf(base - VoltHistory.DROP) + 1f, p)
                text(c, "boz: normal · sarı: diqqət həddi", 812f, 322f, 10f, Pal.dim, reg, Paint.Align.RIGHT)
            }
            p.style = Paint.Style.STROKE; p.strokeWidth = 2f; p.color = Pal.green
            for (i in 1 until shown.size) c.drawLine(xOf(i - 1), yOf(shown[i - 1].volt), xOf(i), yOf(shown[i].volt), p)
            p.style = Paint.Style.FILL
            for ((i, t) in shown.withIndex()) c.drawCircle(xOf(i), yOf(t.volt), 3.5f, p)
        }
        for ((i, l) in wrap(s.advice, 12f, 444f).withIndex()) text(c, l, 372f, 346f + i * 17f, 12f, col, med)
    }

    // ---------- Serfiyyat: Paneldeki xulase karti ----------
    private fun moving() = has("0D") && spd.v > 3 && hasL100

    private fun fuelCard(c: Canvas) {
        val g = health.fuel.main
        val col = levelCol(g?.level ?: -1)
        val r = fuelCardR
        card(c, r.left, r.top, r.right, r.bottom)
        tile(c, r.left + 14f, r.top + 14f, 46f, Pal.amber)
        ic.drop(c, r.left + 37f, r.top + 37f, 28f, Pal.amber, fr(pDrop))
        text(c, "Sərfiyyat", r.left + 74f, r.top + 42f, 11.5f, soft, reg)
        text(c, "›", r.right - 16f, r.top + 43f, 17f, Pal.muted, bold, Paint.Align.RIGHT)
        val x = r.left + 14f
        val value = if (moving()) f(l100.v, 1) else if (has("10")) f(lph.v, 2) else "--"
        val w = text(c, value, x, r.top + 102f, 34f, if (has("10")) Pal.ink else Pal.dim, bold)
        text(c, if (moving()) "L/100 km" else "L/saat", x + w + 6f, r.top + 102f, 11.5f, Pal.muted, reg)
        bar(c, x, r.top + 116f, r.width() - 28f, if (moving()) l100.v / 20f else lph.v / 8f, Pal.amber)
        text(c, fit(g?.short ?: "Gediş yoxdur", 15f, r.width() - 28f, bold), x, r.top + 150f, 15f, col, bold)
        if (g != null) {
            text(c, fit("${g.group.title} · son gedişlər", 11f, r.width() - 28f), x, r.top + 169f, 11f, Pal.muted, reg)
            val b = g.baseline
            if (b != null) text(c, "Normal: ${String.format(Locale.US, "%.1f", b)} L/100", x, r.top + 186f, 11f, Pal.muted, reg)
        }
    }

    // ================= 5. Serfiyyat sehifesi =================
    private fun selectedGroup(): FuelGroupStats {
        val h = health.fuel
        return h.groups.firstOrNull { it.group == fuelSel } ?: h.main ?: h.groups[0]
    }

    private fun drawFuel(c: Canvas) {
        val g = selectedGroup()
        val col = levelCol(g.level)

        card(c, 84f, 62f, 344f, 378f)
        text(c, "İndi", 100f, 86f, 11.5f, Pal.muted)
        val value = if (moving()) f(l100.v, 1) else if (has("10")) f(lph.v, 2) else "--"
        val w = text(c, value, 100f, 126f, 34f, if (has("10")) Pal.ink else Pal.dim, bold)
        text(c, if (moving()) "L/100 km" else "L/saat", 106f + w, 126f, 12f, Pal.muted)
        if (moving()) text(c, "${f(lph.v, 2)} L/saat", 100f, 147f, 11.5f, Pal.muted)
        text(c, fit(g.short, 15f, 228f, bold), 100f, 180f, 15f, col, bold)
        var y = 204f
        for (a in health.fuel.advice(g)) {
            for (l in wrap(a, 11.5f, 228f)) { text(c, l, 100f, y, 11.5f, Pal.ink, reg); y += 15f }
            y += 4f
        }
        if (g.causes.isNotEmpty()) {
            y += 6f
            text(c, "Nəzərə alın (təbii artıra bilər):", 100f, y, 10.5f, Pal.amber, bold); y += 16f
            for (a in g.causes) {
                for (l in wrap(a, 10.5f, 228f)) { text(c, l, 100f, y, 10.5f, soft, reg); y += 13.5f }
                y += 2f
            }
        }

        card(c, 354f, 62f, 832f, 378f)
        for ((i, s) in health.fuel.groups.withIndex()) {
            val x = 366f + i * 154f
            val on = s.group == g.group
            rr(c, x, 74f, x + 146f, 100f, 8f, if (on) withAlpha(Pal.green, 0.18f) else android.graphics.Color.rgb(28, 32, 38))
            text(c, "${s.group.title} · ${s.trips.size}", x + 73f, 91f, 12f, if (on) Pal.green else if (s.level >= 1) levelCol(s.level) else soft, bold, Paint.Align.CENTER)
        }
        fun l(x: Double?) = x?.let { String.format(Locale.US, "%.1f L", it) } ?: "--"
        val cells = listOf(
            "Normal (ilk 10)" to l(g.baseline),
            "Son 5 gediş" to l(g.recent),
            "Fərq" to (g.change?.let { String.format(Locale.US, "%+.0f%%", it) } ?: "--"),
        )
        for ((i, e) in cells.withIndex()) {
            val x = 372f + i * 152f
            text(c, e.first, x, 122f, 10.5f, Pal.muted)
            text(c, e.second, x, 142f, 15f, if (i == 2 && g.level >= 0) col else Pal.ink, bold)
        }
        text(c, "Orta sürət: ${g.group.range} · L/100 km", 372f, 162f, 10.5f, Pal.dim)
        val shown = g.trips.takeLast(20)
        if (shown.isEmpty()) {
            text(c, "Bu qrupda hələ uyğun gediş yoxdur", 593f, 250f, 13f, Pal.dim, med, Paint.Align.CENTER)
            return
        }
        val vals = shown.map { it.liters / it.km * 100 }
        val base = g.baseline
        val lo = max(0.0, min(vals.min(), base ?: vals.min()) - 1)
        val hi = max(vals.max(), (base ?: vals.max()) * 1.2) + 1
        fun yOf(v: Double) = (332 - (v - lo) / (hi - lo) * 152).toFloat()
        fun xOf(i: Int) = if (shown.size == 1) 610f else 412f + 400f * i / (shown.size - 1)
        text(c, f(hi.toFloat(), 1), 402f, 184f, 10f, Pal.dim, mono, Paint.Align.RIGHT)
        text(c, f(lo.toFloat(), 1), 402f, 335f, 10f, Pal.dim, mono, Paint.Align.RIGHT)
        p.style = Paint.Style.FILL
        if (base != null) {
            for ((k0, lc) in listOf(1.0 to Pal.muted, 1.1 to Pal.amber, 1.2 to Pal.red)) {
                p.color = lc; c.drawRect(412f, yOf(base * k0), 812f, yOf(base * k0) + 1f, p)
            }
            text(c, "boz: normal · sarı: +10% · qırmızı: +20%", 812f, 362f, 10f, Pal.dim, reg, Paint.Align.RIGHT)
        }
        p.style = Paint.Style.STROKE; p.strokeWidth = 2f; p.color = Pal.blue
        for (i in 1 until shown.size) c.drawLine(xOf(i - 1), yOf(vals[i - 1]), xOf(i), yOf(vals[i]), p)
        p.style = Paint.Style.FILL
        for (i in shown.indices) c.drawCircle(xOf(i), yOf(vals[i]), 3.5f, p)
    }

    // ================= 2. Sensorlar =================
    private inline fun sensorCard(
        c: Canvas, x: Float, y: Float, w: Float, h: Float, col: Int, label: String, sub: String?,
        value: String, ok: Boolean, unit: String, badge: Pair<String, Int>?, icon: (Float, Float) -> Unit,
    ) {
        card(c, x, y, x + w, y + h)
        tile(c, x + 16f, y + 16f, 48f, col)
        icon(x + 40f, y + 40f)
        if (badge != null) {
            val bw = textW(badge.first, 11f, bold) + 18f
            rr(c, x + w - 16f - bw, y + 28f, x + w - 16f, y + 50f, 7f, withAlpha(badge.second, 0.15f))
            text(c, badge.first, x + w - 16f - bw / 2, y + 43f, 11f, badge.second, bold, Paint.Align.CENTER)
        }
        val lw = text(c, label, x + 16f, y + 90f, 12f, soft, med)
        if (sub != null) text(c, fit(" · $sub", 11f, w - 32f - lw), x + 16f + lw, y + 90f, 11f, Pal.dim, reg)
        text(c, value, x + 16f, y + 124f, 31f, if (ok) Pal.ink else Pal.dim, bold)
        text(c, unit, x + 16f, y + 143f, 11.5f, Pal.muted, reg)
    }

    private fun drawSensors(c: Canvas) {
        val w = (748f - 30f) / 4f
        val h = 153f
        fun cx(i: Int) = 84f + i * (w + 10f)
        val y0 = 62f; val y1 = 225f

        val m = maf.v
        sensorCard(c, cx(0), y0, w, h, Pal.blue, "Hava sərfi", null, if (has("10")) f(m, 2) else "--", has("10"), "q/san", null) { x, y ->
            ic.fan(c, x, y, 30f, Pal.blue, fanRot)
        }
        val flash = if (!live) 1f else max(0f, 1f - fr(pSpark) * 4f)
        sensorCard(c, cx(1), y0, w, h, Pal.yellow, "Alovlanma bucağı", null, if (has("0E")) f(adv.v, 1) else "--", has("0E"), "° (dərəcə)", null) { x, y ->
            ic.sparkPlug(c, x, y, 30f, Pal.yellow, if (rpm.v > 200) flash else 0f)
        }
        val l1 = lam1.v
        val rich = l1 > 0.45f
        sensorCard(c, cx(2), y0, w, h, Pal.purple, "Lyambda 1", "kat. əvvəl", if (has("14")) f(l1, 2) else "--", has("14"), "V",
            if (has("14")) (if (rich) "Zəngin" to Pal.orange else "Kasıb" to Pal.blue) else null) { x, y ->
            ic.wave(c, x, y, 30f, Pal.purple, fr(pWave1), 3f, 7f, (l1 - 0.1f) / 0.8f)
        }
        val l2 = lam2.v
        sensorCard(c, cx(3), y0, w, h, Pal.purple, "Lyambda 2", "kat. sonra", if (has("15")) f(l2, 2) else "--", has("15"), "V", null) { x, y ->
            ic.wave(c, x, y, 30f, Pal.purple, fr(pWave2), 1.2f, 14f, (l2 - 0.1f) / 0.8f)
        }
        mixCard(c)
        val ia = iat.v
        sensorCard(c, cx(2), y1, w, h, Pal.blue, "Daxil olan hava", null, if (has("0F")) f(ia, 0) else "--", has("0F"), "°C", null) { x, y ->
            ic.intake(c, x, y, 30f, ia / 80f, Pal.orange, fr(pIat), Pal.blue)
        }
        val up = if (upBase < 0) -1f else upBase + (if (!live) 0f else (System.currentTimeMillis() - upAt) / 1000f)
        val ut = if (up < 0) "--" else { val sec = up.toInt(); String.format(Locale.US, "%d:%02d", sec / 60, sec % 60) }
        sensorCard(c, cx(3), y1, w, h, Pal.green, "İşləmə vaxtı", null, ut, up >= 0, "dəq:san", null) { x, y ->
            ic.stopwatch(c, x, y, 30f, Pal.green, if (up < 0) 0f else up.toInt() * 6f)
        }
    }

    // ---------- Yanacaq qarisigi: Sensorlar sehifesindeki birlesmis kart ----------
    private fun signed(x: Float) = String.format(Locale.US, "%+.1f", x)
    private fun mixNow() = stft.v + (if (has("07")) ltft.v else 0f)

    /** Canli veziyyet; tarixce xeberdarligi ondan ustundur. */
    private fun mixStatus(): Pair<String, Int> {
        val v = health.mix.verdict
        if (v.level >= 1) return v.title to levelCol(v.level)
        if (!has("06")) return "Məlumat yoxdur" to Pal.dim
        if ((snap.values["05"] ?: 0.0) <= 70) return "Mühərrik hələ isinməyib" to Pal.muted
        if (snap.fuelSys?.startsWith("qapalı") == false) return "Açıq dövrə" to Pal.muted
        val x = mixNow()
        return when {
            x >= MIX_WARN -> "İndi kasıbdır" to Pal.amber
            x <= -MIX_WARN -> "İndi zəngindir" to Pal.amber
            else -> "Normal" to Pal.green
        }
    }

    private fun mixSplit() = "Qısa ${signed(stft.v)} · Uzun ${if (has("07")) signed(ltft.v) else "--"}"

    private fun mixCard(c: Canvas) {
        val r = mixCardR
        card(c, r.left, r.top, r.right, r.bottom)
        tile(c, r.left + 16f, r.top + 16f, 48f, Pal.teal)
        ic.trimShort(c, r.left + 40f, r.top + 40f, 30f, Pal.teal, mixNow())
        text(c, "Yanacaq qarışığı", r.left + 76f, r.top + 36f, 13f, soft, med)
        text(c, "›", r.right - 16f, r.top + 37f, 18f, Pal.muted, bold, Paint.Align.RIGHT)
        val (word, col) = mixStatus()
        text(c, fit(word, 12.5f, r.width() - 92f, bold), r.left + 76f, r.top + 57f, 12.5f, col, bold)
        val w = text(c, if (has("06")) signed(mixNow()) else "--", r.left + 16f, r.top + 118f, 34f, if (has("06")) Pal.ink else Pal.dim, bold)
        text(c, "% (cəm)", r.left + 22f + w, r.top + 118f, 11.5f, Pal.muted, reg)
        text(c, if (has("06")) mixSplit() else "--", r.left + 16f, r.top + 141f, 11.5f, Pal.muted, reg)
    }

    // ================= 6. Yanacaq qarisigi sehifesi =================
    private fun drawMix(c: Canvas) {
        val v = health.mix.verdict
        val col = levelCol(v.level)
        card(c, 84f, 62f, 344f, 378f)
        text(c, "İndi (qısa + uzun)", 100f, 86f, 11.5f, Pal.muted)
        val w = text(c, if (has("06")) signed(mixNow()) else "--", 100f, 126f, 34f, if (has("06")) Pal.ink else Pal.dim, bold)
        text(c, "%", 106f + w, 126f, 13f, Pal.muted)
        if (has("06")) text(c, mixSplit(), 100f, 147f, 11.5f, Pal.muted)
        val (word, wc) = mixStatus()
        if (v.level < 1) text(c, fit("İndi: $word", 11.5f, 228f, med), 100f, 165f, 11.5f, wc, med)
        text(c, "Gedişlər üzrə", 100f, 196f, 11f, Pal.muted)
        text(c, fit(v.title, 15f, 228f, bold), 100f, 216f, 15f, col, bold)
        var y = 240f
        for (a in v.advice) {
            for (l in wrap(a, 11.5f, 228f)) { text(c, l, 100f, y, 11.5f, Pal.ink, reg); y += 15f }
            y += 5f
        }
        text(c, "+ kasıb · − zəngin", 100f, 362f, 10.5f, Pal.dim)

        card(c, 354f, 62f, 832f, 378f)
        mixChart(c, "Boş gedişdə", health.mix.trips.mapNotNull { it.idle }, health.mix.idle, 74f)
        mixChart(c, "Yüklənmədə", health.mix.trips.mapNotNull { it.load }, health.mix.load, 220f)
        text(c, "boz: sıfır · sarı: ±8% · qırmızı: ±12%", 816f, 368f, 10f, Pal.dim, reg, Paint.Align.RIGHT)
    }

    private fun mixChart(c: Canvas, title: String, all: List<Double>, last: Double?, top: Float) {
        text(c, title, 372f, top + 13f, 12.5f, Pal.ink, bold)
        text(c, "son 3 gediş: " + (last?.let { signed(it.toFloat()) + "%" } ?: "--"), 814f, top + 13f, 12f,
            if (last == null) Pal.dim else levelCol(mixLevel(last)), bold, Paint.Align.RIGHT)
        val shown = all.takeLast(20)
        val y0 = top + 26f; val y1 = top + 126f
        val range = max(15.0, (shown.maxOfOrNull { kotlin.math.abs(it) } ?: 0.0) + 2)
        fun yOf(x: Double) = (y0 + (range - x) / (2 * range) * (y1 - y0)).toFloat()
        p.style = Paint.Style.FILL
        for ((lv, lc) in listOf(0.0 to Pal.muted, MIX_WARN to Pal.amber, -MIX_WARN to Pal.amber, MIX_BAD to Pal.red, -MIX_BAD to Pal.red)) {
            p.color = withAlpha(lc, if (lv == 0.0) 0.8f else 0.45f); c.drawRect(412f, yOf(lv), 812f, yOf(lv) + 1f, p)
        }
        text(c, String.format(Locale.US, "+%.0f", range), 402f, y0 + 8f, 10f, Pal.dim, mono, Paint.Align.RIGHT)
        text(c, "0", 402f, yOf(0.0) + 4f, 10f, Pal.dim, mono, Paint.Align.RIGHT)
        text(c, String.format(Locale.US, "-%.0f", range), 402f, y1, 10f, Pal.dim, mono, Paint.Align.RIGHT)
        if (shown.isEmpty()) {
            text(c, "Hələ uyğun gediş yoxdur", 612f, yOf(0.0) - 8f, 11.5f, Pal.dim, med, Paint.Align.CENTER)
            return
        }
        fun xOf(i: Int) = if (shown.size == 1) 610f else 412f + 400f * i / (shown.size - 1)
        p.style = Paint.Style.STROKE; p.strokeWidth = 2f; p.color = Pal.teal
        for (i in 1 until shown.size) c.drawLine(xOf(i - 1), yOf(shown[i - 1]), xOf(i), yOf(shown[i]), p)
        p.style = Paint.Style.FILL
        for (i in shown.indices) c.drawCircle(xOf(i), yOf(shown[i]), 3.5f, p)
    }

    // ================= 7. Bos gedis sehifesi =================
    private fun drawIdle(c: Canvas) {
        val h = health.idle
        val v = h.verdict
        val col = levelCol(v.level)
        card(c, 84f, 62f, 344f, 378f)
        text(c, "İndi", 100f, 86f, 11.5f, Pal.muted)
        val w = text(c, if (has("0C")) f(rpm.v, 0) else "--", 100f, 126f, 34f, if (has("0C")) Pal.ink else Pal.dim, bold)
        text(c, "dövr/dəq", 106f + w, 126f, 12f, Pal.muted)
        text(c, "Orta (son 3 gediş)", 100f, 154f, 10.5f, Pal.muted)
        text(c, h.mean?.let { f(it.toFloat(), 0) } ?: "--", 100f, 173f, 15f,
            h.mean?.let { levelCol(idleMeanLevel(it)) } ?: Pal.dim, bold)
        text(c, "Dalğalanma", 228f, 154f, 10.5f, Pal.muted)
        text(c, h.dev?.let { "±" + f(it.toFloat(), 0) } ?: "--", 228f, 173f, 15f,
            h.dev?.let { levelCol(idleDevLevel(it)) } ?: Pal.dim, bold)
        text(c, fit(v.title, 15f, 228f, bold), 100f, 212f, 15f, col, bold)
        var y = 236f
        for (a in v.advice) {
            for (l in wrap(a, 11.5f, 228f)) { text(c, l, 100f, y, 11.5f, Pal.ink, reg); y += 15f }
            y += 5f
        }

        card(c, 354f, 62f, 832f, 378f)
        val used = h.trips.filter { it.mean != null && it.dev != null }.takeLast(20)
        idleChart(c, "Dalğalanma (±dövr)", used.map { it.dev!! }, 0.0, max(200.0, (used.maxOfOrNull { it.dev!! } ?: 0.0) + 20),
            listOf(IDLE_WARN to Pal.amber, IDLE_BAD to Pal.red), 74f)
        idleChart(c, "Orta dövr", used.map { it.mean!! }, min(600.0, (used.minOfOrNull { it.mean!! } ?: 600.0) - 20),
            max(1100.0, (used.maxOfOrNull { it.mean!! } ?: 0.0) + 20), listOf(IDLE_LOW to Pal.amber, IDLE_HIGH to Pal.amber), 220f)
    }

    private fun idleChart(c: Canvas, title: String, shown: List<Double>, lo: Double, hi: Double, lines: List<Pair<Double, Int>>, top: Float) {
        text(c, title, 372f, top + 13f, 12.5f, Pal.ink, bold)
        val y0 = top + 26f; val y1 = top + 126f
        fun yOf(x: Double) = (y1 - (x - lo) / (hi - lo) * (y1 - y0)).toFloat()
        p.style = Paint.Style.FILL
        for ((lv, lc) in lines) {
            p.color = withAlpha(lc, 0.6f); c.drawRect(412f, yOf(lv), 812f, yOf(lv) + 1f, p)
            text(c, f(lv.toFloat(), 0), 402f, yOf(lv) + 4f, 10f, Pal.dim, mono, Paint.Align.RIGHT)
        }
        if (shown.isEmpty()) {
            text(c, "Hələ uyğun gediş yoxdur", 612f, (y0 + y1) / 2 + 4f, 11.5f, Pal.dim, med, Paint.Align.CENTER)
            return
        }
        fun xOf(i: Int) = if (shown.size == 1) 610f else 412f + 400f * i / (shown.size - 1)
        p.style = Paint.Style.STROKE; p.strokeWidth = 2f; p.color = Pal.purple
        for (i in 1 until shown.size) c.drawLine(xOf(i - 1), yOf(shown[i - 1]), xOf(i), yOf(shown[i]), p)
        p.style = Paint.Style.FILL
        for (i in shown.indices) c.drawCircle(xOf(i), yOf(shown[i]), 3.5f, p)
    }

    // ================= 10. Qenaetli suret =================
    private fun drawEco(c: Canvas) {
        val h = health.eco
        val best = h.best
        card(c, 84f, 62f, 344f, 378f)
        text(c, "Ən qənaətli sürət", 100f, 86f, 11.5f, Pal.muted)
        val w = text(c, best?.range ?: "--", 100f, 128f, 36f, if (best != null) Pal.green else Pal.dim, bold)
        text(c, "km/s", 106f + w, 128f, 13f, Pal.muted)
        var y = 156f
        fun para(s: String, col: Int, size: Float = 12f) {
            for (l in wrap(s, size, 228f)) { text(c, l, 100f, y, size, col, reg); y += size + 4f }
            y += 8f
        }
        if (best == null) para("Hələ məlumat azdır", Pal.ink)
        else {
            para("${String.format(Locale.US, "%.1f", best.l100)} L/100 km", Pal.ink, 15f)
            val o = h.other
            val save = h.saving
            if (o != null && save != null) para("${o.range} əvəzinə ${best.range} km/s ilə 100 km-də ${String.format(Locale.US, "%.1f", save)} L az yandırarsınız.", Pal.ink)
        }

        card(c, 354f, 62f, 832f, 378f)
        text(c, "Sürət aralığı üzrə sərfiyyat, L/100 km", 372f, 86f, 12.5f, Pal.ink, bold)
        val top = h.bins.mapNotNull { it.l100 }.maxOrNull() ?: 10.0
        for ((i, b) in h.bins.withIndex()) {
            val x = 368f + i * 51f
            val v = b.l100
            text(c, "${b.from}", x + 20f, 346f, 11f, if (b === best) Pal.green else soft, bold, Paint.Align.CENTER)
            if (v != null) {
                val bh = (v / top * 200).toFloat()
                rr(c, x + 4f, 328f - bh, x + 36f, 328f, 6f, if (b === best) Pal.green else withAlpha(Pal.blue, 0.75f))
                text(c, String.format(Locale.US, "%.1f", v), x + 20f, 321f - bh, 11.5f, Pal.ink, bold, Paint.Align.CENTER)
            } else {
                rr(c, x + 4f, 320f, x + 36f, 328f, 3f, android.graphics.Color.rgb(28, 32, 38))
                if (b.sec > 0) text(c, "${(b.sec / 60).toInt()}/5", x + 20f, 312f, 10f, Pal.dim, reg, Paint.Align.CENTER)
            }
        }
        text(c, "Aralığın başlanğıcı, km/s · \"2/5\": toplanan dəqiqə", 372f, 368f, 10f, Pal.dim)
    }

    // ================= 11. Termostat ve ventilyator =================
    private fun drawThermo(c: Canvas) {
        val h = health.thermo
        val v = h.verdict
        val col = levelCol(v.level)
        card(c, 84f, 62f, 344f, 378f)
        text(c, "İndi", 100f, 86f, 11.5f, Pal.muted)
        val tc = if (has("05")) colorScale(temp.v, tempStops()) else Pal.dim
        val w = text(c, if (has("05")) f(temp.v, 0) else "--", 100f, 122f, 34f, tc, bold)
        text(c, "°C", 106f + w, 122f, 13f, Pal.muted)
        text(c, fit(v.title, 15f, 228f, bold), 100f, 152f, 15f, col, bold)
        var y = 174f
        for (a in v.advice) {
            for (l in wrap(a, 11.5f, 228f)) { text(c, l, 100f, y, 11.5f, Pal.ink, reg); y += 15f }
            y += 5f
        }
        if (has("05") && temp.v > health.fanC + 5) text(c, "Ventilyatoru yoxlayın!", 100f, 296f, 13f, Pal.red, bold)
        text(c, "Xəbərdarlıq: ${f((health.fanC + 5).toFloat(), 0)}°C-dən yuxarı 1 dəqiqə", 100f, 317f, 10.5f, Pal.dim)
        rr(c, fanBtn.left, fanBtn.top, fanBtn.right, fanBtn.bottom, 10f, withAlpha(Pal.green, 0.18f))
        text(c, "Ventilyator: ${f(health.fanC.toFloat(), 0)}°C ›", fanBtn.centerX(), fanBtn.centerY() + 4.5f, 13f, Pal.green, bold, Paint.Align.CENTER)

        card(c, 354f, 62f, 832f, 378f)
        text(c, "Soyuq başlanğıcda 85°C-yə çatma müddəti, dəqiqə", 372f, 86f, 12.5f, Pal.ink, bold)
        fun m(x: Double?) = x?.let { String.format(Locale.US, "%.1f dəq", it) } ?: "--"
        text(c, "Normal", 372f, 110f, 10.5f, Pal.muted); text(c, m(h.baseline), 372f, 130f, 15f, Pal.ink, bold)
        text(c, "Son 3 başlanğıc", 524f, 110f, 10.5f, Pal.muted); text(c, m(h.recent), 524f, 130f, 15f, col.takeIf { v.level >= 0 } ?: Pal.ink, bold)
        val shown = h.colds.filter { it.minutes != null }.takeLast(20).map { it.minutes!! }
        val hi = max(18.0, (shown.maxOrNull() ?: 0.0) + 2)
        fun yOf(x: Double) = (330 - x / hi * 170).toFloat()
        p.style = Paint.Style.FILL; p.color = withAlpha(Pal.amber, 0.6f)
        c.drawRect(412f, yOf(WARM_LIMIT_MIN), 812f, yOf(WARM_LIMIT_MIN) + 1f, p)
        text(c, "15", 402f, yOf(WARM_LIMIT_MIN) + 4f, 10f, Pal.dim, mono, Paint.Align.RIGHT)
        text(c, "0", 402f, 334f, 10f, Pal.dim, mono, Paint.Align.RIGHT)
        if (shown.isEmpty()) text(c, "Hələ soyuq başlanğıc yazılmayıb", 612f, 260f, 12f, Pal.dim, med, Paint.Align.CENTER)
        else {
            fun xOf(i: Int) = if (shown.size == 1) 610f else 412f + 400f * i / (shown.size - 1)
            p.style = Paint.Style.STROKE; p.strokeWidth = 2f; p.color = Pal.blue
            for (i in 1 until shown.size) c.drawLine(xOf(i - 1), yOf(shown[i - 1]), xOf(i), yOf(shown[i]), p)
            p.style = Paint.Style.FILL
            for (i in shown.indices) c.drawCircle(xOf(i), yOf(shown[i]), 3.5f, p)
        }
        val road = h.trips.lastOrNull { it.highway }
        val text2 = if (road == null) "Trassada soyuma: hələ yoxlanmayıb" else if (road.dropped) "Son trassa gedişində temperatur düşüb" else "Son trassa gedişində temperatur sabit qalıb"
        text(c, text2, 372f, 362f, 11.5f, if (road?.dropped == true) Pal.red else soft, med)
    }

    // ================= 3. Diaqnostika =================
    private fun diagRow(c: Canvas, x: Float, cy: Float, col: Int, label: String, value: String, valueCol: Int, icon: (Float, Float) -> Unit) {
        tile(c, x + 16f, cy - 22f, 44f, col)
        icon(x + 38f, cy)
        text(c, label, x + 74f, cy - 6f, 11.5f, Pal.muted, reg)
        text(c, fit(value, 15.5f, 250f, bold), x + 74f, cy + 15f, 15.5f, valueCol, bold)
    }

    private fun drawDiag(c: Canvas) {
        // sistem veziyyeti
        val x = 84f; val w = 368f
        card(c, x, 62f, x + w, 262f)
        val rowC = floatArrayOf(96f, 162f, 228f)
        p.style = Paint.Style.FILL; p.color = Pal.line
        c.drawRect(x + 16f, 129f, x + w - 16f, 130f, p)
        c.drawRect(x + 16f, 195f, x + w - 16f, 196f, p)

        val mil = snap.mil
        val milCol = when (mil) { true -> Pal.red; false -> Pal.dim; null -> Pal.dim }
        val breath = if (!live) 1f else 0.4f + 0.6f * Icons.pulse(ta, 3f)
        diagRow(c, x, rowC[0], milCol, "Check Engine (MIL)", when (mil) { true -> "Yanır"; false -> "Sönük"; null -> "bilinmir" },
            when (mil) { true -> Pal.red; false -> Pal.green; null -> Pal.dim }) { a, b -> ic.engine(c, a, b, 26f, milCol, breath) }
        if (mil != null) {
            val (bt, bc) = if (mil) "Diqqət" to Pal.red else "Normal" to Pal.green
            val bw = textW(bt, 11.5f, bold) + 20f
            rr(c, x + w - 16f - bw, rowC[0] - 13f, x + w - 16f, rowC[0] + 11f, 8f, withAlpha(bc, 0.14f))
            text(c, bt, x + w - 16f - bw / 2, rowC[0] + 3f, 11.5f, bc, bold, Paint.Align.CENTER)
        }

        val d = snap.dtcs
        val dc = if (d.isEmpty()) Pal.green else Pal.red
        val draw = if (!live) 1f else ((ta % 2.4f) / 1.2f).coerceAtMost(1f)
        diagRow(c, x, rowC[1], dc, "Xəta kodları (DTC)", if (d.isEmpty()) "Xəta kodu yoxdur" else d.joinToString(", "), dc) { a, b ->
            ic.shield(c, a, b, 26f, dc, draw)
        }
        text(c, d.size.toString(), x + w - 18f, rowC[1] + 7f, 18f, Pal.ink, bold, Paint.Align.RIGHT)

        val fs = snap.fuelSys?.replaceFirstChar { it.uppercase() } ?: "--"
        diagRow(c, x, rowC[2], Pal.purple, "Yanacaq sistemi", fs, if (snap.fuelSys != null) Pal.purple else Pal.dim) { a, b ->
            ic.cycle(c, a, b, 26f, Pal.purple, ta * 90f)
        }

        // MIL yanarken gedilen yol
        card(c, x, 272f, x + w, 378f)
        tile(c, x + 16f, 303f, 44f, Pal.amber)
        ic.road(c, x + 38f, 325f, 26f, Pal.amber, fr(pMilRoad))
        text(c, "MIL yanarkən gedilən yol", x + 74f, 314f, 11.5f, Pal.muted, reg)
        val md = snap.values["21"]
        val vw = text(c, md?.let { f(it.toFloat(), 0) } ?: "--", x + 74f, 343f, 27f, if (md != null) Pal.ink else Pal.dim, bold)
        text(c, "km", x + 74f + vw + 5f, 343f, 11.5f, Pal.muted, reg)

        // ECU
        val ex = 462f; val ew = 370f
        card(c, ex, 62f, ex + ew, 222f)
        tile(c, ex + 14f, 74f, 32f, Pal.blue)
        ic.chip(c, ex + 30f, 90f, 22f, Pal.blue, if (!live) 1f else Icons.pulse(ta, 1.6f))
        text(c, "ECU", ex + 56f, 95f, 14f, Pal.ink, bold)
        val id = snap.ecuId.firstOrNull()
        if (id != null) {
            if (id.startsWith("VIN: ")) {
                val vin = fit(id.removePrefix("VIN: "), 12.5f, 200f, mono)
                val vwd = textW(vin, 12.5f, mono)
                text(c, vin, ex + ew - 16f, 95f, 12.5f, Pal.ink, mono, Paint.Align.RIGHT)
                text(c, "VIN: ", ex + ew - 16f - vwd, 95f, 11.5f, Pal.muted, reg, Paint.Align.RIGHT)
            } else text(c, fit(id, 11.5f, 240f), ex + ew - 16f, 95f, 11.5f, Pal.muted, reg, Paint.Align.RIGHT)
        }
        text(c, "Dəstəklənən PID-lər", ex + 16f, 128f, 11.5f, Pal.muted, reg)
        val pids = snap.supported.split(" ").filter { it.length == 2 }
        var px = ex + 16f; var py = 136f
        if (pids.isEmpty()) text(c, "--", px, py + 14f, 12f, Pal.dim, mono)
        for (pid in pids) {
            if (px + 26f > ex + ew - 14f) { px = ex + 16f; py += 24f }
            if (py > 180f) break
            val on = pid == snap.lastPid
            rr(c, px, py, px + 26f, py + 19f, 5f, if (on) Pal.green else android.graphics.Color.rgb(30, 34, 40))
            text(c, pid, px + 13f, py + 13.5f, 10.5f, if (on) Pal.bg else soft, mono, Paint.Align.CENTER)
            px += 30f
        }
        ic.refresh(c, ex + 24f, 203f, 15f, Pal.green, ta * 120f)
        val lw = text(c, "Yenilənmə dövrü", ex + 38f, 207.5f, 11.5f, Pal.muted, reg)
        text(c, if (snap.cycleMs > 0) "${snap.cycleMs} ms" else "--", ex + 46f + lw, 207.5f, 13f, Pal.ink, bold)

        // jurnal
        card(c, ex, 232f, ex + ew, 378f)
        text(c, "Jurnal", ex + 16f, 254f, 11.5f, Pal.muted, reg)
        val lines = journal.takeLast(6)
        for ((i, l) in lines.withIndex()) text(c, fit(l, 10.5f, ew - 32f, mono), ex + 16f, 276f + i * 17f, 10.5f, Pal.ink, mono)
    }

    // ================= Qosulma konsolu (butun sehifelerde) =================
    private val stageNames = arrayOf("Bluetooth", "Adapter", "Protokol", "ECU")

    private fun lineColor(k: LK) = when (k) {
        LK.HEAD -> Pal.blue
        LK.INFO -> Pal.ink
        LK.CMD -> Pal.purple
        LK.RESP -> Pal.muted
        LK.OK -> Pal.green
        LK.WARN -> Pal.yellow
        LK.ERR -> Pal.red
    }

    private fun smallBtn(c: Canvas, r: RectF, label: String) {
        rr(c, r.left, r.top, r.right, r.bottom, 8f, android.graphics.Color.rgb(28, 32, 38))
        p.style = Paint.Style.STROKE; p.strokeWidth = 1f; p.color = Pal.line
        c.drawRoundRect(r, 8f, 8f, p)
        text(c, label, r.centerX(), r.centerY() + 4.5f, 12f, Pal.ink, bold, Paint.Align.CENTER)
    }

    private fun drawConsole(c: Canvas) {
        // arxadaki sehife xefif qaralir: Panelde qosulma bitene qeder, diger sehifelerde konsol gorunende
        // (tarixceye masin olmadan da baxmaq olsun)
        val shade = if (screen == 0 && snap.ecu != Link.OK) 1f else conX
        if (shade > 0.01f) {
            p.style = Paint.Style.FILL; p.color = withAlpha(Pal.bg, 0.55f * shade)
            c.drawRect(74f, 56f, W + ox / k + 2f, H + oy / k + 2f, p)
        }
        if (conX < 0.01f) return
        val w = 482f
        val x0 = 350f + (1f - conX) * (W - 350f + ox / k + 20f)
        val y0 = 62f; val y1 = 378f

        rr(c, x0, y0, x0 + w, y1, 14f, android.graphics.Color.rgb(10, 12, 15))
        p.style = Paint.Style.STROKE; p.strokeWidth = 1f; p.color = Pal.line
        rf.set(x0, y0, x0 + w, y1); c.drawRoundRect(rf, 14f, 14f, p)

        // basliq
        text(c, ">_", x0 + 16f, y0 + 27f, 13f, Pal.blue, mono)
        val tw = text(c, "Qoşulma konsolu", x0 + 40f, y0 + 27f, 13.5f, Pal.ink, bold)
        val (bt, bc) = when (snap.conState) {
            2 -> "Qoşuldu" to Pal.green
            1 -> "Xəta · yenidən cəhd" to Pal.red
            else -> "Qoşulur…" to Pal.amber
        }
        val bx = x0 + 40f + tw + 8f
        val bw = textW(bt, 11f, bold) + 14f
        rr(c, bx, y0 + 12f, bx + bw, y0 + 32f, 6f, withAlpha(bc, 0.14f))
        text(c, bt, bx + bw / 2, y0 + 26f, 11f, bc, bold, Paint.Align.CENTER)

        cClose.set(x0 + w - 14f - 30f, y0 + 9f, x0 + w - 14f, y0 + 35f)
        smallBtn(c, cClose, "✕")
        val rw = textW("Yenidən qoşul", 12f, bold) + 22f
        cRe.set(cClose.left - 6f - rw, y0 + 9f, cClose.left - 6f, y0 + 35f)
        smallBtn(c, cRe, if (obdOff) "Qoşul" else "Yenidən qoşul")
        if (obdOff) cStop.setEmpty() else {
            val stw = textW("Dayandır", 12f, bold) + 22f
            cStop.set(cRe.left - 6f - stw, y0 + 9f, cRe.left - 6f, y0 + 35f)
            smallBtn(c, cStop, "Dayandır")
        }

        // 4 merhele + cihaz secimi
        val dw = textW("Cihaz seç", 11.5f, bold) + 20f
        cDev.set(x0 + w - 14f - dw, y0 + 46f, x0 + w - 14f, y0 + 70f)
        rr(c, cDev.left, cDev.top, cDev.right, cDev.bottom, 7f, android.graphics.Color.rgb(28, 32, 38))
        text(c, "Cihaz seç", cDev.centerX(), cDev.centerY() + 4f, 11.5f, soft, bold, Paint.Align.CENTER)
        val sw = (cDev.left - 6f - (x0 + 14f) - 3 * 6f) / 4f
        for (i in 0..3) {
            val st = snap.stages[i]
            val col = when (st) { St.WAIT -> Pal.dim; St.RUN -> Pal.amber; St.OK -> Pal.green; St.ERR -> Pal.red }
            val sx = x0 + 14f + i * (sw + 6f)
            rr(c, sx, y0 + 46f, sx + sw, y0 + 70f, 7f, withAlpha(col, 0.10f))
            p.style = Paint.Style.STROKE; p.strokeWidth = 1f; p.color = withAlpha(col, 0.45f)
            rf.set(sx, y0 + 46f, sx + sw, y0 + 70f); c.drawRoundRect(rf, 7f, 7f, p)
            val a = if (st == St.RUN && !reduce) 0.3f + 0.7f * Icons.blink(t, 0.9f) else 1f
            p.style = Paint.Style.FILL; p.color = withAlpha(col, a)
            c.drawCircle(sx + 11f, y0 + 58f, 3f, p)
            text(c, fit(stageNames[i], 11.5f, sw - 24f, med), sx + 19f, y0 + 62f, 11.5f, if (st == St.WAIT) Pal.muted else col, med)
        }
        p.style = Paint.Style.FILL; p.color = Pal.line
        c.drawRect(x0 + 1f, y0 + 80f, x0 + w - 1f, y0 + 81f, p)

        // log setirleri: bir-bir dusur, en yenisi asagida
        val first = snap.conTotal - snap.console.size
        val visible = (shown.toInt() - first).coerceIn(0, snap.console.size)
        val lines = snap.console.take(visible).takeLast(12)
        val lh = 16.5f
        var y = y0 + 100f
        for (l in lines) {
            text(c, String.format(Locale.US, "%.1fs", l.t), x0 + 52f, y, 10.5f, Pal.dim, mono, Paint.Align.RIGHT)
            text(c, fit(l.text, 10.5f, w - 74f, mono), x0 + 60f, y, 10.5f, lineColor(l.kind), mono)
            y += lh
        }
        val cur = if (reduce) 1f else (if ((t * 2f).toInt() % 2 == 0) 1f else 0f)
        if (cur > 0f) { p.style = Paint.Style.FILL; p.color = Pal.ink; c.drawRect(x0 + 60f, y - 10f, x0 + 66.5f, y + 2f, p) }
    }

    private fun drawNotice(c: Canvas, top: Float = 336f) {
        if (System.currentTimeMillis() >= noteTill) return
        val s = fit(noteText, 12.5f, 600f, bold)
        val w = textW(s, 12.5f, bold) + 36f
        val l = (if (screen == 12) 422f else 458f) - w / 2
        rr(c, l, top, l + w, top + 32f, 10f, android.graphics.Color.rgb(28, 32, 38))
        p.style = Paint.Style.STROKE; p.strokeWidth = 1.4f; p.color = noteCol
        rf.set(l, top, l + w, top + 32f); c.drawRoundRect(rf, 10f, 10f, p)
        text(c, s, if (screen == 12) 422f else 458f, top + 20.5f, 12.5f, noteCol, bold, Paint.Align.CENTER)
    }

    // ================= toxunma =================
    private var toTrips = false
    private var toService = false
    private var map: MapPane? = null
    private var mapX = 0f; private var mapY = 0f
    private var pinch = 0f; private var pinched = false

    /** Xeritede: bir barmaq surusdurur, iki barmaq yaxinlasdirir. true = hadise istifade olundu. */
    private fun mapGesture(e: MotionEvent, x: Float, y: Float): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) {
            map = if (conX > 0.5f && x >= 350f) null else if (screen == 3) section.mapAt(x, y) else null
            mapX = x; mapY = y; pinch = 0f; pinched = false
            return false
        }
        val m = map ?: return false
        if (e.pointerCount >= 2) {
            val ax = (e.getX(0) + e.getX(1)) / 2; val ay = (e.getY(0) + e.getY(1)) / 2
            val dist = kotlin.math.hypot(e.getX(0) - e.getX(1), e.getY(0) - e.getY(1))
            if (pinch > 0f && dist > 0f && e.actionMasked == MotionEvent.ACTION_MOVE) m.zoom(dist / pinch, (ax - ox) / k, (ay - oy) / k)
            pinch = if (e.actionMasked == MotionEvent.ACTION_POINTER_UP) 0f else dist
            pinched = true
            invalidate()
            return true
        }
        if (e.actionMasked == MotionEvent.ACTION_MOVE) {
            // iki barmaqdan biri qaldirilandan sonra xerite "atilmir"
            if (!pinched && (pinch < 0f || kotlin.math.abs(x - mapX) + kotlin.math.abs(y - mapY) > 6f)) {
                m.pan(x - mapX, y - mapY); mapX = x; mapY = y; pinch = -1f
                invalidate()
            }
            return true
        }
        // suruslurme ve ya iki barmaqdan sonra toxunma sayilmir
        val used = pinched || pinch < 0f
        if (e.actionMasked == MotionEvent.ACTION_UP) { map = null; if (used) performClick() }
        return used
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val x = (e.x - ox) / k; val y = (e.y - oy) / k
        val onCon = conX > 0.5f && x >= 350f && y >= 58f
        val onBtn = x >= btn.left - 6f && x <= btn.right + 6f && y >= btn.top - 8f && y <= btn.bottom + 8f
        if (screen == 12) {
            ride.touch(e.action, x, y)
            if (e.action == MotionEvent.ACTION_UP) performClick()
            return true
        }
        val onRide = !rideBtn.isEmpty && x >= rideBtn.left - 4f && x <= rideBtn.right + 4f && y <= 56f
        if (mapGesture(e, x, y)) return true
        if (e.action == MotionEvent.ACTION_DOWN) {
            toTrips = screen == 3 && x >= 74f && !onCon && !onBtn && !onRide
            toService = screen == 8 && x >= 74f && !onCon && !onBtn && !onRide
            if (toTrips) section.touch(e.action, x, y)
            if (toService) service.touch(e.action, x, y)
            return true
        }
        if (toService) {
            service.touch(e.action, x, y)
            if (e.action == MotionEvent.ACTION_UP) performClick()
            return true
        }
        if (toTrips) {
            section.touch(e.action, x, y)
            if (e.action == MotionEvent.ACTION_UP) performClick()
            return true
        }
        if (e.action != MotionEvent.ACTION_UP) return super.onTouchEvent(e)
        if (onRide) { openRide(); performClick(); return true }
        if (x < 72f) {
            for (i in navY.indices) if (y >= navY[i] - 4f && y <= navY[i] + 62f) { screen = if (i == 4) 8 else i; if (screen == 3) host.loadRoutes(); invalidate() }
        } else if (onBtn) {
            // Adapter: konsolu (yeniden) acir; Diaqnozda: Xetalari sil
            if (screen == 2) onClear()
            else if (screen == 8) host.odoDialog()
            else { conOpen = true; hideAt = if (snap.conState == 2) -1L else 0L }
        } else if (onCon) {
            fun hit(r: RectF) = x >= r.left - 4f && x <= r.right + 4f && y >= r.top - 6f && y <= r.bottom + 6f
            when {
                hit(cClose) -> conOpen = false
                hit(cRe) -> { hideAt = 0L; onReconnect() }
                hit(cStop) -> if (!obdOff) onStopObd()
                hit(cDev) -> { hideAt = 0L; onAdapter() }
            }
        }
        else if (screen == 0 && genCard.contains(x, y)) { screen = 4; host.loadHealth() }
        else if (screen == 0 && fuelCardR.contains(x, y)) { screen = 5; fuelSel = null; host.loadHealth() }
        else if (screen == 5 && x in 76f..138f && y in 12f..52f) screen = 0
        else if (screen == 5 && y in 68f..106f && x >= 366f) fuelSel = FuelGroup.values()[((x - 366f) / 154f).toInt().coerceIn(0, 2)]
        else if (screen == 4 && x in 76f..138f && y in 12f..52f) screen = 0
        else if (screen == 4 && calBtn.contains(x, y)) host.calibrate()
        else if (screen == 1 && mixCardR.contains(x, y)) { screen = 6; host.loadHealth() }
        else if (screen == 6 && x in 76f..138f && y in 12f..52f) screen = 1
        else if (screen == 0 && rpmDialR.contains(x, y)) { screen = 7; host.loadHealth() }
        else if (screen == 7 && x in 76f..138f && y in 12f..52f) screen = 0
        else if (screen == 0 && spdDialR.contains(x, y)) { screen = 10; host.loadHealth() }
        else if (screen == 10 && x in 76f..138f && y in 12f..52f) screen = 0
        else if (screen == 0 && tempCardR.contains(x, y)) { screen = 11; host.loadHealth() }
        else if (screen == 11 && x in 76f..138f && y in 12f..52f) screen = 0
        else if (screen == 11 && fanBtn.contains(x, y)) host.editFanTemp()
        else if (screen == 0 && tripBtn.contains(x, y)) { if (host.recorder.trip == null) host.startTrip() else screen = 3 }
        invalidate()
        performClick()
        return true
    }

    override fun performClick(): Boolean { super.performClick(); return true }
}
