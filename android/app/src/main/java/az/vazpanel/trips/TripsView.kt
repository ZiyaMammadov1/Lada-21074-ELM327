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

/** Gedisler hissesinin Activity-den istediyi isler. */
interface TripsHost : SectionHost {
    val recorder: TripRecorder
    fun publicStorage(): Boolean
    fun gpsReady(): Boolean
    fun startTrip()
    fun stopTrip()
    fun pauseTrip()
    fun resumeTrip()
    fun loadTrip(id: String, done: (TripLog) -> Unit)
    fun renameTrip(t: Trip)
    fun joinTrips(first: Trip, second: Trip)
    fun deleteTrip(t: Trip)
    fun askStorage()
}

/** Gedisler: yazmaq (basla, fasile, bitir), tarixce, muqayise ve secilmis gedisin detallari. */
class TripsView(d: DashView, private val host: TripsHost) : SectionView(d) {
    var list: List<Trip> = emptyList()
    var detail: Trip? = null; private set
    private var log: TripLog? = null
    private var score = Score(null, emptyList())

    // siyahi
    private val periods = listOf("Hamısı", "Gün", "Həftə", "Ay")
    private var period = 0

    // muqayise gorunusu
    var compare = false; private set
    private var daypart = 0
    private var offset = 0
    /** 0 = bazar ertesi; bos = butun gunler. */
    private val days = HashSet<Int>()
    var filterOpen = false; private set
    private val segs = HashMap<String, List<Seg>>()
    private val asked = HashSet<String>()
    private var detailSegs: List<Seg> = emptyList()
    /** Detal butun eni tutur (xerite ve qrafik ucun). */
    var wide = false; private set
    /** Detalin sol kenari: genis rejimde siyahinin ustunu ortur. */
    private val dl get() = if (wide) 84f else 364f
    private val dr = 832f

    // detal
    private var cursor = 0L
    private var tab = 0
    private var evScroll = 0f; private var evMax = 0f
    private var t0 = 0L; private var t1 = 1L
    private val pSpd = Path(); private val pTmp = Path(); private val pRpm = Path()
    private var pts: List<Sample> = emptyList()
    private val hasRoute get() = pts.size >= 2
    private var gaps: List<Pair<Long, Long>> = emptyList()
    private val pane = MapPane(d) { z, x, y -> host.tile(z, x, y) }
    private var path: List<Pt> = emptyList()

    private val scaled = Path()
    private val stretch = android.graphics.Matrix()
    private val hms = SimpleDateFormat("HH:mm:ss", Locale.US)

    private val cx0 get() = dl + 12f
    private val cx1 get() = dr - 12f
    private val cy0 = 194f; private val cy1 = 252f   // qrafik sahesi

    private fun n1(x: Double) = String.format(Locale.US, "%.1f", x)
    private fun n2(x: Double) = String.format(Locale.US, "%.2f", x)
    private fun scoreCol(s: Double) = when { s <= 0 -> Pal.dim; s >= 8 -> Pal.green; s >= 6 -> Pal.yellow; s >= 4 -> Pal.orange; else -> Pal.red }

    fun open(t: Trip) {
        detail = t; log = null; evScroll = 0f; detailSegs = emptyList(); score = if (t.taxi) Score(null, emptyList()) else scoreTrip(t)
        compare = false
        host.loadTrip(t.id) { l -> if (detail === t) { log = l; prepare(t, l); d.invalidate() } }
        d.invalidate()
    }

    fun close() { detail = null; log = null; wide = false }

    override fun mapAt(x: Float, y: Float) = if (shownMap && pane.box.contains(x, y)) pane else null

    /** Trip-ler deyisib (birlesdirilib): kohne hesablamalar atilir. */
    fun forget() { segs.clear(); asked.clear() }

    override fun back(): Boolean {
        if (filterOpen) { filterOpen = false; d.invalidate(); return true }
        if (wide) { wide = false; d.invalidate(); return true }
        if (compare) { compare = false; scroll = 0f; d.invalidate(); return true }
        return false
    }

