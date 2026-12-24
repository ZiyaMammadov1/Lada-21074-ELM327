package az.vazpanel

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max

/** 9-cu sehife: marsrut muqayisesi (Trip sehifesinden acilir). */
class RoutesScreen(private val d: DashView, private val host: TripHost) {
    var book = RouteBook()
    private var dirAt = 0
    private var tab = 0
    private val map = MapPane(d) { z, x, y -> host.tile(z, x, y) }
    private var shownMap = false
    /** Yerler bolmesinde xeritenin merkezine getirilen yer; -1 = hamisi. */
    private var focus = -1
    /** Yollar bolmesinde secilen yol. */
    private var pick = 0
    /** 0 hamisi, 1 adli, 2 adsiz, 3 son 24 saatda yaranan. */
    private var roadFilter = 0
    /** Barmaq xeritenin ustundedirse, surusdurme ve yaxinlasdirma ona gedir. */
    fun mapAt(x: Float, y: Float) = if (shownMap && map.box.contains(x, y)) map else null
    private var kind = 1
    private var offset = 0
    private var scroll = 0f; private var maxScroll = 0f
    private class Hit(val r: RectF, val run: () -> Unit)
    private val hits = ArrayList<Hit>()
    private var downY = 0f; private var lastY = 0f; private var moved = false
    private val gray = Color.rgb(28, 32, 38)

    private fun hit(l: Float, t: Float, r: Float, b: Float, run: () -> Unit) { hits += Hit(RectF(l, t, r, b), run) }
    private fun min(ms: Double) = "${Math.round(ms / 60_000)} dəq"
    private fun lit(x: Double, approx: Boolean) = (if (approx) "≈" else "") + String.format(Locale.US, "%.1f L", x)

    private fun chip(c: Canvas, l: Float, y: Float, w: Float, s: String, on: Boolean, run: () -> Unit) {
        d.rr(c, l, y, l + w, y + 28f, 8f, if (on) withAlpha(Pal.green, 0.2f) else gray)
        d.text(c, d.fit(s, 11.5f, w - 10f, d.bold), l + w / 2, y + 18.5f, 11.5f, if (on) Pal.green else d.soft, d.bold, Paint.Align.CENTER)
        hit(l, y - 4f, l + w, y + 32f, run)
    }

    fun draw(c: Canvas) {
        hits.clear()
        shownMap = false
        val dirs = book.directions
        val dir = dirs.getOrNull(if (dirs.isEmpty()) 0 else dirAt % dirs.size)
        if (tab == 0) {
            var fx = 84f
            for ((i, e) in listOf("Hamısı" to 52f, "Adlı" to 44f, "Adsız" to 50f, "Son 24 saat" to 82f).withIndex()) {
                chip(c, fx, 62f, e.second, e.first, roadFilter == i) { roadFilter = i; pick = 0; scroll = 0f }
                fx += e.second + 4f
            }
        }
        if (tab == 2) {
            chip(c, 84f, 62f, 240f, dir?.let { "${it.name}  (${it.trips.size} gediş)" + if (dirs.size > 1) "  ▸" else "" } ?: "İstiqamət yoxdur", false) {
                if (dirs.isNotEmpty()) { dirAt = (dirAt + 1) % dirs.size; scroll = 0f; pick = 0 }
            }
        }
        for ((i, s) in listOf("Yollar", "Hesabat", "Cədvəl", "Yerlər").withIndex())
            chip(c, 332f + i * 126f, 62f, 120f, s, tab == i) { tab = i; scroll = 0f }
        d.card(c, 84f, 98f, 832f, 378f)
        if (book.trips.isEmpty()) {
            d.text(c, "Marşrut üçün GPS-li gediş hələ yoxdur", 458f, 230f, 14f, Pal.dim, d.med, Paint.Align.CENTER)
            d.text(c, "Trip yazılarkən GPS açıq olmalıdır", 458f, 252f, 11.5f, Pal.dim, d.reg, Paint.Align.CENTER)
            return
        }
        when (tab) {
            0 -> roads(c)
            1 -> report(c)
            2 -> timetable(c, dir)
            else -> places(c)
        }
    }

    private fun noDir(c: Canvas) = d.text(c, "Eyni yerlər arasında gediş yoxdur", 458f, 240f, 13f, Pal.dim, d.med, Paint.Align.CENTER)

