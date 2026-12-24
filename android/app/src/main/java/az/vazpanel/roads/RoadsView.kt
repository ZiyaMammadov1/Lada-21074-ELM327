package az.vazpanel

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import java.util.Locale

/** Yollar hissesinin Activity-den istediyi isler. */
interface RoadsHost : SectionHost {
    /** Yolla edile bilen isler: birlesdirmek, ayirmaq, gizletmek. */
    fun roadMenu(road: Variant, others: List<Variant>)
}

/** Yollar: gedislerden avtomatik yaranir; adlandirmaq, birlesdirmek / ayirmaq, gizletmek. */
class RoadsView(d: DashView, private val host: RoadsHost) : SectionView(d) {
    var book = RouteBook()
    private var selected: String? = null
    /** 0 hamisi, 1 adli, 2 adsiz, 3 son 24 saatda yaranan, 4 gizledilen. */
    private var filter = 0
    private var choosing = false
    private val filters = listOf("Hamısı", "Adlı", "Adsız", "Son 24 saat", "Gizlədilən")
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
        chip(c, 92f, 68f, "Göstər: ${filters[filter]}  ▾", choosing) { choosing = !choosing }
        val list = book.directions.flatMap { dir -> dir.variants.map { Row(dir, it) } }.filter {
            if (filter == 4) it.v.hidden else !it.v.hidden && when (filter) {
                1 -> it.v.named; 2 -> !it.v.named; 3 -> now - it.v.created < 86_400_000L; else -> true
            }
        }.sortedByDescending { r -> r.v.trips.maxOf { it.start } }
        if (choosing) {
            for ((i, s) in filters.withIndex()) button(c, 92f, 102f + i * 40f, 348f, 134f + i * 40f, s, if (filter == i) Pal.green else Pal.muted) { filter = i; choosing = false; scroll = 0f }
        }
        if (list.isEmpty()) {
            if (!choosing) empty(c, 220f, 220f, if (book.directions.isEmpty()) "Hələ yol yoxdur" else "Bu filtrdə yol yoxdur")
            empty(c, 598f, 210f, "Yol iki yer arasındakı gedişlərdən yaranır")
            empty(c, 598f, 230f, "Gedişlər GPS açıq ikən yazılmalıdır")
            return
        }
        val index = list.indexOfFirst { it.v.key == selected }.coerceAtLeast(0)
        val sel = list[index]
        if (!choosing) rows(c, list.size, 100f, 372f, 58f) { i, y ->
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
        d.text(c, d.fit(v.name, 14.5f, 440f, d.bold), 376f, 84f, 14.5f, Pal.ink, d.bold)
        d.text(c, d.fit(sel.dir.name, 11f, 440f), 376f, 99f, 11f, d.soft)
        val stats = listOf("Müddət" to min(v.dur), "Dayanma" to min(v.idle), "Məsafə" to "${n1(v.km)} km",
            "Benzin" to (v.liters?.let { "${if (v.approx) "≈" else ""}${n1(it)} L · ${n1(it / v.km * 100)} L/100" } ?: "--"))
        var sx = 376f
        for ((i, e) in stats.withIndex()) {
            val w = floatArrayOf(78f, 78f, 90f, 200f)[i]
            d.text(c, e.first, sx, 116f, 10f, Pal.muted)
            d.text(c, d.fit(e.second, 13f, w - 6f, d.bold), sx, 133f, 13f, Pal.ink, d.bold)
            sx += w
        }
        // secilen yol qalin; eyni iki yer arasindaki diger yollar solgun
        val others = sel.dir.variants.filter { it !== v && !it.hidden }
        val lines = others.map { MapLine(it.trips.last().path, withAlpha(Pal.dim, 0.7f), 2f) } + MapLine(v.trips.last().path, colors[index % colors.size], 4f)
        shownMap = true
        map.fit(RectF(372f, 142f, 824f, 334f), v.trips.last().path, "yol|${v.key}|${book.trips.size}")
        map.draw(c, lines, listOf(Triple(sel.dir.from.at, Color.rgb(22, 140, 70), 6.5f), Triple(sel.dir.to.at, Color.BLACK, 6.5f)),
            listOf(sel.dir.from.at to sel.dir.from.name, sel.dir.to.at to sel.dir.to.name))
        map.buttons(c) { l, t, r, b, run -> hit(l, t, r, b, run) }
        actions(c, 372f, 824f, 342f, listOf(
            Triple("Adını dəyiş", Pal.green, { selected = v.key; host.rename(listOf(Triple("Yolun adı", v.key, if (v.named) v.name else ""))) }),
            Triple("⋯ Daha çox", Pal.muted, { selected = v.key; host.roadMenu(v, others) }),
        ))
    }
}