    // ================= cekme =================
    override fun content(c: Canvas) {
        if (filterOpen) { drawFilter(c); return }
        if (compare) { drawCompare(c); return }
        // secilen gedis silinib ve ya siyahi yenilenibse
        val sel = detail
        if (sel != null && list.none { it === sel }) { close(); list.firstOrNull { it.id == sel.id }?.let { open(it) } }
        if (detail == null) filtered().firstOrNull()?.let { open(it) }
        if (!wide) drawList(c)
        val t = detail
        if (t != null) drawDetail(c, t) else {
            d.card(c, dl, 62f, dr, 378f)
            empty(c, (dl + dr) / 2, 210f, if (list.isEmpty()) "Hələ gediş yoxdur" else "Soldan gediş seçin")
        }
    }

    private val dayparts = listOf("Bütün saatlar", "12:00-dək", "12:00-dan sonra")

    private fun activeFilters() = listOf(period != 0, days.isNotEmpty(), daypart != 0).count { it }

    private fun setPeriod(i: Int) { period = i; offset = 0; scroll = 0f }

    /** Secilmis gunun, heftenin ve ya ayin tarixi. */
    private fun periodTitle(): String {
        val (from, to) = period(period - 1, offset, System.currentTimeMillis())
        val f = SimpleDateFormat(if (period == 3) "MM.yyyy" else "dd.MM", Locale.US)
        return if (period == 2) "${f.format(Date(from))} – ${f.format(Date(to - 1))}" else f.format(Date(from))
    }

    private fun resetFilters() { period = 0; offset = 0; days.clear(); daypart = 0; scroll = 0f }

    private fun filterText(): String {
        val parts = ArrayList<String>()
        if (period != 0) parts += "${periods[period]} ${periodTitle()}"
        if (days.isNotEmpty()) parts += days.sorted().joinToString(", ") { DAYS[it] }
        if (daypart != 0) parts += dayparts[daypart]
        return if (parts.isEmpty()) "Bütün trip-lər" else parts.joinToString(" · ")
    }

    private fun pill(c: Canvas, x: Float, y: Float, w: Float, s: String, on: Boolean, run: () -> Unit) {
        d.rr(c, x, y, x + w, y + 38f, 11f, if (on) withAlpha(Pal.green, 0.22f) else gray)
        d.text(c, d.fit(s, 13.5f, w - 10f, d.bold), x + w / 2, y + 24f, 13.5f, if (on) Pal.green else d.soft, d.bold, Paint.Align.CENTER)
        hit(x, y - 3f, x + w, y + 41f, run)
    }

    private fun drawFilter(c: Canvas) {
        d.card(c, 84f, 62f, 832f, 378f)
        fun label(s: String, y: Float) = d.text(c, s, 100f, y, 12f, Pal.muted, d.bold)
        label("Dövr", 86f)
        for ((i, s) in periods.withIndex()) pill(c, 100f + i * 120f, 94f, 112f, s, period == i) { setPeriod(i) }
        label("Həftənin günü (bir neçəsini seçmək olar)", 154f)
        pill(c, 100f, 162f, 84f, "Hamısı", days.isEmpty()) { days.clear(); scroll = 0f }
        for ((i, s) in DAYS.withIndex()) pill(c, 192f + i * 89f, 162f, 82f, s, i in days) { if (!days.remove(i)) days.add(i); scroll = 0f }
        label("Çıxış saatı", 222f)
        for ((i, s) in dayparts.withIndex()) pill(c, 100f + i * 168f, 230f, 160f, s, daypart == i) { daypart = i; scroll = 0f }
        button(c, 524f, 340f, 628f, 370f, "Sıfırla", Pal.muted) { resetFilters() }
        button(c, 636f, 340f, 816f, 370f, "Göstər · ${filtered().size} trip", Pal.green) { filterOpen = false }
    }