    /** Tam gorunen setirler; qalani surusdurme ile. */
    private fun rows(c: Canvas, n: Int, top: Float, bot: Float, h: Float, row: (Int, Float) -> Unit) {
        maxScroll = max(0f, n * h - (bot - top)); scroll = scroll.coerceIn(0f, maxScroll)
        for (i in 0 until n) {
            val y = top + i * h - scroll
            if (y >= top - 0.5f && y + h <= bot + 0.5f) row(i, y)
        }
        if (maxScroll > 0) d.text(c, "↕", 826f, 374f, 10f, Pal.dim, d.reg, Paint.Align.RIGHT)
    }

    /** Solda yollarin siyahisi, sagda xerite; secilen yol qalin cekilir. */
    private fun roads(c: Canvas) {
        val colors = intArrayOf(Pal.blue, Pal.red, Pal.purple, Pal.orange, Pal.green)
        class Row(val dir: Direction, val v: Variant) {
            /** Eyni iki yer arasinda basqa yollar da varsa, en tez olani. */
            val best = dir.variants.size > 1 && v.dur == dir.variants.minOf { it.dur }
        }
        val now = System.currentTimeMillis()
        // butun istiqametlerin yollari, en son gedilen yuxarida
        val rowsData = book.directions.flatMap { d0 -> d0.variants.map { Row(d0, it) } }.filter {
            when (roadFilter) { 1 -> it.v.named; 2 -> !it.v.named; 3 -> now - it.v.created < 86_400_000L; else -> true }
        }.sortedByDescending { r -> r.v.trips.maxOf { it.start } }
        if (rowsData.isEmpty()) {
            d.text(c, if (book.directions.isEmpty()) "Eyni yerlər arasında gediş yoxdur" else "Bu filtrə uyğun yol yoxdur", 458f, 240f, 13f, Pal.dim, d.med, Paint.Align.CENTER)
            return
        }
        if (pick >= rowsData.size) pick = 0
        rows(c, rowsData.size, 104f, 372f, 66f) { i, y ->
            val x = rowsData[i]; val v = x.v
            val col = colors[i % colors.size]
            d.rr(c, 92f, y + 2f, 372f, y + 63f, 9f, if (pick == i) withAlpha(col, 0.18f) else gray)
            d.rr(c, 100f, y + 10f, 106f, y + 55f, 3f, col)
            d.text(c, d.fit(v.name, 13f, 190f, d.bold), 114f, y + 21f, 13f, Pal.ink, d.bold)
            d.text(c, d.fit(x.dir.name, 11f, 250f), 114f, y + 38f, 11f, d.soft)
            d.text(c, d.fit("${min(v.dur)} · dayanma ${min(v.idle)} · ${v.trips.size} gediş · ${String.format(Locale.US, "%.1f km", v.km)}", 10.5f, 252f),
                114f, y + 55f, 10.5f, if (x.best) Pal.green else Pal.muted)
            hit(92f, y, 372f, y + 66f) { pick = i }
            d.rr(c, 314f, y + 7f, 366f, y + 29f, 7f, withAlpha(Pal.green, 0.18f))
            d.text(c, "Ad ver", 340f, y + 22f, 10.5f, Pal.green, d.bold, Paint.Align.CENTER)
            hit(308f, y, 372f, y + 32f) { pick = i; host.rename(listOf(Triple("Yolun adı", v.key, if (v.named) v.name else ""))) }
        }
        val sel = rowsData[pick]
        val selCol = colors[pick % colors.size]
        // secilen yol qalin; eyni iki yer arasindaki diger yollar solgun
        val lines = sel.dir.variants.filter { it !== sel.v }.map { MapLine(it.trips.last().path, withAlpha(Pal.dim, 0.7f), 2f) } +
            MapLine(sel.v.trips.last().path, selCol, 4f)
        shownMap = true
        map.fit(RectF(380f, 106f, 824f, 370f), sel.v.trips.last().path, "yol|${sel.v.key}|${book.trips.size}")
        map.draw(c, lines, listOf(Triple(sel.dir.from.at, Color.rgb(22, 140, 70), 6.5f), Triple(sel.dir.to.at, Color.BLACK, 6.5f)),
            listOf(sel.dir.from.at to sel.dir.from.name, sel.dir.to.at to sel.dir.to.name))
        map.buttons(c) { l, t, r, b, run -> hit(l, t, r, b, run) }
    }

