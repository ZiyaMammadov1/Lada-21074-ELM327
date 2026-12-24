package az.vazpanel

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.MotionEvent
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min

/** Trip sehifesinin Activity-den istediyi isler. */
interface TripHost {
    val recorder: TripRecorder
    fun publicStorage(): Boolean
    fun gpsReady(): Boolean
    fun startTrip()
    fun stopTrip()
    fun loadTrip(id: String, done: (TripLog) -> Unit)
    fun deleteTrip(t: Trip)
    fun askStorage()
    fun loadHealth()
    fun calibrate()
    val book: ServiceBook
    fun odoDialog()
    fun serviceDone(id: String)
    fun serviceEdit(id: String?)
    fun loadRoutes()
    fun rename(fields: List<Triple<String, String, String>>)
    fun pauseTrip()
    fun resumeTrip()
    fun renameTrip(t: Trip)
    /** Xerite parcasi; null = hele yuklenmeyib ve ya internet yoxdur. */
    fun tile(z: Int, x: Int, y: Int): android.graphics.Bitmap?
    fun park(): Park?
    /** Telefonun son yerinden masina mesafe; bilinmirse null. */
    fun parkWhere(): String?
    fun openPark()
    fun sharePark()
    fun editParkNote()
    fun editFanTemp()
}

/** 4-cu sehife: cari trip, tarixce (filtrle) ve secilmis trip-in detallari. Olculer DashView ile eynidir (844x390). */
class TripScreen(private val d: DashView, private val host: TripHost) {
    var list: List<Trip> = emptyList()
    var detail: Trip? = null; private set
    private var log: TripLog? = null
    private var score = Score(null, emptyList())

    // siyahi
    private val periods = listOf("Hamısı", "Bu gün", "7 gün", "30 gün")
    private var period = 0
    private var onlyLost = false
    private var onlyGood = false
    private var scroll = 0f; private var maxScroll = 0f

    // muqayise gorunusu
    var compare = false; private set
    private var daypart = 0
    private val segs = HashMap<String, List<Seg>>()
    private val asked = HashSet<String>()
    private var detailSegs: List<Seg> = emptyList()
    private var bigMap = false
    private var jamScroll = 0f; private var jamMax = 0f

    // detal
    private var cursor = 0L
    private var tab = 0
    private var evScroll = 0f; private var evMax = 0f
    private var t0 = 0L; private var t1 = 1L
    private val pSpd = Path(); private val pTmp = Path(); private val pRpm = Path()
    private val route = Path()
    private var pts: List<Sample> = emptyList()
    private val hasRoute get() = pts.size >= 2
    private var gaps: List<Pair<Long, Long>> = emptyList()
    // xerite: z seviyyesi, bir dunya pikselinin olcusu ve sol ust kose
    private var mz = 15; private var mk = 0.6; private var mx0 = 0.0; private var my0 = 0.0
    private val mapBox = RectF()
    private val tileR = RectF()
    private val bmpPaint = Paint(Paint.FILTER_BITMAP_FLAG)

    // toxunma
    private class Hit(val r: RectF, val run: () -> Unit)
    private val hits = ArrayList<Hit>()
    private var downX = 0f; private var downY = 0f; private var lastY = 0f; private var moved = false

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val hms = SimpleDateFormat("HH:mm:ss", Locale.US)
    private val gray = Color.rgb(28, 32, 38)

    private val cx0 = 96f; private val cx1 = 548f; private val cy0 = 142f; private val cy1 = 262f   // qrafik sahesi
    private val smallMap = RectF(578f, 158f, 824f, 356f)

    private fun n1(x: Double) = String.format(Locale.US, "%.1f", x)
    private fun n2(x: Double) = String.format(Locale.US, "%.2f", x)
    private fun hit(l: Float, t: Float, r: Float, b: Float, run: () -> Unit) { hits += Hit(RectF(l, t, r, b), run) }
    private fun scoreCol(s: Double) = when { s <= 0 -> Pal.dim; s >= 8 -> Pal.green; s >= 6 -> Pal.yellow; s >= 4 -> Pal.orange; else -> Pal.red }

    fun open(t: Trip) {
        detail = t; log = null; tab = 0; evScroll = 0f; jamScroll = 0f; bigMap = false; detailSegs = emptyList(); score = if (t.taxi) Score(null, emptyList()) else scoreTrip(t)
        host.loadTrip(t.id) { l -> if (detail === t) { log = l; prepare(t, l); d.invalidate() } }
        d.invalidate()
    }

    fun close() { detail = null; log = null }

    /** Geri duymesi: true = ozu hell etdi. */
    fun back(): Boolean {
        if (bigMap) { bigMap = false; d.invalidate(); return true }
        if (detail != null) { close(); d.invalidate(); return true }
        return false
    }

    // ================= cekme =================
    fun title(c: Canvas) {
        val t = detail
        if (t == null) {
            d.text(c, "Trip", 88f, 40f, 22f, Pal.ink, d.bold)
        } else {
            d.text(c, "‹ Geri", 88f, 38f, 13f, Pal.green, d.bold)
            d.text(c, d.fit(t.label + (if (t.demo) " (demo)" else "") + "  ✎", 15f, 420f, d.bold), 142f, 38f, 15f, Pal.ink, d.bold)
        }
    }