    /** Siyahinin ustunde: yazma idaresi. Yeni siyahinin baslama yerini qaytarir. */
    private fun drawRecord(c: Canvas): Float {
        val r = host.recorder
        val t = r.trip
        if (t == null) {
            button(c, 92f, 68f, 348f, 100f, "▶  Trip başlat", Pal.green) { host.startTrip() }
            return 106f
        }
        val now = System.currentTimeMillis()
        val link = r.linked && !t.paused
        p.style = Paint.Style.FILL; p.color = if (link) Pal.green else Pal.amber; c.drawCircle(98f, 74f, 4f, p)
        val gps = when {
            t.paused -> ""
            r.fix != null && now - r.fix!!.t < 10_000 -> ""
            !t.demo && !host.gpsReady() -> " · GPS icazəsi yox"
            else -> " · GPS axtarılır"
        }
        val state = if (t.paused) "Fasilə · ${durLabel(now - t.pauseAt)}" else if (link) (if (t.taxi) "Taksi yazılır" else "Trip yazılır") else "Adaptersiz: GPS yazır"
        d.text(c, d.fit(state + (if (t.demo) " · demo" else "") + gps, 11f, 240f, d.bold), 108f, 78f, 11f, if (link) Pal.green else Pal.amber, d.bold)
        val time = clock((if (t.paused) t.pauseAt else now.toDouble()) - t.start - t.pausedMs)
        d.text(c, "${n1(r.kmNow(now))} km · $time", 96f, 100f, 18f, Pal.ink, d.bold)
        actions(c, 92f, 348f, 107f, listOf(
            if (t.paused) Triple("Davam et", Pal.green, { host.resumeTrip() }) else Triple("Fasilə", Pal.amber, { host.pauseTrip() }),
            Triple("Bitir", Pal.red, { host.stopTrip() }),
        ))
        return 143f
    }

    private fun clock(ms: Double): String {
        val s = (max(0.0, ms) / 1000).toLong()
        return if (s >= 3600) String.format(Locale.US, "%d:%02d:%02d", s / 3600, s % 3600 / 60, s % 60) else String.format(Locale.US, "%02d:%02d", s / 60, s % 60)
    }

    private fun filtered(): List<Trip> {
        val range = if (period == 0) null else period(period - 1, offset, System.currentTimeMillis())
        return list.filter {
            val at = it.start.toLong()
            (range == null || (at >= range.first && at < range.second)) && (days.isEmpty() || weekday(at) in days) && (daypart == 0 || (minuteOfDay(at) < 720) == (daypart == 1))
        }
    }

    /** OBD melumati olmayan trip ucun "0.00 L" yazilmir. */
    private fun fuel(t: Trip) = if (t.taxi || t.liters < 0.005) "--" else "${n2(t.liters)} L"

