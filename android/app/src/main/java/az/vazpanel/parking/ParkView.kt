package az.vazpanel

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Masin hissesinin Activity-den istediyi isler. */
interface ParkHost : SectionHost {
    fun park(): Park?
    /** Telefonun son yerinden masina mesafe; bilinmirse null. */
    fun parkWhere(): String?
    fun openPark()
    fun sharePark()
    fun editParkNote()
    /** Istifadeci yeri ozu teyin edir (indiki noqte ve ya xeriteden). */
    fun setPark(at: Pt)
    fun parkHere()
    fun deletePark()
}

/** Masinin yeri: yarat, bax, qeyd ve yeri deyis, sil. */
class ParkView(d: DashView, private val host: ParkHost) : SectionView(d) {
    var picking = false; private set
    private var pickStart = Pt(40.40, 49.85)
    private var pickSeq = 0
    private val map = MapPane(d) { z, x, y -> host.tile(z, x, y) }
    private val box = RectF(372f, 100f, 824f, 370f)

    override fun mapAt(x: Float, y: Float) = if (shownMap && map.box.contains(x, y)) map else null
    override fun back(): Boolean {
        if (!picking) return false
        picking = false; d.invalidate(); return true
    }

    private fun around(at: Pt) = listOf(Pt(at.lat - 0.002, at.lon - 0.003), Pt(at.lat + 0.002, at.lon + 0.003))
    private fun startPick(at: Pt?) { pickStart = at ?: host.lastPoint() ?: Pt(40.40, 49.85); picking = true; pickSeq++ }

    override fun content(c: Canvas) {
        val park = host.park()
        d.card(c, 84f, 62f, 356f, 378f)
        d.card(c, 364f, 62f, 832f, 378f)
        d.text(c, "Maşının yeri", 98f, 86f, 12f, Pal.muted, d.bold)
        if (park == null) {
            d.text(c, "Hələ yazılmayıb", 98f, 112f, 17f, Pal.ink, d.bold)
            d.text(c, "Sürüşdən sonra özü yazılır.", 98f, 134f, 11.5f, d.soft)
            actions(c, 98f, 342f, 230f, listOf(Triple("İndi burada saxladım", Pal.green, { host.parkHere() })))
            actions(c, 98f, 342f, 268f, listOf(Triple("Xəritədən seç", Pal.blue, { startPick(null) })))
        } else {
            d.text(c, SimpleDateFormat("dd.MM  HH:mm", Locale.US).format(Date(park.at)), 98f, 112f, 20f, Pal.ink, d.bold)
            val where = if (park.weak) "GPS zəif idi: girişdən əvvəlki yer"
                else host.parkWhere()?.let { "Sizdən $it" } ?: if (park.manual) "Özünüz qeyd etmisiniz" else "Son sürüş nöqtəsi"
            d.text(c, d.fit(where, 12f, 244f), 98f, 134f, 12f, if (park.weak) Pal.amber else d.soft)
            val note = if (park.note.isEmpty()) "Qeyd yoxdur (mərtəbə, yer nömrəsi)" else park.note
            for ((i, line) in d.wrap(note, 11.5f, 244f).take(2).withIndex()) d.text(c, line, 98f, 160f + i * 15f, 11.5f, if (park.note.isEmpty()) Pal.dim else Pal.ink)
            actions(c, 98f, 342f, 192f, listOf(Triple("Xəritədə aç", Pal.blue, { host.openPark() }), Triple("Göndər", Pal.purple, { host.sharePark() })))
            actions(c, 98f, 342f, 230f, listOf(Triple("Qeyd yaz", Pal.green, { host.editParkNote() }), Triple("Yerini dəyiş", Pal.blue, { startPick(Pt(park.lat, park.lon)) })))
            actions(c, 98f, 342f, 268f, listOf(Triple("İndi burada saxladım", Pal.green, { host.parkHere() })))
            actions(c, 98f, 342f, 340f, listOf(Triple("Sil", Pal.red, { host.deletePark() })))
        }

        val at = park?.let { Pt(it.lat, it.lon) }
        shownMap = true
        if (picking) {
            d.text(c, d.fit("Xəritəni sürüşdürün: nişan maşının üstünə gəlsin", 12.5f, 448f, d.bold), 376f, 86f, 12.5f, Pal.amber, d.bold)
            map.fit(box, around(pickStart), "pick|$pickSeq")
            map.draw(c, emptyList(), emptyList())
            map.buttons(c) { l, t, r, b, run -> hit(l, t, r, b, run) }
            crosshair(c, box)
            button(c, 600f, 336f, 696f, 364f, "Ləğv et", Pal.red) { picking = false }
            d.rr(c, 704f, 336f, 816f, 364f, 9f, Color.argb(235, 14, 17, 22))
            button(c, 704f, 336f, 816f, 364f, "Burada saxla", Pal.green) { val pt = map.center(); picking = false; host.setPark(pt) }
            return
        }
        d.text(c, if (park == null) "Xəritə" else "Xəritədə maşın", 376f, 86f, 12f, Pal.muted, d.bold)
        val show = at ?: host.lastPoint() ?: pickStart
        map.fit(box, around(show), "masin|${show.lat},${show.lon}")
        map.draw(c, emptyList(), if (at == null) emptyList() else listOf(Triple(at, Color.WHITE, 9f), Triple(at, Color.rgb(200, 30, 30), 6.5f)))
        map.buttons(c) { l, t, r, b, run -> hit(l, t, r, b, run) }
    }
}
