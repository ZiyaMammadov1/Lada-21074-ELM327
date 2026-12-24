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
    fun askStorage()
    /** Gedisle edile bilen isler: ad, birlesdirme, silme. */
    fun tripMenu(t: Trip, previous: Trip?)
}

/** Gedisler: yazmaq (basla, fasile, bitir), tarixce, muqayise ve secilmis gedisin detallari. */
class TripsView(d: DashView, private val host: TripsHost, private val filter: TripFilter, private val car: ParkView) : SectionView(d) {
    var list: List<Trip> = emptyList()
    var detail: Trip? = null; private set
    private var log: TripLog? = null
    private var score = Score(null, emptyList())

    var filterOpen = false; private set
    /** Sag tarefde gedisin evezine masinin yeri gosterilir. */
    var parking = false; private set
    private var detailSegs: List<Seg> = emptyList()
    /** Detal butun eni tutur (xerite ve qrafik ucun). */
    var wide = false; private set
    /** Detalin sol kenari: genis rejimde siyahinin ustunu ortur. */
    private val dl get() = if (wide) 84f else 364f
    private val dr = 832f

    // detal
    private var cursor = 0L
    /** Xalin sebebleri aciqdir. */
    var scoreOpen = false; private set
    private var warns: List<TripEvent> = emptyList()
    private var t0 = 0L; private var t1 = 1L
    private val pSpd = Path()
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
    private val cy0 = 292f; private val cy1 = 314f   // qrafik sahesi
    private val wy = 325f                                  // xeberdarliq zolagi

    private fun n1(x: Double) = String.format(Locale.US, "%.1f", x)
    private fun n2(x: Double) = String.format(Locale.US, "%.2f", x)
    private fun scoreCol(s: Double) = when { s <= 0 -> Pal.dim; s >= 8 -> Pal.green; s >= 6 -> Pal.yellow; s >= 4 -> Pal.orange; else -> Pal.red }

    fun open(t: Trip) {
        detail = t; log = null; scoreOpen = false; warns = emptyList(); detailSegs = emptyList(); score = if (t.taxi) Score(null, emptyList()) else scoreTrip(t)
        host.loadTrip(t.id) { l -> if (detail === t) { log = l; prepare(t, l); d.invalidate() } }
        d.invalidate()
    }

    fun close() { detail = null; log = null; wide = false }

    override fun mapAt(x: Float, y: Float) = if (parking) car.mapAt(x, y) else if (shownMap && pane.box.contains(x, y)) pane else null

    /** Trip-ler deyisib (birlesdirilib): kohne hesablama atilir. */
    fun forget() { detail = null; log = null }

    override fun back(): Boolean {
        if (filterOpen) { filterOpen = false; d.invalidate(); return true }
        if (parking) { if (!car.back()) parking = false; d.invalidate(); return true }
        if (scoreOpen) { scoreOpen = false; d.invalidate(); return true }
        if (wide) { wide = false; d.invalidate(); return true }
        return false
    }

    // ================= cekme =================
    override fun content(c: Canvas) {
        if (filterOpen) { filterPanel(c, filter, filter.apply(list).size) { filterOpen = false; scroll = 0f }; return }
        // secilen gedis silinib ve ya siyahi yenilenibse
        val sel = detail
        if (sel != null && list.none { it === sel }) { close(); list.firstOrNull { it.id == sel.id }?.let { open(it) } }
        if (detail == null) filter.apply(list).firstOrNull()?.let { open(it) }
        if (parking) { drawList(c); car.draw(c); return }
        if (!wide) drawList(c)
        val t = detail
        if (t != null) drawDetail(c, t) else {
            d.card(c, dl, 62f, dr, 378f)
            empty(c, (dl + dr) / 2, 210f, if (list.isEmpty()) "Hələ gediş yoxdur" else "Soldan gediş seçin")
        }
    }