    private fun drawList(c: Canvas) {
        d.card(c, 84f, 62f, 356f, 378f)
        var y = drawRecord(c)
        val n = activeFilters()
        val fx = chip(c, 92f, y, if (n > 0) "Filtr · $n" else "Filtr", n > 0) { filterOpen = true }
        chip(c, fx, y, "Müqayisə ›", false) { compare = true; scroll = 0f }
        y += 29f
        var x = 92f
        for ((i, s) in periods.withIndex()) x = chip(c, x, y, s, period == i) { setPeriod(i) }
        y += 29f
        if (period != 0) {
            chip(c, 92f, y, "‹", false) { offset--; scroll = 0f }
            d.text(c, periodTitle(), 220f, y + 16f, 12f, Pal.ink, d.bold, Paint.Align.CENTER)
            chip(c, 326f, y, "›", false) { if (offset < 0) offset++; scroll = 0f }
            y += 29f
        }

        val rows = filtered()
        // cemler: serfiyyat OBD melumati olan gedislerden hesablanir
        val fueled = rows.filter { it.avg != null }
        val litres = fueled.sumOf { it.liters }
        val obdKm = fueled.sumOf { it.km }
        d.text(c, d.fit("${rows.size} trip · ${n1(rows.sumOf { it.totalKm })} km · ${durLabel(rows.sumOf { it.durMs })}", 11f, 256f, d.bold), 94f, y + 9f, 11f, Pal.ink, d.bold)
        d.text(c, if (obdKm > 0) "Benzin ${n1(litres)} L · ${n1(litres / obdKm * 100)} L/100 km" else "Benzin məlumatı yoxdur", 94f, y + 23f, 11f, Pal.muted)
        y += 30f

        val pub = host.publicStorage()
        val bot = if (pub) 374f else 358f
        if (!pub) {
            d.text(c, d.fit("Yaddaş: tətbiqin daxili · dəyiş ›", 10.5f, 250f), 94f, 372f, 10.5f, Pal.amber)
            hit(88f, 360f, 352f, 378f) { host.askStorage() }
        }
        if (rows.isEmpty()) {
            empty(c, 220f, y + 34f, if (list.isEmpty()) "Hələ trip yoxdur" else "Filtrə uyğun yoxdur")
            return
        }
        rows(c, rows.size, y, bot, 42f) { i, ry ->
            val t = rows[i]
            d.rr(c, 92f, ry + 2f, 348f, ry + 40f, 9f, if (t === detail) withAlpha(Pal.green, 0.18f) else gray)
            val sc = scoreCol(t.score)
            d.text(c, if (t.score > 0) n1(t.score) else "--", 330f, ry + 26f, 13f, sc, d.bold, Paint.Align.CENTER)
            d.text(c, d.fit(t.label + (if (t.demo) " (demo)" else ""), 11.5f, 208f, d.bold), 100f, ry + 17f, 11.5f, Pal.ink, d.bold)
            val use = t.avg?.let { " · ${fuel(t)}" } ?: ""
            d.text(c, d.fit("${n1(t.totalKm)} km · ${durLabel(t.durMs)}$use", 10.5f, 208f), 100f, ry + 33f, 10.5f, Pal.muted)
            hit(92f, ry, 348f, ry + 42f) { open(t) }
        }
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
        d.text(c, d.fit(filterText(), 12.5f, 500f, d.bold), 96f, 88f, 12.5f, if (activeFilters() > 0) Pal.amber else Pal.ink, d.bold)
        chip(c, 752f, 72f, "‹ Siyahı", false) { compare = false; scroll = 0f }
        chip(c, 688f, 72f, "Filtr", activeFilters() > 0) { filterOpen = true }
        if (activeFilters() > 0) chip(c, 610f, 72f, "✕ Sıfırla", false) { resetFilters() }

        val rows = filtered()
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
                val x = (s.t - t0).toFloat() / (t1 - t0); val y = cy1 - (cy1 - cy0) * (v / top).toFloat().coerceIn(0f, 1f)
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
        path = pts.map { Pt(it.v["lat"]!!, it.v["lon"]!!) }
        pane.reset()
        // OBD hec olmayan trip-de butun qrafik "baglanti yoxdur" kimi boyanmir
        if (t.dataMs == 0.0) gaps = emptyList()
        detailSegs = jamSegments(t, l)
        segs[t.id] = detailSegs
    }

    private fun drawMap(c: Canvas, box: RectF) {
        val cursorAt = cursor
        shownMap = true
        pane.fit(box, path, detail?.id ?: "")
        val dots = ArrayList<Triple<Pt, Int, Float>>()
        dots += Triple(path.first(), Color.rgb(22, 140, 70), 5.5f)
        dots += Triple(path.last(), Color.rgb(200, 30, 30), 5.5f)
        pts.minByOrNull { abs(it.t - cursorAt) }?.let {
            val at = Pt(it.v["lat"]!!, it.v["lon"]!!)
            dots += Triple(at, Color.BLACK, 4.5f); dots += Triple(at, Color.WHITE, 3f)
        }
        pane.draw(c, listOf(MapLine(path, Color.rgb(30, 90, 230), 3f)), dots)
    }

    private fun line(c: Canvas, path: Path, col: Int, w: Float) {
        p.style = Paint.Style.STROKE; p.strokeWidth = w; p.strokeJoin = Paint.Join.ROUND; p.color = col
        stretch.setScale(cx1 - cx0, 1f); stretch.postTranslate(cx0, 0f)
        path.transform(stretch, scaled)
        c.drawPath(scaled, p)
    }

    private fun near(l: TripLog): Sample? {
        if (l.samples.isEmpty()) return null
        var i = l.samples.binarySearchBy(cursor) { it.t }
        if (i < 0) i = -i - 1
        val a = l.samples.getOrNull(i - 1); val b = l.samples.getOrNull(i)
        return if (a == null) b else if (b == null || abs(a.t - cursor) <= abs(b.t - cursor)) a else b
    }