    fun draw(c: Canvas) {
        hits.clear()
        if (detail != null) drawDetail(c, detail!!)
        else {
            drawTop(c)
            if (compare) drawCompare(c) else { drawCurrent(c); drawList(c) }
        }
    }

    private fun drawPark(c: Canvas) {
        val p = host.park()
        if (p == null) {
            d.text(c, "Maşının yeri hələ yazılmayıb", 100f, 296f, 11f, Pal.dim)
            return
        }
        val at = SimpleDateFormat("dd.MM  HH:mm", Locale.US).format(Date(p.at))
        d.text(c, "Maşın: $at", 100f, 282f, 12.5f, Pal.ink, d.bold)
        val where = if (p.weak) "GPS zəif idi: girişdən əvvəlki yer" else host.parkWhere()?.let { "Sizdən $it" } ?: "Son GPS nöqtəsi"
        d.text(c, d.fit(where, 11f, 228f), 100f, 298f, 11f, if (p.weak) Pal.amber else d.soft)
        button(c, 100f, 305f, 210f, 333f, "Xəritədə aç", Pal.blue) { host.openPark() }
        button(c, 218f, 305f, 328f, 333f, "Göndər", Pal.purple) { host.sharePark() }
        d.text(c, d.fit(if (p.note.isEmpty()) "+ Qeyd (mərtəbə, yer) ›" else "Qeyd: ${p.note} ›", 11f, 228f), 100f, 349f, 11f, Pal.green)
        hit(96f, 336f, 332f, 356f) { host.editParkNote() }
    }

    /** Basliq setrindeki duymeler. */
    private fun drawTop(c: Canvas) {
        button(c, 146f, 18f, 262f, 46f, "Marşrutlar ›", Pal.blue) { d.screen = 9; host.loadRoutes() }
        button(c, 270f, 18f, 400f, 46f, if (compare) "‹ Siyahı" else "Müqayisə ›", Pal.green) { compare = !compare; scroll = 0f }
    }

    private fun button(c: Canvas, l: Float, t: Float, r: Float, b: Float, s: String, col: Int, run: () -> Unit) {
        d.rr(c, l, t, r, b, 10f, withAlpha(col, 0.18f))
        d.text(c, s, (l + r) / 2, (t + b) / 2 + 5f, 13.5f, col, d.bold, Paint.Align.CENTER)
        hit(l, t, r, b, run)
    }

    private fun drawCurrent(c: Canvas) {
        d.card(c, 84f, 62f, 344f, 378f)
        val r = host.recorder
        val t = r.trip
        val now = System.currentTimeMillis()
        if (t == null) {
            d.text(c, "Yeni trip", 100f, 90f, 15f, Pal.ink, d.bold)
            val rows = listOf("Məsafə, vaxt, yanacaq, probka", "Yolda dayananda Fasilə basın",
                "Bağlantı kəsilsə, trip davam edir", "Sonda sürüşə 10 üzərindən xal verilir")
            for ((i, s) in rows.withIndex()) {
                p.style = Paint.Style.FILL; p.color = Pal.green; c.drawCircle(104f, 116f + i * 24f, 2.5f, p)
                d.text(c, d.fit(s, 11.5f, 218f), 114f, 120f + i * 24f, 11.5f, d.soft)
            }
            button(c, 100f, 222f, 328f, 262f, "Trip başlat", Pal.green) { host.startTrip() }
            drawPark(c)
        } else {
            val link = r.linked && !t.paused
            p.style = Paint.Style.FILL; p.color = if (link) Pal.green else Pal.amber; c.drawCircle(104f, 85f, 4f, p)
            val state = if (t.paused) "Fasilə · ${durLabel(now - t.pauseAt)}" else if (link) (if (t.taxi) "Taksi yazılır" else "Trip yazılır") else "Adaptersiz: GPS yazır"
            d.text(c, d.fit(state + (if (t.demo) " · demo" else ""), 12.5f, 214f, d.bold), 114f, 89.5f, 12.5f, if (link) Pal.green else Pal.amber, d.bold)
            val w = d.text(c, n1(r.kmNow(now)), 100f, 130f, 34f, Pal.ink, d.bold)
            d.text(c, "km", 106f + w, 130f, 13f, Pal.muted)
            val cells = listOf(
                "Vaxt" to clock((if (t.paused) t.pauseAt else now.toDouble()) - t.start - t.pausedMs), "Yanacaq" to fuel(t),
                "Orta sərfiyyat" to (t.avg?.let { "${n1(it)} L/100" } ?: "--"), "Maks sürət" to "${t.maxSpd.toInt()} km/s",
                "İstiqamət" to (r.brg?.let { dirName(it) } ?: "--"), "Kəsilmə" to "${t.lostN.toInt()} dəfə",
            )
            for ((i, e) in cells.withIndex()) {
                val x = 100f + (i % 2) * 118f; val y = 158f + (i / 2) * 42f
                d.text(c, e.first, x, y, 10.5f, Pal.muted)
                d.text(c, d.fit(e.second, 14f, 112f, d.bold), x, y + 17f, 14f, Pal.ink, d.bold)
            }
            val gps = when {
                t.paused -> "Fasilədə yazılmır"
                r.fix != null && now - r.fix!!.t < 10_000 -> "GPS: siqnal var"
                !t.demo && !host.gpsReady() -> "GPS: icazə yoxdur"
                else -> "GPS: siqnal axtarılır"
            }
            d.text(c, gps, 100f, 288f, 10.5f, Pal.dim)
            if (t.paused) button(c, 100f, 300f, 210f, 336f, "Davam et", Pal.green) { host.resumeTrip() }
            else button(c, 100f, 300f, 210f, 336f, "Fasilə", Pal.amber) { host.pauseTrip() }
            button(c, 218f, 300f, 328f, 336f, "Bitir", Pal.red) { host.stopTrip() }
        }
        // yaddas yeri
        val pub = host.publicStorage()
        d.text(c, d.fit(if (pub) "Yaddaş: Documents/VAZPanel/trips" else "Yaddaş: tətbiqin daxili · dəyiş ›", 10.5f, 228f), 100f, 370f, 10.5f, if (pub) Pal.dim else Pal.amber)
        if (!pub) hit(84f, 358f, 344f, 378f) { host.askStorage() }
    }