    /** Siyahinin ustunde: yazma idaresi. Yeni siyahinin baslama yerini qaytarir. */
    private fun drawRecord(c: Canvas): Float {
        val r = host.recorder
        val t = r.trip
        if (t == null) {
            button(c, 92f, 68f, 264f, 100f, "▶  Trip başlat", Pal.green) { host.startTrip() }
            button(c, 272f, 68f, 348f, 100f, "Maşın", if (parking) Pal.green else Pal.blue) { parking = !parking; wide = false }
            return 106f
        }
        parking = false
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
        // esas reqem: bu gedisde yandirilan benzin
        // esas reqem butun yolun benzini: olculmeyen hisse texminle ("≈")
        val kmNow = r.kmNow(now)
        val total = t.avg?.let { it * max(kmNow, t.km) / 100 } ?: t.liters
        val part = t.avg != null && kmNow - t.km > 0.05
        val share = if (kmNow > 0.3) Math.round(t.km / kmNow * 100).toInt().coerceIn(0, 100) else 100
        val burned = if (t.taxi || t.dataMs == 0.0) "--" else "${if (part) "≈" else ""}${n2(total)} L"
        d.text(c, burned, 94f, 108f, 26f, Pal.ink, d.bold)
        d.text(c, if (part) "yanan benzin · məlumat $share%" else "yanan benzin", 96f, 122f, 10f, Pal.muted)
        d.text(c, "${n1(r.kmNow(now))} km", 344f, 100f, 14f, Pal.ink, d.bold, Paint.Align.RIGHT)
        d.text(c, time, 344f, 118f, 12f, d.soft, d.reg, Paint.Align.RIGHT)
        actions(c, 92f, 348f, 128f, listOf(
            if (t.paused) Triple("Davam et", Pal.green, { host.resumeTrip() }) else Triple("Fasilə", Pal.amber, { host.pauseTrip() }),
            Triple("Bitir", Pal.red, { host.stopTrip() }),
        ))
        return 164f
    }

    private fun clock(ms: Double): String {
        val s = (max(0.0, ms) / 1000).toLong()
        return if (s >= 3600) String.format(Locale.US, "%d:%02d:%02d", s / 3600, s % 3600 / 60, s % 60) else String.format(Locale.US, "%02d:%02d", s / 60, s % 60)
    }

    /** OBD melumati olmayan trip ucun "0.00 L" yazilmir. */
    private fun fuel(t: Trip) = if (t.taxi || t.liters < 0.005) "--" else "${if (t.estimated) "≈" else ""}${n2(t.totalLiters)} L"

    private fun drawList(c: Canvas) {
        d.card(c, 84f, 62f, 356f, 378f)
        var y = drawRecord(c)
        val rows = filter.apply(list)
        // cemler: serfiyyat OBD melumati olan gedislerden hesablanir
        val fueled = rows.filter { it.avg != null }
        val litres = fueled.sumOf { it.totalLiters }
        val measured = rows.filter { !it.taxi }.let { own -> own.sumOf { it.totalKm }.let { all -> if (all > 0.3) Math.round(own.sumOf { it.km } / all * 100).toInt().coerceIn(0, 100) else 100 } }
        val approx = if (fueled.any { it.estimated }) "≈" else ""
        val n = filter.count
        chip(c, 296f, y + 4f, if (n > 0) "Filtr·$n" else "Filtr", n > 0) { filterOpen = true; parking = false }
        d.text(c, d.fit("${rows.size} trip · ${n1(rows.sumOf { it.totalKm })} km", 11.5f, 190f, d.bold), 94f, y + 13f, 11.5f, Pal.ink, d.bold)
        d.text(c, d.fit(if (fueled.isNotEmpty()) "Benzin $approx${n1(litres)} L · məlumat $measured%" else "benzin məlumatı yoxdur", 10.5f, 196f), 94f, y + 28f, 10.5f, Pal.muted)
        y += 36f
        var x = 92f
        for ((i, s) in filter.periods.withIndex()) x = chip(c, x, y, s, filter.period == i) { filter.choose(i); scroll = 0f }
        y += 29f
        if (filter.period != 0) {
            chip(c, 92f, y, "‹", false) { filter.offset--; scroll = 0f }
            d.text(c, filter.title(), 220f, y + 16f, 12f, Pal.ink, d.bold, Paint.Align.CENTER)
            chip(c, 326f, y, "›", false) { if (filter.offset < 0) filter.offset++; scroll = 0f }
            y += 29f
        }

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
            val use = t.avg?.let { " · ${fuel(t)}" + if (t.estimated) " · ${t.coverage}%" else "" } ?: ""
            d.text(c, d.fit("${n1(t.totalKm)} km · ${durLabel(t.durMs)}$use", 10.5f, 208f), 100f, ry + 33f, 10.5f, Pal.muted)
            hit(92f, ry, 348f, ry + 42f) { parking = false; open(t) }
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
        line(pSpd, "spd", vMax)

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
        // yalniz tehlukeli hallar: qizma, gerginlik, ventilyator, xeta kodu
        warns = l.events.filter { it.type == Ev.WARN }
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
        act(if (wide) "⤡" else "⤢", 34f, Pal.muted) { wide = !wide }
        act("⋯", 40f, Pal.muted) { host.tripMenu(t, previousOf(t, list)) }
        d.text(c, d.fit(t.label + (if (t.demo) " (demo)" else "") + "", 13.5f, bx - dl - 18f, d.bold), dl + 12f, 87f, 13.5f, Pal.ink, d.bold)

        // genis rejimde reqemler gizlenir, xeriteye yer qalir
        if (!wide) {
            // adaptersiz trip: benzin ve xal evezine GPS-den cixan gostericiler
            val gpsOnly = t.dataMs == 0.0
            val tiles = listOf("Məsafə" to "${n1(t.totalKm)} km", "Müddət" to durLabel(t.durMs)) + (if (gpsOnly) listOf(
                "Orta sürət" to (if (t.durMs > 60_000) "${(t.totalKm / (t.durMs / 3.6e6)).toInt()} km/s" else "--"),
                "Probka" to (if (noData(detailSegs)) "məlumat yoxdur" else durLabel(flowMs(detailSegs, Flow.JAM).toDouble())),
            ) else listOf("Benzin" to fuel(t))) + listOf("Adapter qoşulu" to "yolun ${t.coverage}%-i") +
                (if (gpsOnly) emptyList() else listOf("Xal ›" to (if (t.score > 0) "${n1(t.score)}/10" else "--")))
            var tx = dl + 12f
            val widths = if (gpsOnly) floatArrayOf(76f, 92f, 82f, 82f, 112f) else floatArrayOf(84f, 104f, 96f, 104f, 60f)
            for ((i, e) in tiles.withIndex()) {
                val w = widths[i]
                val isScore = !gpsOnly && i == 4
                d.text(c, d.fit(e.first, 10f, w - 4f), tx, 112f, 10f, Pal.muted)
                d.text(c, d.fit(e.second, 13f, w - 6f, d.bold), tx, 129f, 13f, if (isScore) scoreCol(t.score) else Pal.ink, d.bold)
                if (isScore) hit(tx - 6f, 100f, dr, 136f) { scoreOpen = !scoreOpen }
                tx += w
            }
        }
        val l = log
        if (l == null) { empty(c, (dl + dr) / 2, 260f, "Yüklənir…"); return }
        if (scoreOpen && !wide) { drawScore(c); return }
        drawRoute(c, t, if (wide) 102f else 138f)
        drawChart(c, l)
    }