    private fun drawDetail(c: Canvas, t: Trip) {
        d.card(c, dl, 62f, dr, 378f)
        // baslik: ad ve bu gedisle edile bilen isler
        var bx = dr - 6f
        fun act(s: String, w: Float, col: Int, run: () -> Unit) { button(c, bx - w, 68f, bx, 96f, s, col, run); bx -= w + 6f }
        act(if (wide) "⤡" else "⤢", 32f, Pal.muted) { wide = !wide }
        act("Sil", 46f, Pal.red) { host.deleteTrip(t) }
        previousOf(t, list)?.let { prev -> act("Birləşdir ↑", 88f, Pal.amber) { host.joinTrips(prev, t) } }
        d.text(c, d.fit(t.label + (if (t.demo) " (demo)" else "") + "  ✎", 13.5f, bx - dl - 18f, d.bold), dl + 12f, 87f, 13.5f, Pal.ink, d.bold)
        hit(dl, 64f, bx, 100f) { host.renameTrip(t) }

        var tiles = listOf(
            "Məsafə" to "${n1(t.totalKm)} km", "Müddət" to durLabel(t.durMs), "Yanacaq" to fuel(t),
            "L/100 km" to (t.avg?.let { n1(it) } ?: "--"), "Maks" to "${t.maxSpd.toInt()} km/s",
            "Xal" to (if (t.score > 0) "${n1(t.score)}/10" else "--"),
        )
        // adaptersiz trip: yanacaq ve xal evezine GPS-den cixan gostericiler
        val gpsOnly = t.dataMs == 0.0
        if (gpsOnly) tiles = tiles.take(2) + listOf(
            "Orta sürət" to (if (t.durMs > 60_000) "${(t.totalKm / (t.durMs / 3.6e6)).toInt()} km/s" else "--"),
            "Maks" to "${t.maxSpd.toInt()} km/s",
            "Probka" to durLabel(flowMs(detailSegs, Flow.JAM).toDouble()),
            "Yavaş" to durLabel(flowMs(detailSegs, Flow.SLOW).toDouble()))
        val tw = (dr - dl - 20f) / 6
        for ((i, e) in tiles.withIndex()) {
            val x = dl + 12f + i * tw
            d.text(c, e.first, x, 112f, 10f, Pal.muted)
            d.text(c, d.fit(e.second, 12.5f, tw - 4f, d.bold), x, 128f, 12.5f, if (i == 5 && !gpsOnly) scoreCol(t.score) else Pal.ink, d.bold)
        }
        var x = dl + 10f
        for ((i, s) in listOf("Xəritə", "Qrafik", "Gedişat", "Xal").withIndex()) x = chip(c, x, 136f, s, tab == i) { tab = i; evScroll = 0f }
        val l = log
        if (l == null) { empty(c, (dl + dr) / 2, 260f, "Yüklənir…"); return }
        when (tab) { 0 -> drawRoute(c, t); 1 -> drawChart(c, l); 2 -> drawTimeline(c, l); else -> drawScore(c) }
    }