    private fun clock(ms: Double): String {
        val s = (max(0.0, ms) / 1000).toLong()
        return if (s >= 3600) String.format(Locale.US, "%d:%02d:%02d", s / 3600, s % 3600 / 60, s % 60) else String.format(Locale.US, "%02d:%02d", s / 60, s % 60)
    }

    private fun filtered(): List<Trip> {
        val cal = Calendar.getInstance()
        cal.set(Calendar.HOUR_OF_DAY, 0); cal.set(Calendar.MINUTE, 0); cal.set(Calendar.SECOND, 0); cal.set(Calendar.MILLISECOND, 0)
        val from = when (period) {
            1 -> cal.timeInMillis
            2 -> cal.timeInMillis - 6 * 86_400_000L
            3 -> cal.timeInMillis - 29 * 86_400_000L
            else -> 0L
        }
        return list.filter { it.start >= from && (!onlyLost || it.lostN > 0) && (!onlyGood || it.score >= 8) }
    }

    /** OBD melumati olmayan trip ucun "0.00 L" yazilmir. */
    private fun fuel(t: Trip) = if (t.taxi || t.liters < 0.005) "--" else "${n2(t.liters)} L"

    private fun chip(c: Canvas, x: Float, y: Float, s: String, on: Boolean, run: () -> Unit): Float {
        val w = d.textW(s, 11f, d.bold) + 18f
        d.rr(c, x, y, x + w, y + 24f, 8f, if (on) withAlpha(Pal.green, 0.2f) else gray)
        d.text(c, s, x + w / 2, y + 16f, 11f, if (on) Pal.green else d.soft, d.bold, Paint.Align.CENTER)
        hit(x - 2f, y - 5f, x + w + 2f, y + 27f, run)
        return x + w + 6f
    }

    private fun drawList(c: Canvas) {
        d.card(c, 354f, 62f, 832f, 378f)
        var x = 366f
        for ((i, s) in periods.withIndex()) x = chip(c, x, 72f, s, period == i) { period = i; scroll = 0f }
        x = chip(c, x + 6f, 72f, "Kəsilmə olan", onlyLost) { onlyLost = !onlyLost; scroll = 0f }
        chip(c, x, 72f, "Xal 8+", onlyGood) { onlyGood = !onlyGood; scroll = 0f }

        val rows = filtered()
        val km = rows.sumOf { it.totalKm }; val l = rows.sumOf { it.liters }
        d.text(c, "${rows.size} trip · ${n1(km)} km · ${n1(l)} L (adapterli hissə) · ${durLabel(rows.sumOf { it.durMs })}", 368f, 114f, 11f, Pal.muted)
        if (rows.isEmpty()) {
            d.text(c, if (list.isEmpty()) "Hələ trip yoxdur" else "Bu filtrə uyğun trip yoxdur", 593f, 230f, 13f, Pal.dim, d.med, Paint.Align.CENTER)
            return
        }
        val top = 122f; val bot = 372f; val h = 50f
        maxScroll = max(0f, rows.size * h - (bot - top)); scroll = scroll.coerceIn(0f, maxScroll)
        c.save(); c.clipRect(356f, top, 830f, bot)
        for ((i, t) in rows.withIndex()) {
            val y = top + i * h - scroll
            if (y > bot || y + h < top) continue
            d.rr(c, 364f, y + 2f, 822f, y + h - 2f, 9f, gray)
            val sc = scoreCol(t.score)
            d.rr(c, 371f, y + 8f, 407f, y + h - 8f, 8f, withAlpha(sc, 0.16f))
            d.text(c, if (t.score > 0) n1(t.score) else "--", 389f, y + 30f, 13f, sc, d.bold, Paint.Align.CENTER)
            d.text(c, d.fit(t.label + (if (t.demo) " (demo)" else ""), 12.5f, 398f, d.bold), 417f, y + 22f, 12.5f, Pal.ink, d.bold)
            val lost = if (t.lostN > 0) " · ${t.lostN.toInt()} kəsilmə" else ""
            val use = t.avg?.let { " · ${n1(it)} L/100" } ?: ""
            val sub = "${n1(t.totalKm)} km · ${durLabel(t.durMs)}$use$lost"
            d.text(c, d.fit(sub, 11f, 390f), 417f, y + 38f, 11f, Pal.muted)
            hit(364f, max(top, y), 822f, min(bot, y + h)) { open(t) }
        }
        c.restore()
    }