    /** Xeritenin altinda: suret xetti ve yol zolagi. Barmaqla surusdurende xeritedeki noqte de gedir. */
    private fun drawChart(c: Canvas, l: TripLog) {
        var lx = cx0
        for (k in Flow.values()) {
            p.style = Paint.Style.FILL; p.color = flowCol(k); c.drawRect(lx, 279f, lx + 8f, 285f, p)
            lx += 11f + d.text(c, k.title, lx + 11f, 286f, 9.5f, Pal.muted) + 10f
        }
        d.text(c, "Sürət", cx1, 286f, 9.5f, Pal.blue, d.bold, Paint.Align.RIGHT)
        p.style = Paint.Style.FILL; p.color = withAlpha(Pal.red, 0.16f)
        for ((a, b) in gaps) c.drawRect(xOf(a), cy0, max(xOf(a) + 1.5f, xOf(b)), cy1, p)
        for (s in detailSegs) { p.color = flowCol(s.kind); c.drawRect(xOf(s.from), 336f, xOf(s.to), 343f, p) }
        p.color = Pal.line
        for (y in floatArrayOf(cy0, cy1)) c.drawRect(cx0, y, cx1, y + 0.8f, p)
        line(c, pSpd, Pal.blue, 1.8f)
        val cx = xOf(cursor)
        p.style = Paint.Style.FILL; p.color = Pal.ink
        c.drawRect(cx - 0.8f, cy0 - 2f, cx + 0.8f, 343f, p); c.drawCircle(cx, cy0 - 2f, 3.5f, p)
        // ayrica zolaq: xeberdarliq noqteleri xetle qarismir
        for (e in warns) {
            p.color = Color.rgb(14, 17, 22); c.drawCircle(xOf(e.t), wy, 7f, p)
            p.color = warnCol(e); c.drawCircle(xOf(e.t), wy, 5.5f, p)
        }

        // secilmis an: bir setir
        val s = near(l)
        val v = if (s != null && abs(s.t - cursor) <= 6000) s.v else emptyMap()
        fun g(k: String, dp: Int, u: String): String? = v[k]?.let { String.format(Locale.US, "%.${dp}f", it) + u }
        val noLink = gaps.any { cursor >= it.first && cursor <= it.second }
        val parts = listOfNotNull(g("spd", 0, " km/s") ?: g("gs", 0, " km/s"), g("rpm", 0, " dövr"), g("tmp", 0, "°C"), g("l", 2, " L ölçülüb"),
            if (noLink) "adapter bağlantısı yox idi" else null)
        val w = d.text(c, hms.format(Date(cursor)), cx0, 357f, 13f, Pal.ink, d.bold)
        d.text(c, d.fit(if (parts.isEmpty()) "məlumat yoxdur" else parts.joinToString(" · "), 12f, cx1 - cx0 - w - 12f), cx0 + w + 12f, 357f, 12f, if (noLink) Pal.red else d.soft)
        val at = warns.filter { abs(xOf(it.t) - cx) <= 4f }
        if (at.isNotEmpty()) d.text(c, d.fit(at.joinToString(" · ") { it.msg }, 11f, cx1 - cx0, d.bold), cx0, 373f, 11f, warnCol(at[0]), d.bold)
        else d.text(c, if (warns.isEmpty()) "Qrafikdə barmağınızı sürüşdürün: xəritədə yeri görünür"
            else "Xəbərdarlıq: ${warns.size}. Nöqtəyə toxunun.", cx0, 373f, 9.5f, if (warns.isEmpty()) Pal.dim else Pal.amber)
    }