    private fun drawChart(c: Canvas, l: TripLog) {
        // iki izah setri: yuxaridaki xetler ve qrafikin altindaki yol zolagi
        var lx = cx0 + 40f
        d.text(c, "Xətlər:", cx0, 172.5f, 10f, Pal.ink, d.bold)
        for ((s, col) in listOf("Sürət" to Pal.blue, "Dövr" to Pal.purple, "Temperatur" to Pal.green, "Bağlantı yoxdur" to Pal.red)) {
            p.style = Paint.Style.FILL; p.color = col; c.drawRect(lx, 168f, lx + 10f, 170.5f, p)
            lx += 14f + d.text(c, s, lx + 14f, 172.5f, 10f, Pal.muted) + 12f
        }
        lx = cx0 + 40f
        d.text(c, "Yol:", cx0, 186.5f, 10f, Pal.ink, d.bold)
        for (k in Flow.values()) {
            val s = k.title + when (k) { Flow.SLOW -> " (10–25)"; Flow.JAM -> " (<10 km/s)"; else -> "" }
            p.style = Paint.Style.FILL; p.color = flowCol(k); c.drawRect(lx, 180f, lx + 10f, 186f, p)
            lx += 14f + d.text(c, s, lx + 14f, 186.5f, 10f, Pal.muted) + 12f
        }
        p.style = Paint.Style.FILL; p.color = withAlpha(Pal.red, 0.16f)
        for ((a, b) in gaps) c.drawRect(xOf(a), cy0, max(xOf(a) + 1.5f, xOf(b)), cy1, p)
        for (s in detailSegs) { p.color = flowCol(s.kind); c.drawRect(xOf(s.from), cy1 + 6f, xOf(s.to), cy1 + 13f, p) }
        p.color = Pal.line
        for (i in 0..3) { val y = cy0 + (cy1 - cy0) * i / 3f; c.drawRect(cx0, y, cx1, y + 0.8f, p) }
        // xetler 0..1 araliginda hazirlanib: eni deyisende yeniden hesablamaq lazim deyil
        line(c, pRpm, withAlpha(Pal.purple, 0.7f), 1.2f); line(c, pTmp, Pal.green, 1.4f); line(c, pSpd, Pal.blue, 1.8f)
        val cx = xOf(cursor)
        p.style = Paint.Style.FILL; p.color = Pal.ink
        c.drawRect(cx - 0.8f, cy0 - 2f, cx + 0.8f, cy1 + 2f, p); c.drawCircle(cx, cy1 + 2f, 4f, p)

        // secilmis anda butun parametrler
        d.text(c, hms.format(Date(cursor)), cx0, 282f, 13f, Pal.ink, d.bold)
        val s = near(l)
        val v = if (s != null && abs(s.t - cursor) <= 6000) s.v else emptyMap()
        val noLink = gaps.any { cursor >= it.first && cursor <= it.second }
        d.text(c, if (noLink) "Bu anda adapterlə bağlantı yox idi" else if (log?.samples?.any { "spd" in it.v } != true) "Adaptersiz trip: sürət və yer GPS-dəndir" else "Vaxtı seçmək üçün barmağınızı qrafikdə sürüşdürün",
            cx0 + 72f, 282f, 10.5f, if (noLink) Pal.red else Pal.dim)
        fun g(k: String, dp: Int, u: String): String = v[k]?.let { String.format(Locale.US, "%.${dp}f", it) + u } ?: "--"
        val cells = listOf(
            "Sürət" to (if ("spd" in v) g("spd", 0, " km/s") else g("gs", 0, " km/s")), "Dövr" to g("rpm", 0, ""), "Temperatur" to g("tmp", 0, "°C"),
            "Gərginlik" to g("vlt", 1, " V"), "Drossel" to g("thr", 0, " %"), "Yüklənmə" to g("lod", 0, " %"),
            "Sərfiyyat" to g("lh", 1, " L/saat"), "Məsafə" to g("km", 1, " km"), "Yanacaq" to g("l", 2, " L"),
        )
        for ((i, e) in cells.withIndex()) {
            val w = (cx1 - cx0) / 5
            val x = cx0 + (i % 5) * w; val y = 304f + (i / 5) * 36f
            d.text(c, d.fit(e.first, 10f, w - 4f), x, y, 10f, Pal.muted)
            d.text(c, d.fit(e.second, 12f, w - 4f, d.bold), x, y + 15f, 12f, Pal.ink, d.bold)
        }
    }

    private fun evCol(e: Ev) = when (e) {
        Ev.LOST -> Pal.red; Ev.BACK -> Pal.green; Ev.WARN -> Pal.yellow; Ev.DRIVE -> Pal.orange; Ev.APP -> Pal.purple; else -> Pal.blue
    }

    private class Row(val at: Long, val col: Int, val msg: String, val seek: Long)