    // ================= muqayise =================
    private fun flowCol(f: Flow) = when (f) { Flow.FREE -> Pal.green; Flow.SLOW -> Pal.yellow; Flow.JAM -> Pal.red; Flow.PAUSE -> Pal.purple; else -> Pal.dim }

    private fun minuteOfDay(t: Long) = Calendar.getInstance().apply { timeInMillis = t }.let { it.get(Calendar.HOUR_OF_DAY) * 60 + it.get(Calendar.MINUTE) + it.get(Calendar.SECOND) / 60.0 }
    private fun hm(min: Double): String { val m = min.toInt(); return String.format(Locale.US, "%02d:%02d", m / 60 % 24, m % 60) }
    private fun hm(t: Long) = hm(minuteOfDay(t))

    private fun segsOf(t: Trip): List<Seg>? {
        segs[t.id]?.let { return it }
        if (asked.add(t.id)) host.loadTrip(t.id) { l -> segs[t.id] = jamSegments(t, l); d.invalidate() }
        return segs[t.id]
    }

    private fun drawCompare(c: Canvas) {
        d.card(c, 84f, 62f, 832f, 378f)
        var x = 96f
        for ((i, s) in periods.withIndex()) x = chip(c, x, 70f, s, period == i) { period = i; scroll = 0f }
        x += 10f
        for ((i, s) in listOf("Bütün saatlar", "Səhər (12:00-dək)", "12:00-dan sonra").withIndex()) x = chip(c, x, 70f, s, daypart == i) { daypart = i; scroll = 0f }

        val rows = filtered().filter { daypart == 0 || (minuteOfDay(it.start.toLong()) < 720) == (daypart == 1) }
        if (rows.isEmpty()) {
            d.text(c, "Bu filtrə uyğun trip yoxdur", 458f, 230f, 13f, Pal.dim, d.med, Paint.Align.CENTER)
            return
        }
        // butun setirler ucun eyni saat oxu: eyni saatlar alt-alta dusur
        val from = rows.minOf { minuteOfDay(it.start.toLong()) }
        val to = rows.maxOf { minuteOfDay(it.start.toLong()) + max(1.0, (it.end - it.start) / 60_000) }
        val step = listOf(10, 15, 30, 60, 120, 180, 360).firstOrNull { (to - from) / it <= 7 } ?: 360
        val a = (from / step).toInt() * step.toDouble()
        val b = (kotlin.math.ceil(to / step) * step).let { if (it <= a) a + step else it }
        val bx0 = 190f; val bx1 = 730f
        fun xm(min: Double) = bx0 + ((min - a) / (b - a)).toFloat().coerceIn(0f, 1f) * (bx1 - bx0)

        var lx = 96f
        for (f in listOf(Flow.FREE, Flow.SLOW, Flow.JAM, Flow.PAUSE, Flow.UNKNOWN)) {
            p.style = Paint.Style.FILL; p.color = flowCol(f); c.drawCircle(lx + 3f, 108f, 3f, p)
            val s = f.title + when (f) { Flow.SLOW -> " (10–25 km/s)"; Flow.JAM -> " (10 km/s-dən az)"; else -> "" }
            lx += 10f + d.text(c, s, lx + 10f, 111.5f, 10f, Pal.muted) + 14f
        }
        val best = rows.mapNotNull { t -> segs[t.id]?.takeIf { flowMs(it, Flow.UNKNOWN) == 0L && t.totalKm > 0.5 }?.let { t to flowMs(it, Flow.JAM) } }
        var ax = a
        while (ax <= b + 0.1) {
            d.text(c, hm(ax), xm(ax), 130f, 10f, Pal.dim, d.reg, Paint.Align.CENTER)
            p.style = Paint.Style.FILL; p.color = Pal.line; c.drawRect(xm(ax), 135f, xm(ax) + 0.8f, 372f, p)
            ax += step
        }

        val top = 136f; val bot = 372f; val h = 46f
        maxScroll = max(0f, rows.size * h - (bot - top)); scroll = scroll.coerceIn(0f, maxScroll)
        c.save(); c.clipRect(86f, top, 830f, bot)
        for ((i, t) in rows.withIndex()) {
            val y = top + i * h - scroll
            if (y > bot || y + h < top) continue
            val st = t.start.toLong()
            val m0 = minuteOfDay(st)
            val end = max(st, t.end.toLong())
            val day = dateLabel(st).substringBeforeLast(' ')
            d.text(c, d.fit("$day · ${DAYS[weekday(st)]}", 11.5f, 88f, d.bold), 96f, y + 18f, 11.5f, Pal.ink, d.bold)
            d.text(c, "${hm(st)}–${hm(end)}", 96f, y + 33f, 10.5f, Pal.muted)
            val list = segsOf(t)
            d.rr(c, bx0, y + 7f, bx1, y + 25f, 4f, gray)
            if (list != null) {
                p.style = Paint.Style.FILL
                for (s in list) {
                    p.color = flowCol(s.kind)
                    c.drawRect(xm(m0 + (s.from - st) / 60_000.0), y + 7f, max(xm(m0 + (s.from - st) / 60_000.0) + 1f, xm(m0 + (s.to - st) / 60_000.0)), y + 25f, p)
                }
                val jams = list.filter { it.kind == Flow.JAM && it.ms >= 60_000 }
                val text = if (list.all { it.kind == Flow.UNKNOWN }) "GPS və adapter məlumatı yoxdur"
                    else if (jams.isEmpty()) "Probka olmayıb"
                    else "Probka: " + jams.take(5).joinToString(" · ") { "${hm(it.from)}–${hm(it.to)}" } + if (jams.size > 5) " +${jams.size - 5}" else ""
                d.text(c, d.fit(text, 10f, bx1 - bx0), bx0, y + 39f, 10f, d.soft)
                val jam = flowMs(list, Flow.JAM)
                d.text(c, "probka ${durLabel(jam.toDouble())}", 820f, y + 33f, 10.5f, if (jam >= 60_000) Pal.red else Pal.green, d.bold, Paint.Align.RIGHT)
            } else d.text(c, "Yüklənir…", bx0 + 6f, y + 20f, 10f, Pal.dim)
            d.text(c, durLabel(t.durMs), 820f, y + 18f, 12f, Pal.ink, d.bold, Paint.Align.RIGHT)
            hit(86f, max(top, y), 830f, min(bot, y + h)) { open(t) }
        }
        c.restore()
        if (best.size >= 2) {
            val t = best.minByOrNull { it.second }!!.first
            d.text(c, d.fit("Ən az probka: ${dateLabel(t.start.toLong())} çıxışı", 10.5f, 820f - lx), 820f, 111.5f, 10.5f, Pal.green, d.bold, Paint.Align.RIGHT)
        }
    }