    private fun warnCol(e: TripEvent) = if (e.msg.startsWith("Xəta kodu")) Pal.yellow else Pal.red

    private fun drawRoute(c: Canvas, t: Trip, top: Float) {
        if (!hasRoute) { empty(c, (dl + dr) / 2, (top + 272f) / 2, "GPS marşrutu yazılmayıb"); return }
        drawMap(c, RectF(dl + 8f, top, dr - 8f, 272f))
        pane.buttons(c) { l, t2, r, b, run -> hit(l, t2, r, b, run) }
    }

    private fun drawScore(c: Canvas) {
        button(c, dr - 100f, 144f, dr - 10f, 170f, "✕ Bağla", Pal.muted) { scoreOpen = false }
        d.text(c, "Nəyə görə xal çıxılıb", dl + 14f, 161f, 12.5f, Pal.ink, d.bold)
        val total = score.total
        if (total == null) {
            empty(c, (dl + dr) / 2, 240f, "Xal üçün məlumat azdır")
            d.text(c, "(ən azı 0.5 km və 1 dəqiqə lazımdır)", (dl + dr) / 2, 260f, 10.5f, Pal.dim, d.reg, Paint.Align.CENTER); return
        }
        for ((i, s) in score.parts.withIndex()) {
            val y = 190f + i * 25f
            d.text(c, d.fit(s.name, 11f, 190f), dl + 14f, y, 11f, d.soft)
            d.text(c, d.fit(s.note, 10f, 260f), dl + 14f, y + 11.5f, 10f, Pal.dim)
            d.text(c, if (s.minus > 0) "−${n1(s.minus)}" else "0", dr - 14f, y + 5f, 13f, if (s.minus > 0) Pal.red else Pal.green, d.bold, Paint.Align.RIGHT)
        }
    }

    // ================= toxunma =================
    private fun inChart(x: Float, y: Float) = detail != null && !filterOpen && !scoreOpen && log != null &&
        x >= dl && x <= dr && !parking && y >= 280f && y <= 345f

    /** Masin paneli acikken saga toxunuslar ona gedir. */
    private var onCar = false
    fun route(action: Int, x: Float, y: Float) {
        if (action == MotionEvent.ACTION_DOWN) onCar = parking && !filterOpen && x >= 360f
        if (onCar) car.touch(action, x, y) else touch(action, x, y)
    }

    /** Qrafikde barmaq vaxti secir. */
    override fun captured(action: Int, x: Float, y: Float): Boolean {
        if (!inChart(downX, downY)) return false
        if (action != MotionEvent.ACTION_UP) {
            seek(x)
            // secilen an xeritede gorunsun
            pts.minByOrNull { abs(it.t - cursor) }?.let { pane.follow(Pt(it.v["lat"]!!, it.v["lon"]!!)) }
        }
        return true
    }

    override fun drag(dy: Float) {
        if (!filterOpen && !wide && downX < 360f) super.drag(dy)
    }

    private fun seek(x: Float) {
        // xeberdarliq zolaginda barmaq noqteye yapisir
        val near = if (downY in 316f..335f) warns.minByOrNull { abs(xOf(it.t) - x) }?.takeIf { abs(xOf(it.t) - x) <= 16f } else null
        cursor = near?.t ?: (t0 + ((t1 - t0) * ((x - cx0) / (cx1 - cx0)).coerceIn(0f, 1f).toDouble()).toLong())
    }
}