    /** Probkalar, fasileler ve xeberdarliqlar vaxt sirasi ile. */
    private fun drawTimeline(c: Canvas, l: TripLog) {
        val s = detailSegs
        d.text(c, "Probka ${durLabel(flowMs(s, Flow.JAM).toDouble())} · yavaş ${durLabel(flowMs(s, Flow.SLOW).toDouble())}", dl + 12f, 176f, 11.5f, Pal.ink, d.bold)
        val rows = (l.events.map { Row(it.t, evCol(it.type), it.msg, it.t) } +
            s.filter { it.kind == Flow.JAM || it.kind == Flow.SLOW }.map {
                Row(it.from, flowCol(it.kind), "${it.kind.title} ${hm(it.from)}–${hm(it.to)} · ${durLabel(it.ms.toDouble())}", it.from + min(it.ms / 2, 30_000L))
            }).sortedBy { it.at }
        val top = 186f; val bot = 372f
        val tw = dr - dl - 96f
        val hs = rows.map { 8f + d.wrap(it.msg, 11f, tw).size * 14f }
        evMax = max(0f, hs.sum() - (bot - top)); evScroll = evScroll.coerceIn(0f, evMax)
        var y = top - evScroll
        for ((i, e) in rows.withIndex()) {
            val h = hs[i]
            if (y >= top - 0.5f && y + h <= bot + 0.5f) {
                if (e.seek == cursor) d.rr(c, dl + 6f, y, dr - 6f, y + h, 6f, gray)
                p.style = Paint.Style.FILL; p.color = e.col; c.drawCircle(dl + 16f, y + 12f, 3f, p)
                d.text(c, hms.format(Date(e.at)), dl + 24f, y + 16f, 10.5f, Pal.muted, d.mono)
                for ((j, line) in d.wrap(e.msg, 11f, tw).withIndex()) d.text(c, line, dl + 86f, y + 16f + j * 14f, 11f, d.soft)
                // hadiseye toxunanda qrafik ve xerite hemin ana kecir
                hit(dl, y, dr, y + h) { cursor = e.seek }
            }
            y += h
        }
    }

    private fun drawRoute(c: Canvas, t: Trip) {
        if (!hasRoute) { empty(c, (dl + dr) / 2, 260f, "GPS marşrutu yazılmayıb"); return }
        val box = RectF(dl + 8f, 164f, dr - 8f, 356f)
        drawMap(c, box)
        pane.buttons(c) { l, t2, r, b, run -> hit(l, t2, r, b, run) }
        d.text(c, "GPS yolu ${n1(t.gpsKm)} km", dl + 12f, 371f, 10.5f, Pal.muted)
    }

    private fun drawScore(c: Canvas) {
        val total = score.total
        if (total == null) {
            empty(c, (dl + dr) / 2, 240f, "Xal üçün məlumat azdır")
            d.text(c, "(ən azı 0.5 km və 1 dəqiqə lazımdır)", (dl + dr) / 2, 260f, 10.5f, Pal.dim, d.reg, Paint.Align.CENTER); return
        }
        for ((i, s) in score.parts.withIndex()) {
            val y = 176f + i * 25f
            d.text(c, d.fit(s.name, 11f, 190f), dl + 14f, y, 11f, d.soft)
            d.text(c, d.fit(s.note, 10f, 260f), dl + 14f, y + 11.5f, 10f, Pal.dim)
            d.text(c, if (s.minus > 0) "−${n1(s.minus)}" else "0", dr - 14f, y + 5f, 13f, if (s.minus > 0) Pal.red else Pal.green, d.bold, Paint.Align.RIGHT)
        }
    }

    // ================= toxunma =================
    private fun inChart(x: Float, y: Float) = detail != null && !compare && !filterOpen && tab == 1 && log != null &&
        x >= dl && x <= dr && y >= 190f && y <= 272f

    /** Qrafikde barmaq vaxti secir. */
    override fun captured(action: Int, x: Float, y: Float): Boolean {
        if (!inChart(downX, downY)) return false
        if (action != MotionEvent.ACTION_UP) seek(x)
        return true
    }

    override fun drag(dy: Float) {
        if (compare || (!filterOpen && !wide && downX < 360f)) super.drag(dy)
        else if (tab == 2) evScroll = (evScroll + dy).coerceIn(0f, evMax)
    }

    private fun seek(x: Float) { cursor = t0 + ((t1 - t0) * ((x - cx0) / (cx1 - cx0)).coerceIn(0f, 1f).toDouble()).toLong() }
}