    // ================= detal =================
    private fun xOf(t: Long) = cx0 + (cx1 - cx0) * ((t - t0).toDouble() / (t1 - t0)).toFloat().coerceIn(0f, 1f)

    /** Fayl oxunandan sonra bir defe: qrafik ve marsrut xetleri hazirlanir. */
    private fun prepare(t: Trip, l: TripLog) {
        t0 = t.start.toLong(); t1 = max(t0 + 1000, t.end.toLong()); cursor = t0
        val step = max(1, l.samples.size / 500)
        val vMax = max(60.0, t.maxSpd)
        fun line(path: Path, key: String, top: Double) {
            path.reset()
            var last = -100_000L
            for ((i, s) in l.samples.withIndex()) {
                if (i % step != 0) continue
                val v = s.v[key] ?: (if (key == "spd") s.v["gs"] else null) ?: continue
                val x = xOf(s.t); val y = cy1 - (cy1 - cy0) * (v / top).toFloat().coerceIn(0f, 1f)
                if (s.t - last > 10_000L * step) path.moveTo(x, y) else path.lineTo(x, y)
                last = s.t
            }
        }
        line(pSpd, "spd", vMax); line(pTmp, "tmp", 120.0); line(pRpm, "rpm", 7000.0)

        val g = ArrayList<Pair<Long, Long>>()
        var from = 0L
        for (e in l.events) {
            if (e.type == Ev.LOST || (e.type == Ev.APP && from == 0L)) from = e.t
            else if (e.type == Ev.BACK && from > 0) { g += from to e.t; from = 0L }
        }
        if (from > 0) g += from to t1
        gaps = g

        pts = l.samples.filter { it.v["lat"] != null && it.v["lon"] != null }
        route.reset(); mapBox.setEmpty()
        detailSegs = jamSegments(t, l)
        segs[t.id] = detailSegs
    }

    /** Marsrut verilen sahiye sigan en boyuk yaxinlasdirma secilir. */
    private fun layoutMap(box: RectF) {
        if (mapBox == box && route.isEmpty.not()) return
        mapBox.set(box)
        val la0 = pts.minOf { it.v["lat"]!! }; val la1 = pts.maxOf { it.v["lat"]!! }
        val lo0 = pts.minOf { it.v["lon"]!! }; val lo1 = pts.maxOf { it.v["lon"]!! }
        mk = 0.62
        mz = (17 downTo 3).firstOrNull {
            (mercX(lo1, it) - mercX(lo0, it)) * mk <= box.width() - 24 && (mercY(la0, it) - mercY(la1, it)) * mk <= box.height() - 24
        } ?: 3
        mx0 = (mercX(lo0, mz) + mercX(lo1, mz)) / 2 - box.centerX() / mk
        my0 = (mercY(la0, mz) + mercY(la1, mz)) / 2 - box.centerY() / mk
        route.reset()
        for ((i, s) in pts.withIndex()) {
            val (x, y) = map(s)
            if (i == 0) route.moveTo(x, y) else route.lineTo(x, y)
        }
    }

