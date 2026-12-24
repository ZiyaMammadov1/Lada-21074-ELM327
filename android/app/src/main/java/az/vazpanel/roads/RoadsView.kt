package az.vazpanel

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import java.util.Locale

/** Yollar hissesinin Activity-den istediyi isler. */
interface RoadsHost : SectionHost {
    fun mergeRoad(road: Variant, others: List<Variant>)
    fun splitRoad(road: Variant)
    fun hideRoad(key: String, hidden: Boolean)
}

/** Yollar: gedislerden avtomatik yaranir; adlandirmaq, birlesdirmek / ayirmaq, gizletmek. */
class RoadsView(d: DashView, private val host: RoadsHost) : SectionView(d) {
    var book = RouteBook()
    private var selected: String? = null
    /** 0 hamisi, 1 adli, 2 adsiz, 3 son 24 saatda yaranan, 4 gizledilen. */
    private var filter = 0
    var times = false; private set
    private val map = MapPane(d) { z, x, y -> host.tile(z, x, y) }
    private val colors = intArrayOf(Pal.blue, Pal.red, Pal.purple, Pal.orange, Pal.green)

    override fun mapAt(x: Float, y: Float) = if (shownMap && map.box.contains(x, y)) map else null

    private fun min(ms: Double) = "${Math.round(ms / 60_000)} dəq"
    private fun n1(x: Double) = String.format(Locale.US, "%.1f", x)

    private class Row(val dir: Direction, val v: Variant)

    override fun content(c: Canvas) {
        val now = System.currentTimeMillis()
        d.card(c, 84f, 62f, 356f, 378f)
        d.card(c, 364f, 62f, 832f, 378f)
        var fx = 90f
        for ((i, s) in listOf("Hamısı", "Adlı", "Adsız", "Yeni", "Gizli").withIndex())
            fx = chip(c, fx, 68f, s, filter == i) { filter = i; scroll = 0f }

        val list = book.directions.flatMap { dir -> dir.variants.map { Row(dir, it) } }.filter {
            if (filter == 4) it.v.hidden else !it.v.hidden && when (filter) {
                1 -> it.v.named; 2 -> !it.v.named; 3 -> now - it.v.created < 86_400_000L; else -> true
            }
        }.sortedByDescending { r -> r.v.trips.maxOf { it.start } }
        if (list.isEmpty()) {
            empty(c, 220f, 220f, if (book.directions.isEmpty()) "Hələ yol yoxdur" else "Bu filtrdə yol yoxdur")
            empty(c, 598f, 210f, "Yol iki yer arasındakı gedişlərdən yaranır")
            empty(c, 598f, 230f, "Gedişlər GPS açıq ikən yazılmalıdır")
            return
        }
        val index = list.indexOfFirst { it.v.key == selected }.coerceAtLeast(0)
        val sel = list[index]
        rows(c, list.size, 100f, 372f, 58f) { i, y ->
            val r = list[i]; val v = r.v
            val col = colors[i % colors.size]
            d.rr(c, 92f, y + 2f, 348f, y + 55f, 9f, if (i == index) withAlpha(col, 0.2f) else gray)
            d.rr(c, 98f, y + 9f, 103f, y + 48f, 2.5f, col)
            d.text(c, d.fit(v.name, 12.5f, 232f, d.bold), 110f, y + 19f, 12.5f, Pal.ink, d.bold)
            d.text(c, d.fit(r.dir.name, 10.5f, 232f), 110f, y + 34f, 10.5f, d.soft)
            val best = r.dir.variants.size > 1 && v.dur == r.dir.variants.minOf { it.dur }
            d.text(c, "${min(v.dur)} · ${v.trips.size} gediş · ${n1(v.km)} km", 110f, y + 49f, 10.5f, if (best) Pal.green else Pal.muted)
            hit(92f, y, 348f, y + 58f) { selected = v.key }
        }

        val v = sel.v
        d.text(c, d.fit(v.name, 14.5f, 260f, d.bold), 376f, 84f, 14.5f, Pal.ink, d.bold)
        d.text(c, d.fit(sel.dir.name, 11f, 260f), 376f, 99f, 11f, d.soft)
        var tx = chip(c, 648f, 72f, "Xəritə", !times) { times = false }
        chip(c, tx, 72f, "Çıxış saatları", times) { times = true }
        val fuel = v.liters?.let { " · ${if (v.approx) "≈" else ""}${n1(it)} L · ${n1(it / v.km * 100)} L/100" } ?: ""
        d.text(c, d.fit("${min(v.dur)} · dayanma ${min(v.idle)} · ${n1(v.km)} km$fuel", 11.5f, 448f, d.bold), 376f, 118f, 11.5f, Pal.ink, d.bold)

        if (times) timetable(c, sel.dir) else {
            // secilen yol qalin; eyni iki yer arasindaki diger yollar solgun
            val lines = sel.dir.variants.filter { it !== v && !it.hidden }.map { MapLine(it.trips.last().path, withAlpha(Pal.dim, 0.7f), 2f) } +
                MapLine(v.trips.last().path, colors[index % colors.size], 4f)
            shownMap = true
            map.fit(RectF(372f, 126f, 824f, 334f), v.trips.last().path, "yol|${v.key}|${book.trips.size}")
            map.draw(c, lines, listOf(Triple(sel.dir.from.at, Color.rgb(22, 140, 70), 6.5f), Triple(sel.dir.to.at, Color.BLACK, 6.5f)),
                listOf(sel.dir.from.at to sel.dir.from.name, sel.dir.to.at to sel.dir.to.name))
            map.buttons(c) { l, t, r, b, run -> hit(l, t, r, b, run) }
        }

        val others = sel.dir.variants.filter { it !== v && !it.hidden }
        val acts = ArrayList<Triple<String, Int, () -> Unit>>()
        acts += Triple("Adını dəyiş", Pal.green, { selected = v.key; host.rename(listOf(Triple("Yolun adı", v.key, if (v.named) v.name else ""))) })
        if (others.isNotEmpty()) acts += Triple("Birləşdir", Pal.amber, { selected = v.key; host.mergeRoad(v, others) })
        if (v.parts.isNotEmpty()) acts += Triple("Ayır", Pal.purple, { selected = v.key; host.splitRoad(v) })
        acts += if (v.hidden) Triple("Göstər", Pal.blue, { host.hideRoad(v.key, false) }) else Triple("Gizlət", Pal.red, { host.hideRoad(v.key, true) })
        actions(c, 372f, 824f, 342f, acts)
    }

