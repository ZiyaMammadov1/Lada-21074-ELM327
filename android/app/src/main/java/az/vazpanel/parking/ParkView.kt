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
    /** Qalan isler: qeyd, yeri deyismek (pick), indiki noqte, silmek. */
    fun parkMenu(pick: () -> Unit)
    /** Istifadeci yeri ozu teyin edir (indiki noqte ve ya xeriteden). */
    fun setPark(at: Pt)
    fun parkHere()
}

/** Masinin yeri: yarat, bax, qeyd ve yeri deyis, sil. */
class ParkView(d: DashView, private val host: ParkHost) : SectionView(d) {
    var picking = false; private set
    private var pickStart = Pt(40.40, 49.85)
    private var pickSeq = 0
    private val map = MapPane(d) { z, x, y -> host.tile(z, x, y) }
    private val box = RectF(372f, 120f, 824f, 334f)

    override fun mapAt(x: Float, y: Float) = if (shownMap && map.box.contains(x, y)) map else null
    override fun back(): Boolean {
        if (!picking) return false
        picking = false; d.invalidate(); return true
    }

    private fun around(at: Pt) = listOf(Pt(at.lat - 0.002, at.lon - 0.003), Pt(at.lat + 0.002, at.lon + 0.003))
    private fun startPick(at: Pt?) { pickStart = at ?: host.lastPoint() ?: Pt(40.40, 49.85); picking = true; pickSeq++ }

    override fun content(c: Canvas) {
        val park = host.park()
        d.card(c, 364f, 62f, 832f, 378f)
        val at = park?.let { Pt(it.lat, it.lon) }
        if (picking) {
            d.text(c, d.fit("Xəritəni sürüşdürün: nişan maşının üstünə gəlsin", 12.5f, 444f, d.bold), 376f, 86f, 12.5f, Pal.amber, d.bold)
            shownMap = true
            map.fit(box, around(pickStart), "pick|$pickSeq")
            map.draw(c, emptyList(), emptyList())
            map.buttons(c) { l, t, r, b, run -> hit(l, t, r, b, run) }
            crosshair(c, box)
            actions(c, 372f, 824f, 342f, listOf(
                Triple("Ləğv et", Pal.muted, { picking = false }),
                Triple("Burada saxla", Pal.green, { val pt = map.center(); picking = false; host.setPark(pt) }),
            ))
            return
        }
        if (park == null) {
            d.text(c, "Maşının yeri hələ yazılmayıb", 376f, 88f, 15f, Pal.ink, d.bold)
            d.text(c, "Sürüşdən sonra özü yazılır.", 376f, 108f, 11.5f, d.soft)
        } else {
            val where = if (park.weak) "GPS zəif idi: girişdən əvvəlki yer"
                else host.parkWhere()?.let { "Sizdən $it" } ?: if (park.manual) "Özünüz qeyd etmisiniz" else "Son sürüş nöqtəsi"
            d.text(c, "Maşın: " + SimpleDateFormat("dd.MM  HH:mm", Locale.US).format(Date(park.at)), 376f, 88f, 15f, Pal.ink, d.bold)
            d.text(c, d.fit(where + if (park.note.isEmpty()) "" else " · ${park.note}", 11.5f, 444f), 376f, 108f, 11.5f, if (park.weak) Pal.amber else d.soft)
        }
        shownMap = true
        val show = at ?: host.lastPoint() ?: pickStart
        map.fit(box, around(show), "masin|${show.lat},${show.lon}")
        map.draw(c, emptyList(), if (at == null) emptyList() else listOf(Triple(at, Color.WHITE, 9f), Triple(at, Color.rgb(200, 30, 30), 6.5f)))
        map.buttons(c) { l, t, r, b, run -> hit(l, t, r, b, run) }
        actions(c, 372f, 824f, 342f, if (park == null) listOf(
            Triple("İndi burada saxladım", Pal.green, { host.parkHere() }),
            Triple("Xəritədən seç", Pal.blue, { startPick(null) }),
        ) else listOf(
            Triple("Xəritədə aç", Pal.blue, { host.openPark() }),
            Triple("Göndər", Pal.purple, { host.sharePark() }),
            Triple("⋯ Daha çox", Pal.muted, { host.parkMenu { startPick(Pt(park.lat, park.lon)) } }),
        ))
    }
}