    private fun map(s: Sample): Pair<Float, Float> =
        ((mercX(s.v["lon"]!!, mz) - mx0) * mk).toFloat() to ((mercY(s.v["lat"]!!, mz) - my0) * mk).toFloat()

    private fun drawMap(c: Canvas, box: RectF) {
        layoutMap(box)
        c.save(); c.clipRect(box)
        p.style = Paint.Style.FILL; p.color = gray; c.drawRect(box, p)
        val n = 1 shl mz
        val x0 = ((box.left / mk + mx0) / 256).toInt(); val x1 = ((box.right / mk + mx0) / 256).toInt()
        val y0 = ((box.top / mk + my0) / 256).toInt(); val y1 = ((box.bottom / mk + my0) / 256).toInt()
        var any = false
        for (tx in x0..x1) for (ty in y0..y1) {
            if (ty < 0 || ty >= n) continue
            val bmp = host.tile(mz, ((tx % n) + n) % n, ty) ?: continue
            any = true
            val l = ((tx * 256 - mx0) * mk).toFloat(); val t = ((ty * 256 - my0) * mk).toFloat()
            tileR.set(l, t, l + (256 * mk).toFloat() + 0.5f, t + (256 * mk).toFloat() + 0.5f)
            c.drawBitmap(bmp, null, tileR, bmpPaint)
        }
        line(c, route, if (any) Color.rgb(20, 40, 120) else Color.TRANSPARENT, 4.6f)
        line(c, route, Pal.blue, 2.4f)
        fun dot(s: Sample, col: Int, r: Float) { val (x, y) = map(s); p.style = Paint.Style.FILL; p.color = col; c.drawCircle(x, y, r, p) }
        dot(pts.first(), Pal.green, 5f); dot(pts.last(), Pal.red, 5f)
        pts.minByOrNull { abs(it.t - cursor) }?.let { dot(it, Color.BLACK, 4.5f); dot(it, Color.WHITE, 3f) }
        // OSM sertine gore menbe gosterilir
        val credit = if (any) "© OpenStreetMap" else "Xəritə üçün internet lazımdır"
        val w = d.textW(credit, 9f, d.reg) + 8f
        p.style = Paint.Style.FILL; p.color = Color.argb(200, 255, 255, 255); c.drawRect(box.right - w, box.bottom - 13f, box.right, box.bottom, p)
        d.text(c, credit, box.right - 4f, box.bottom - 3.5f, 9f, Color.BLACK, d.reg, Paint.Align.RIGHT)
        c.restore()
    }

    private fun line(c: Canvas, path: Path, col: Int, w: Float) {
        p.style = Paint.Style.STROKE; p.strokeWidth = w; p.strokeJoin = Paint.Join.ROUND; p.color = col
        c.drawPath(path, p)
    }

    private fun near(l: TripLog): Sample? {
        if (l.samples.isEmpty()) return null
        var i = l.samples.binarySearchBy(cursor) { it.t }
        if (i < 0) i = -i - 1
        val a = l.samples.getOrNull(i - 1); val b = l.samples.getOrNull(i)
        return if (a == null) b else if (b == null || abs(a.t - cursor) <= abs(b.t - cursor)) a else b
    }

    private fun drawDetail(c: Canvas, t: Trip) {
        hit(76f, 12f, 138f, 50f) { close() }
        hit(140f, 12f, 570f, 50f) { host.renameTrip(t) }
        if (bigMap && hasRoute) {
            val box = RectF(84f, 62f, 832f, 378f)
            drawMap(c, box)
            d.rr(c, 706f, 70f, 824f, 98f, 9f, Color.argb(225, 14, 17, 22))
            d.text(c, "✕ Kiçilt", 765f, 88.5f, 13f, Pal.ink, d.bold, Paint.Align.CENTER)
            hit(84f, 62f, 832f, 378f) { bigMap = false }
            return
        }
        val tiles = listOf(
            "Məsafə" to "${n1(t.totalKm)} km", "Müddət" to durLabel(t.durMs), "Yanacaq" to fuel(t),
            "Orta sərfiyyat" to (t.avg?.let { "${n1(it)} L/100" } ?: "--"), "Maks sürət" to "${t.maxSpd.toInt()} km/s",
            "Sürüş xalı" to (if (t.score > 0) "${n1(t.score)} / 10" else "--"),
        )
        for ((i, e) in tiles.withIndex()) {
            val x = 84f + i * 125.6f
            d.card(c, x, 62f, x + 120f, 110f)
            d.text(c, e.first, x + 11f, 80f, 10.5f, Pal.muted)
            d.text(c, d.fit(e.second, 14.5f, 102f, d.bold), x + 11f, 99f, 14.5f, if (i == 5) scoreCol(t.score) else Pal.ink, d.bold)
        }
        d.card(c, 84f, 118f, 562f, 378f)
        d.card(c, 570f, 118f, 832f, 378f)
        val l = log
        if (l == null) { d.text(c, "Yüklənir…", 323f, 240f, 13f, Pal.dim, d.med, Paint.Align.CENTER); return }
        drawChart(c, l)
        val names = listOf("Hadisələr", "Marşrut", "Xal", "Probka")
        var x = 578f
        for ((i, s) in names.withIndex()) x = chip(c, x, 128f, s, tab == i) { tab = i }
        when (tab) { 0 -> drawEvents(c, l); 1 -> drawRoute(c, t); 2 -> drawScore(c); else -> drawJams(c) }
    }

