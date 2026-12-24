package az.vazpanel

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF

/** Yerler hissesinin Activity-den istediyi isler. */
interface PlacesHost : SectionHost {
    fun addPlace(at: Pt)
    fun movePlace(key: String, name: String, to: Pt)
    fun deletePlace(key: String, name: String)
}

/** Yerler: elave et, bax, adini ve yerini deyis, sil. Gedislere toxunmur. */
class PlacesView(d: DashView, private val host: PlacesHost) : SectionView(d) {
    var book = RouteBook()
    private var selected: String? = null
    /** null = adi baxis; bos setir = yeni yer secilir; aciq acar = hemin yerin yeni noqtesi. */
    var picking: String? = null; private set
    private var pickStart = Pt(40.40, 49.85)
    private var pickSeq = 0
    private val map = MapPane(d) { z, x, y -> host.tile(z, x, y) }
    private val box = RectF(372f, 100f, 824f, 334f)

    override fun mapAt(x: Float, y: Float) = if (shownMap && map.box.contains(x, y)) map else null
    override fun back(): Boolean {
        if (picking == null) return false
        picking = null; d.invalidate(); return true
    }

    private fun letter(i: Int) = ('A' + i % 26).toString()
    private fun around(at: Pt) = listOf(Pt(at.lat - 0.004, at.lon - 0.006), Pt(at.lat + 0.004, at.lon + 0.006))

    private fun startPick(key: String, at: Pt?) {
        pickStart = at ?: host.lastPoint() ?: book.places.firstOrNull()?.at ?: Pt(40.40, 49.85)
        picking = key; pickSeq++
    }

    override fun content(c: Canvas) {
        val list = book.places
        val sel = list.firstOrNull { it.key == selected } ?: list.firstOrNull()
        d.card(c, 84f, 62f, 356f, 378f)
        d.card(c, 364f, 62f, 832f, 378f)

        button(c, 92f, 68f, 348f, 100f, "+ Yer əlavə et", Pal.green) { startPick("", null) }
        if (list.isEmpty()) empty(c, 220f, 200f, "Hələ yer yoxdur")
        rows(c, list.size, 108f, 372f, 44f) { i, y ->
            val pl = list[i]
            d.rr(c, 92f, y + 2f, 348f, y + 42f, 9f, if (pl === sel) withAlpha(Pal.green, 0.18f) else gray)
            d.rr(c, 98f, y + 9f, 124f, y + 35f, 13f, withAlpha(Pal.blue, 0.25f))
            d.text(c, letter(i), 111f, y + 27f, 13f, Pal.blue, d.bold, Paint.Align.CENTER)
            d.text(c, d.fit(pl.name, 13f, 206f, d.bold), 132f, y + 19f, 13f, Pal.ink, d.bold)
            d.text(c, if (pl.saved) "${book.visits(pl)} gediş" else "adsız · ${book.visits(pl)} gediş", 132f, y + 34f, 10f, Pal.muted)
            hit(92f, y, 348f, y + 44f) { selected = pl.key; picking = null }
        }

        val pins = list.map { Triple(it.at, Color.rgb(30, 90, 230), 6f) }
        val labels = list.mapIndexed { i, pl -> pl.at to "${letter(i)} · ${pl.name}" }
        val pick = picking
        if (pick != null) {
            d.text(c, d.fit("Xəritəni sürüşdürün: nişan yerin üstünə gəlsin", 12.5f, 448f, d.bold), 376f, 86f, 12.5f, Pal.amber, d.bold)
            showMap(c, around(pickStart), "pick|$pickSeq", pins, emptyList())
            crosshair(c, box)
            actions(c, 372f, 824f, 342f, listOf(
                Triple("Ləğv et", Pal.muted, { picking = null }),
                Triple("Burada saxla", Pal.green, {
                    val at = map.center(); picking = null
                    if (pick.isEmpty()) host.addPlace(at)
                    else book.places.firstOrNull { it.key == pick }?.let { host.movePlace(it.key, it.name, at) }
                }),
            ))
            return
        }
        if (sel == null) {
            showMap(c, around(host.lastPoint() ?: pickStart), "bos", emptyList(), emptyList())
            d.text(c, "Yer: gedişin başladığı və ya bitdiyi nöqtə", 376f, 86f, 12f, Pal.muted)
            return
        }
        d.text(c, d.fit(sel.name, 15f, 290f, d.bold), 376f, 87f, 15f, Pal.ink, d.bold)
        d.text(c, "${book.visits(sel)} dəfə başlayıb/bitib", 820f, 86f, 11f, Pal.muted, d.reg, Paint.Align.RIGHT)
        showMap(c, around(sel.at), "yer|${sel.key}|${sel.at.lat},${sel.at.lon}", pins, labels)
        val rename: () -> Unit = { selected = sel.key; host.rename(listOf(Triple("Yerin adı (məsələn: Ev, İş)", sel.key, if (sel.saved) sel.name else ""))) }
        actions(c, 372f, 824f, 342f, if (!sel.saved) listOf(Triple("Ad ver", Pal.green, rename)) else listOf(
            Triple("Adını dəyiş", Pal.green, rename),
            Triple("Yerini dəyiş", Pal.blue, { startPick(sel.key, sel.at) }),
            Triple("Sil", Pal.red, { host.deletePlace(sel.key, sel.name) }),
        ))
    }

    private fun showMap(c: Canvas, area: List<Pt>, id: String, pins: List<Triple<Pt, Int, Float>>, labels: List<Pair<Pt, String>>) {
        shownMap = true
        map.fit(box, area, id)
        map.draw(c, emptyList(), pins, labels)
        map.buttons(c) { l, t, r, b, run -> hit(l, t, r, b, run) }
    }
}