    private fun letter(i: Int) = ('A' + i % 26).toString()

    private fun places(c: Canvas) {
        val list = book.places
        if (focus >= list.size) focus = -1
        d.text(c, "Yer: gedişin başladığı və ya bitdiyi nöqtə", 96f, 116f, 10.5f, Pal.muted)
        d.text(c, "Yol: iki yer arasında getdiyiniz marşrut", 96f, 130f, 10.5f, Pal.muted)
        rows(c, list.size, 138f, 372f, 46f) { i, y ->
            val p = list[i]
            d.rr(c, 92f, y + 2f, 372f, y + 44f, 9f, if (focus == i) withAlpha(Pal.green, 0.18f) else gray)
            d.rr(c, 98f, y + 10f, 124f, y + 36f, 13f, withAlpha(Pal.blue, 0.25f))
            d.text(c, letter(i), 111f, y + 28f, 13f, Pal.blue, d.bold, Paint.Align.CENTER)
            d.text(c, d.fit(p.name, 13f, 160f, d.bold), 132f, y + 20f, 13f, Pal.ink, d.bold)
            d.text(c, "${book.visits(p)} dəfə başlayıb/bitib", 132f, y + 36f, 10f, Pal.muted)
            hit(92f, y, 298f, y + 46f) { focus = if (focus == i) -1 else i }
            d.rr(c, 300f, y + 9f, 366f, y + 37f, 8f, withAlpha(Pal.green, 0.18f))
            d.text(c, "Ad ver", 333f, y + 27.5f, 11.5f, Pal.green, d.bold, Paint.Align.CENTER)
            hit(298f, y, 372f, y + 46f) { focus = i; host.rename(listOf(Triple("Yerin adı (məsələn: Ev, İş)", p.key, p.name))) }
        }
        val at = list.getOrNull(focus)?.at
        // secilmis yer yaxindan gosterilir
        val area = if (at != null) listOf(Pt(at.lat - 0.004, at.lon - 0.006), Pt(at.lat + 0.004, at.lon + 0.006)) else list.map { it.at }
        shownMap = true
        map.fit(RectF(380f, 106f, 824f, 370f), area, "yer|$focus|${list.size}")
        map.draw(c, emptyList(), list.map { Triple(it.at, Color.rgb(30, 90, 230), 6f) }, list.mapIndexed { i, p -> p.at to "${letter(i)} · ${p.name}" })
        map.buttons(c) { l, t, r, b, run -> hit(l, t, r, b, run) }
    }

    private fun report(c: Canvas) {
        val (from, to) = period(kind, offset, System.currentTimeMillis())
        for ((i, s) in listOf("Gün", "Həftə", "Ay").withIndex()) chip(c, 94f + i * 66f, 106f, 62f, s, kind == i) { kind = i; offset = 0; scroll = 0f }
        chip(c, 310f, 106f, 36f, "‹", false) { offset--; scroll = 0f }
        val day = SimpleDateFormat("dd.MM.yyyy", Locale.US)
        val title = if (kind == 0) day.format(Date(from)) else "${day.format(Date(from))} – ${day.format(Date(to - 1))}"
        d.text(c, title, 450f, 125f, 12.5f, Pal.ink, d.bold, Paint.Align.CENTER)
        chip(c, 554f, 106f, 36f, "›", false) { if (offset < 0) offset++; scroll = 0f }
        val list = book.trips.filter { it.start >= from && it.start < to }
        d.text(c, "${list.size} gediş · ${min(list.sumOf { it.dur })} · ${lit(list.sumOf { it.liters }, list.any { it.approx })}",
            818f, 125f, 11.5f, Pal.muted, d.reg, Paint.Align.RIGHT)
        val xs = floatArrayOf(100f, 226f, 560f, 640f, 740f)
        for ((i, s) in listOf("Gün və çıxış", "Haradan → haraya · yol", "Vaxt", "Dayanma", "Benzin").withIndex()) d.text(c, s, xs[i], 154f, 11f, Pal.muted)
        if (list.isEmpty()) { d.text(c, "Bu dövrdə gediş yoxdur", 458f, 260f, 13f, Pal.dim, d.med, Paint.Align.CENTER); return }
        val when_ = SimpleDateFormat("dd.MM  HH:mm", Locale.US)
        rows(c, list.size, 162f, 372f, 42f) { i, y ->
            val t = list[i]
            d.rr(c, 92f, y + 2f, 824f, y + 40f, 8f, gray)
            d.text(c, "${DAYS[weekday(t.start)]} ${when_.format(Date(t.start))}", xs[0], y + 25f, 12f, Pal.ink, d.bold)
            val (way, road) = book.parts(t)
            d.text(c, d.fit(way, 12.5f, 322f, d.bold), xs[1], y + 18f, 12.5f, Pal.ink, d.bold)
            d.text(c, d.fit(road, 10.5f, 322f), xs[1], y + 33f, 10.5f, Pal.muted)
            d.text(c, min(t.dur), xs[2], y + 25f, 12f, Pal.ink, d.bold)
            d.text(c, min(t.idle), xs[3], y + 25f, 12f, d.soft)
            d.text(c, if (t.taxi) "Taksi" else if (t.liters > 0.005) lit(t.liters, t.approx) else "--", xs[4], y + 25f, 12f, Pal.ink, d.bold)
        }
    }