    private fun drawChart(c: Canvas, l: TripLog) {
        var lx = cx0
        for ((s, col) in listOf("Sürət" to Pal.blue, "Dövr" to Pal.purple, "Temperatur" to Pal.green, "Bağlantı yoxdur" to Pal.red)) {
            p.style = Paint.Style.FILL; p.color = col; c.drawCircle(lx + 3f, 131f, 3f, p)
            lx += 10f + d.text(c, s, lx + 10f, 134.5f, 10f, Pal.muted) + 14f
        }
        p.style = Paint.Style.FILL; p.color = withAlpha(Pal.red, 0.16f)
        for ((a, b) in gaps) c.drawRect(xOf(a), cy0, max(xOf(a) + 1.5f, xOf(b)), cy1, p)
        for (s in detailSegs) { p.color = flowCol(s.kind); c.drawRect(xOf(s.from), cy1 + 7f, xOf(s.to), cy1 + 11f, p) }
        p.color = Pal.line
        for (i in 0..3) { val y = cy0 + (cy1 - cy0) * i / 3f; c.drawRect(cx0, y, cx1, y + 0.8f, p) }
        line(c, pRpm, withAlpha(Pal.purple, 0.7f), 1.2f); line(c, pTmp, Pal.green, 1.4f); line(c, pSpd, Pal.blue, 1.8f)
        val cx = xOf(cursor)
        p.style = Paint.Style.FILL; p.color = Pal.ink
        c.drawRect(cx - 0.8f, cy0 - 2f, cx + 0.8f, cy1 + 2f, p); c.drawCircle(cx, cy1 + 2f, 4f, p)

        // secilmis anda butun parametrler
        d.text(c, hms.format(Date(cursor)), cx0, 286f, 13f, Pal.ink, d.bold)
        val s = near(l)
        val v = if (s != null && abs(s.t - cursor) <= 6000) s.v else emptyMap()
        val noLink = gaps.any { cursor >= it.first && cursor <= it.second }
        d.text(c, if (noLink) "Bu anda adapterlə bağlantı yox idi" else "Vaxtı seçmək üçün barmağınızı qrafikdə sürüşdürün",
            168f, 286f, 10.5f, if (noLink) Pal.red else Pal.dim)
        fun g(k: String, dp: Int, u: String): String = v[k]?.let { String.format(Locale.US, "%.${dp}f", it) + u } ?: "--"
        val cells = listOf(
            "Sürət" to (if ("spd" in v) g("spd", 0, " km/s") else g("gs", 0, " km/s")), "Dövr" to g("rpm", 0, ""), "Temperatur" to g("tmp", 0, "°C"),
            "Gərginlik" to g("vlt", 1, " V"), "Drossel" to g("thr", 0, " %"), "Yüklənmə" to g("lod", 0, " %"),
            "Sərfiyyat" to g("lh", 1, " L/saat"), "Hava sərfi" to g("maf", 1, " q/s"), "Lyambda" to g("lam", 2, " V"),
            "Məsafə" to g("km", 1, " km"), "Yanacaq" to g("l", 2, " L"), "İstiqamət" to (v["brg"]?.let { dirName(it) } ?: "--"),
        )
        for ((i, e) in cells.withIndex()) {
            val x = cx0 + (i % 6) * 76f; val y = 308f + (i / 6) * 36f
            d.text(c, d.fit(e.first, 10f, 72f), x, y, 10f, Pal.muted)
            d.text(c, d.fit(e.second, 12f, 73f, d.bold), x, y + 15f, 12f, Pal.ink, d.bold)
        }
    }

    private fun evCol(e: Ev) = when (e) {
        Ev.LOST -> Pal.red; Ev.BACK -> Pal.green; Ev.WARN -> Pal.yellow; Ev.DRIVE -> Pal.orange; Ev.APP -> Pal.purple; else -> Pal.blue
    }

    private fun drawEvents(c: Canvas, l: TripLog) {
        val top = 160f; val bot = 372f
        val hs = l.events.map { 14f + d.wrap(it.msg, 11f, 158f).size * 13f }
        evMax = max(0f, hs.sum() - (bot - top)); evScroll = evScroll.coerceIn(0f, evMax)
        c.save(); c.clipRect(572f, top, 830f, bot)
        var y = top - evScroll
        for ((i, e) in l.events.withIndex()) {
            val h = hs[i]
            if (y + h > top && y < bot) {
                if (e.t == cursor) d.rr(c, 576f, y, 826f, y + h, 6f, gray)
                p.style = Paint.Style.FILL; p.color = evCol(e.type); c.drawCircle(586f, y + 13f, 3f, p)
                d.text(c, hms.format(Date(e.t)), 594f, y + 17f, 10.5f, Pal.muted, d.mono)
                for ((j, s) in d.wrap(e.msg, 11f, 158f).withIndex()) d.text(c, s, 654f, y + 17f + j * 13f, 11f, d.soft)
                hit(572f, max(top, y), 830f, min(bot, y + h)) { cursor = e.t }
            }
            y += h
        }
        c.restore()
    }

