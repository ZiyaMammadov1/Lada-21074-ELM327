package az.vazpanel

import android.graphics.Canvas
import android.graphics.Paint
import kotlin.math.ceil
import kotlin.math.max

/** Analiz hissesinin Activity-den istediyi isler. */
interface AnalysisHost : SectionHost {
    fun loadTrip(id: String, done: (TripLog) -> Unit)
}

/** Gedislerin ve yollarin ortaq baxisi: probka muqayisesi ve cixis saatlari. */
class AnalysisView(d: DashView, private val host: AnalysisHost, private val filter: TripFilter,
    private val trips: () -> List<Trip>, private val open: (Trip) -> Unit) : SectionView(d) {
    var book = RouteBook()
    var times = false; private set
    var filterOpen = false; private set
    private var dirAt = 0
    private val segs = HashMap<String, List<Seg>>()
    private val asked = HashSet<String>()

    fun forget() { segs.clear(); asked.clear() }

    override fun back(): Boolean {
        if (!filterOpen) return false
        filterOpen = false; d.invalidate(); return true
    }

    override fun content(c: Canvas) {
        if (filterOpen) { filterPanel(c, filter, filter.apply(trips()).size) { filterOpen = false; scroll = 0f }; return }
        d.card(c, 84f, 62f, 832f, 378f)
        var x = chip(c, 92f, 68f, "Probka müqayisəsi", !times) { times = false; scroll = 0f }
        x = chip(c, x, 68f, "Çıxış saatları", times) { times = true; scroll = 0f }
        if (times) timetable(c, x + 12f) else compare(c)
    }

    private fun segsOf(t: Trip): List<Seg>? {
        segs[t.id]?.let { return it }
        if (asked.add(t.id)) host.loadTrip(t.id) { l -> segs[t.id] = jamSegments(t, l); d.invalidate() }
        return segs[t.id]
    }

    private fun compare(c: Canvas) {
        val n = filter.count
        chip(c, 752f, 68f, if (n > 0) "Filtr · $n" else "Filtr", n > 0) { filterOpen = true }
        d.text(c, d.fit(filter.text(), 11.5f, 420f, d.bold), 740f, 84f, 11.5f, if (n > 0) Pal.amber else Pal.muted, d.bold, Paint.Align.RIGHT)
        val rows = filter.apply(trips())
        if (rows.isEmpty()) { empty(c, 458f, 230f, "Bu filtrə uyğun gediş yoxdur"); return }
        // butun setirler ucun eyni saat oxu: eyni saatlar alt-alta dusur
        val from = rows.minOf { minuteOfDay(it.start.toLong()) }
        val to = rows.maxOf { minuteOfDay(it.start.toLong()) + max(1.0, (it.end - it.start) / 60_000) }
        val step = listOf(10, 15, 30, 60, 120, 180, 360).firstOrNull { (to - from) / it <= 7 } ?: 360
        val a = (from / step).toInt() * step.toDouble()
        val b = (ceil(to / step) * step).let { if (it <= a) a + step else it }
        val bx0 = 180f; val bx1 = 700f
        fun xm(min: Double) = bx0 + ((min - a) / (b - a)).toFloat().coerceIn(0f, 1f) * (bx1 - bx0)

        var lx = 96f
        for (f in Flow.values()) {
            p.style = Paint.Style.FILL; p.color = flowCol(f); c.drawCircle(lx + 3f, 108f, 3f, p)
            lx += 10f + d.text(c, f.title, lx + 10f, 111.5f, 10f, Pal.muted) + 14f
        }
        var ax = a
        while (ax <= b + 0.1) {
            d.text(c, hm(ax), xm(ax), 130f, 10f, Pal.dim, d.reg, Paint.Align.CENTER)
            p.style = Paint.Style.FILL; p.color = Pal.line; c.drawRect(xm(ax), 135f, xm(ax) + 0.8f, 372f, p)
            ax += step
        }

        // bir gun = bir setir: gunun butun gedisleri oz saatlarinda
        val days = rows.sortedByDescending { it.start }.groupBy { dateLabel(it.start.toLong()).substringBeforeLast(' ') }.entries.toList()
        rows(c, days.size, 136f, 372f, 46f, 86f, 828f) { i, y ->
            val (day, list) = days[i]
            d.text(c, d.fit("$day · ${DAYS[weekday(list[0].start.toLong())]}", 11.5f, 80f, d.bold), 96f, y + 18f, 11.5f, Pal.ink, d.bold)
            d.text(c, "${list.size} gediş", 96f, y + 33f, 10.5f, Pal.muted)
            d.rr(c, bx0, y + 9f, bx1, y + 31f, 4f, gray)
            hit(86f, y, 178f, y + 46f) { open(list.last()) }
            var jam = 0L; var known = 0; var blind = 0; var loading = false
            for (t in list) {
                val st = t.start.toLong()
                val m0 = minuteOfDay(st)
                val x0 = xm(m0); val x1 = max(x0 + 2f, xm(m0 + max(0.0, t.end - t.start) / 60_000.0))
                val s = segsOf(t)
                if (s == null) { loading = true; p.style = Paint.Style.FILL; p.color = Pal.dim; c.drawRect(x0, y + 9f, x1, y + 31f, p) } else {
                    p.style = Paint.Style.FILL
                    for (seg in s) {
                        p.color = flowCol(seg.kind)
                        val from0 = xm(m0 + (seg.from - st) / 60_000.0)
                        c.drawRect(from0, y + 9f, max(from0 + 1f, xm(m0 + (seg.to - st) / 60_000.0)), y + 31f, p)
                    }
                    if (noData(s)) blind++ else { known++; jam += flowMs(s, Flow.JAM) }
                }
                // barmaq ucun en azi 24 vahid
                val mid = (x0 + x1) / 2; val half = max(12f, (x1 - x0) / 2)
                hit(mid - half, y, mid + half, y + 46f) { open(t) }
            }
            d.text(c, durLabel(list.sumOf { it.durMs }), 818f, y + 18f, 12f, Pal.ink, d.bold, Paint.Align.RIGHT)
            val (label, col) = when {
                loading -> "Yüklənir…" to Pal.dim
                known == 0 -> "məlumat yoxdur" to Pal.dim
                else -> "probka ${durLabel(jam.toDouble())}" + (if (blind > 0) " · natamam" else "") to (if (jam >= 60_000) Pal.red else Pal.green)
            }
            d.text(c, d.fit(label, 10.5f, 112f, d.bold), 818f, y + 33f, 10.5f, col, d.bold, Paint.Align.RIGHT)
        }
    }

    private fun timetable(c: Canvas, x: Float) {
        val dirs = book.directions
        if (dirs.isEmpty()) { empty(c, 458f, 230f, "Eyni yerlər arasında gediş yoxdur"); return }
        val dir = dirs[dirAt % dirs.size]
        val next = chip(c, x, 68f, d.fit(dir.name, 11f, 300f, d.bold) + if (dirs.size > 1) "  ▸" else "", false) { dirAt = (dirAt + 1) % dirs.size }
        // yerlere ad vermek (meselen: Ev, Is)
        chip(c, next, 68f, "⋯", false) {
            host.rename(listOf(
                Triple("Haradan (məsələn: Ev)", dir.from.key, if (dir.from.saved) dir.from.name else ""),
                Triple("Hara (məsələn: İş)", dir.to.key, if (dir.to.saved) dir.to.name else ""),
            ))
        }
        val all = slots(dir)
        // en cox gedis olan 8 cixis vaxti
        val cols = all.groupBy { it.slot }.entries.sortedByDescending { e -> e.value.sumOf { it.count } }.take(8).map { it.key }.sorted()
        val solid = all.filter { it.count >= MIN_SLOT }
        val lo = solid.minOfOrNull { it.dur } ?: 0.0; val hi = solid.maxOfOrNull { it.dur } ?: 0.0
        for ((j, s) in cols.withIndex()) d.text(c, slotName(s), 178f + j * 80f, 116f, 11f, Pal.muted, d.reg, Paint.Align.CENTER)
        for (day in 0..6) {
            val y = 122f + day * 28f
            d.text(c, DAYS[day], 100f, y + 17f, 11.5f, d.soft, d.bold)
            for ((j, s) in cols.withIndex()) {
                val cx = 140f + j * 80f
                val cell = all.firstOrNull { it.day == day && it.slot == s }
                val col = when {
                    cell == null || cell.count < MIN_SLOT -> Pal.dim
                    hi - lo < 180_000 -> Pal.green
                    cell.dur <= lo + (hi - lo) / 3 -> Pal.green
                    cell.dur >= hi - (hi - lo) / 3 -> Pal.red
                    else -> Pal.amber
                }
                d.rr(c, cx, y, cx + 76f, y + 25f, 6f, if (cell == null || cell.count < MIN_SLOT) gray else withAlpha(col, 0.2f))
                if (cell != null) d.text(c, "${Math.round(cell.dur / 60_000)} (${cell.count})", cx + 38f, y + 17f, 11.5f, col, d.bold, Paint.Align.CENTER)
            }
        }
        val advice = slotAdvice(dir).firstOrNull() ?: "Nəticə üçün eyni gün və vaxtda ən azı 3 gediş lazımdır."
        d.text(c, d.fit(advice, 12f, 716f, d.med), 100f, 339f, 12f, Pal.ink, d.med)
        d.text(c, "Dəqiqə (gediş sayı) · yalnız sizin gedişləriniz, canlı tıxac deyil", 100f, 366f, 10f, Pal.dim)
    }
}