    private fun timetable(c: Canvas, dir: Direction?) {
        if (dir == null) { noDir(c); return }
        val all = slots(dir)
        // en cox gedis olan 8 cixis vaxti
        val cols = all.groupBy { it.slot }.entries.sortedByDescending { e -> e.value.sumOf { it.count } }.take(8).map { it.key }.sorted()
        val solid = all.filter { it.count >= MIN_SLOT }
        val lo = solid.minOfOrNull { it.dur } ?: 0.0; val hi = solid.maxOfOrNull { it.dur } ?: 0.0
        for ((j, s) in cols.withIndex()) d.text(c, slotName(s), 178f + j * 80f, 116f, 11f, Pal.muted, d.reg, Paint.Align.CENTER)
        for (day in 0..6) {
            val y = 122f + day * 27f
            d.text(c, DAYS[day], 100f, y + 17f, 11.5f, d.soft, d.bold)
            for ((j, s) in cols.withIndex()) {
                val x = 140f + j * 80f
                val cell = all.firstOrNull { it.day == day && it.slot == s }
                val col = when {
                    cell == null || cell.count < MIN_SLOT -> Pal.dim
                    hi - lo < 180_000 -> Pal.green
                    cell.dur <= lo + (hi - lo) / 3 -> Pal.green
                    cell.dur >= hi - (hi - lo) / 3 -> Pal.red
                    else -> Pal.amber
                }
                d.rr(c, x, y, x + 76f, y + 24f, 6f, if (cell == null || cell.count < MIN_SLOT) gray else withAlpha(col, 0.2f))
                if (cell != null) d.text(c, "${Math.round(cell.dur / 60_000)} (${cell.count})", x + 38f, y + 16.5f, 11.5f, col, d.bold, Paint.Align.CENTER)
            }
        }
        val advice = slotAdvice(dir).take(2)
        if (advice.isEmpty()) d.text(c, "Nəticə üçün eyni gün və vaxtda ən azı 3 gediş lazımdır.", 100f, 334f, 12f, Pal.muted)
        for ((i, a) in advice.withIndex()) d.text(c, d.fit(a, 12f, 716f, d.med), 100f, 334f + i * 17f, 12f, Pal.ink, d.med)
        d.text(c, "Dəqiqə (gediş sayı) · yalnız sizin gedişlərinizə əsaslanır, canlı tıxac deyil", 100f, 372f, 10f, Pal.dim)
    }

    fun touch(action: Int, x: Float, y: Float) {
        when (action) {
            MotionEvent.ACTION_DOWN -> { downY = y; lastY = y; moved = false }
            MotionEvent.ACTION_MOVE -> {
                if (abs(y - downY) > 6f) moved = true
                if (moved) scroll = (scroll + lastY - y).coerceIn(0f, maxScroll)
                lastY = y
            }
            MotionEvent.ACTION_UP -> if (!moved) hits.lastOrNull { it.r.contains(x, y) }?.run?.invoke()
        }
        d.invalidate()
    }
}