    private fun drawRoute(c: Canvas, t: Trip) {
        if (!hasRoute) {
            d.text(c, "GPS marşrutu yazılmayıb", 701f, 250f, 12f, Pal.dim, d.med, Paint.Align.CENTER); return
        }
        drawMap(c, smallMap)
        hit(smallMap.left, smallMap.top, smallMap.right, smallMap.bottom) { bigMap = true }
        d.text(c, d.fit("GPS yolu ${n1(t.gpsKm)} km · böyütmək üçün toxunun", 10.5f, 246f), 580f, 370f, 10.5f, Pal.muted)
    }

    private fun drawJams(c: Canvas) {
        val s = detailSegs
        d.text(c, "Probka ${durLabel(flowMs(s, Flow.JAM).toDouble())} · yavaş ${durLabel(flowMs(s, Flow.SLOW).toDouble())}", 580f, 170f, 11.5f, Pal.ink, d.bold)
        d.text(c, "Rahat ${durLabel(flowMs(s, Flow.FREE).toDouble())} · toxunun: o anın datası", 580f, 185f, 10f, Pal.muted)
        val top = 194f; val bot = 372f; val h = 22f
        jamMax = max(0f, s.size * h - (bot - top)); jamScroll = jamScroll.coerceIn(0f, jamMax)
        c.save(); c.clipRect(572f, top, 830f, bot)
        for ((i, x) in s.withIndex()) {
            val y = top + i * h - jamScroll
            if (y > bot || y + h < top) continue
            if (cursor >= x.from && cursor < x.to) d.rr(c, 576f, y, 826f, y + h, 6f, gray)
            p.style = Paint.Style.FILL; p.color = flowCol(x.kind); c.drawCircle(586f, y + 11f, 3.5f, p)
            d.text(c, "${hm(x.from)}–${hm(x.to)}", 596f, y + 15f, 10.5f, d.soft, d.mono)
            d.text(c, d.fit("${x.kind.title} · ${durLabel(x.ms.toDouble())}", 10.5f, 132f), 690f, y + 15f, 10.5f, Pal.ink)
            hit(572f, max(top, y), 830f, min(bot, y + h)) { cursor = x.from + min(x.ms / 2, 30_000L) }
        }
        c.restore()
    }

    private fun drawScore(c: Canvas) {
        val total = score.total
        if (total == null) {
            d.text(c, "Xal üçün məlumat azdır", 701f, 240f, 12f, Pal.dim, d.med, Paint.Align.CENTER)
            d.text(c, "(ən azı 0.5 km və 1 dəqiqə lazımdır)", 701f, 258f, 10.5f, Pal.dim, d.reg, Paint.Align.CENTER); return
        }
        for ((i, s) in score.parts.withIndex()) {
            val y = 172f + i * 26f
            d.text(c, d.fit(s.name, 11f, 190f), 582f, y, 11f, d.soft)
            d.text(c, d.fit(s.note, 10f, 190f), 582f, y + 11.5f, 10f, Pal.dim)
            d.text(c, if (s.minus > 0) "−${n1(s.minus)}" else "0", 818f, y + 5f, 13f, if (s.minus > 0) Pal.red else Pal.green, d.bold, Paint.Align.RIGHT)
        }
    }

    // ================= toxunma =================
    fun touch(action: Int, x: Float, y: Float) {
        val inChart = detail != null && !bigMap && log != null && downX in 84f..562f && downY in 136f..272f
        when (action) {
            MotionEvent.ACTION_DOWN -> {
                downX = x; downY = y; lastY = y; moved = false
                if (detail != null && !bigMap && log != null && x in 84f..562f && y in 136f..272f) seek(x)
            }
            MotionEvent.ACTION_MOVE -> {
                if (abs(y - downY) > 6f || abs(x - downX) > 6f) moved = true
                if (inChart) seek(x)
                else if (moved) {
                    val dy = lastY - y
                    if (detail == null && (compare || downX > 354f)) scroll = (scroll + dy).coerceIn(0f, maxScroll)
                    else if (detail != null && downX > 570f && tab == 0) evScroll = (evScroll + dy).coerceIn(0f, evMax)
                    else if (detail != null && downX > 570f && tab == 3) jamScroll = (jamScroll + dy).coerceIn(0f, jamMax)
                }
                lastY = y
            }
            MotionEvent.ACTION_UP -> if (!moved && !inChart) hits.lastOrNull { it.r.contains(x, y) }?.run?.invoke()
        }
        d.invalidate()
    }

    private fun seek(x: Float) { cursor = t0 + ((t1 - t0) * ((x - cx0) / (cx1 - cx0)).coerceIn(0f, 1f).toDouble()).toLong() }
}