    /** Eyni iki yer arasinda butun yollar uzre cixis vaxtlari. */
    private fun timetable(c: Canvas, dir: Direction) {
        val all = slots(dir)
        // en cox gedis olan 8 cixis vaxti
        val cols = all.groupBy { it.slot }.entries.sortedByDescending { e -> e.value.sumOf { it.count } }.take(8).map { it.key }.sorted()
        val solid = all.filter { it.count >= MIN_SLOT }
        val lo = solid.minOfOrNull { it.dur } ?: 0.0; val hi = solid.maxOfOrNull { it.dur } ?: 0.0
        for ((j, s) in cols.withIndex()) d.text(c, slotName(s), 430f + j * 52f, 138f, 10f, Pal.muted, d.reg, Paint.Align.CENTER)
        for (day in 0..6) {
            val y = 144f + day * 21f
            d.text(c, DAYS[day], 376f, y + 13f, 11f, d.soft, d.bold)
            for ((j, s) in cols.withIndex()) {
                val x = 406f + j * 52f
                val cell = all.firstOrNull { it.day == day && it.slot == s }
                val col = when {
                    cell == null || cell.count < MIN_SLOT -> Pal.dim
                    hi - lo < 180_000 -> Pal.green
                    cell.dur <= lo + (hi - lo) / 3 -> Pal.green
                    cell.dur >= hi - (hi - lo) / 3 -> Pal.red
                    else -> Pal.amber
                }
                d.rr(c, x, y, x + 48f, y + 18f, 5f, if (cell == null || cell.count < MIN_SLOT) gray else withAlpha(col, 0.2f))
                if (cell != null) d.text(c, "${Math.round(cell.dur / 60_000)} (${cell.count})", x + 24f, y + 13f, 10f, col, d.bold, Paint.Align.CENTER)
            }
        }
        val advice = slotAdvice(dir).firstOrNull() ?: "Nəticə üçün eyni gün və vaxtda ən azı 3 gediş lazımdır."
        d.text(c, d.fit(advice, 11.5f, 448f, d.med), 376f, 308f, 11.5f, Pal.ink, d.med)
        d.text(c, "Dəqiqə (gediş sayı) · bu iki yer arasında bütün yollar", 376f, 326f, 10f, Pal.dim)
    }
}
