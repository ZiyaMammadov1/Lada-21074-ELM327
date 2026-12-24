package az.vazpanel

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max

/** 8-ci sehife: odometr, servis bendleri ve tarixce. */
class ServiceScreen(private val d: DashView, private val host: TripHost) {
    private var showHistory = false
    private var scroll = 0f; private var maxScroll = 0f
    private class Hit(val r: RectF, val run: () -> Unit)
    private val hits = ArrayList<Hit>()
    private var downY = 0f; private var lastY = 0f; private var moved = false

    private fun hit(l: Float, t: Float, r: Float, b: Float, run: () -> Unit) { hits += Hit(RectF(l, t, r, b), run) }
    private fun km(x: Double): String {
        val s = abs(x).toLong().toString()
        return (if (x < 0) "-" else "") + s.reversed().chunked(3).joinToString(" ").reversed()
    }

    private fun dayLabel(t: Long) = dateLabel(t).substringBeforeLast(' ')

    private fun button(c: Canvas, l: Float, t: Float, r: Float, b: Float, s: String, col: Int, run: () -> Unit) {
        d.rr(c, l, t, r, b, 9f, withAlpha(col, 0.18f))
        d.text(c, s, (l + r) / 2, (t + b) / 2 + 4.5f, 12.5f, col, d.bold, Paint.Align.CENTER)
        hit(l, t, r, b, run)
    }

    fun draw(c: Canvas) {
        hits.clear()
        val book = host.book
        val now = System.currentTimeMillis()

        d.card(c, 84f, 62f, 344f, 378f)
        d.text(c, "Odometr", 100f, 86f, 11.5f, Pal.muted)
        val cur = book.current(now)
        val last = book.odo.lastOrNull()
        if (cur == null || last == null) {
            d.text(c, "Hələ yazılmayıb", 100f, 122f, 20f, Pal.amber, d.bold)
            d.text(c, "Paneldəki rəqəmi daxil edin,", 100f, 148f, 11.5f, d.soft)
            d.text(c, "xatırlatmalar ondan hesablanacaq.", 100f, 164f, 11.5f, d.soft)
        } else {
            val approx = book.estimated(now) >= 1
            val shown = (if (approx) "≈ " else "") + km((cur % 100_000).toInt().toDouble())
            val w = d.text(c, shown, 100f, 122f, 28f, Pal.ink, d.bold)
            d.text(c, "km", 106f + w, 122f, 12f, Pal.muted)
            d.text(c, "Son yazı: ${km(book.reading(last.km).toDouble())} · ${dateLabel(last.at)}", 100f, 146f, 11f, Pal.muted)
            val f = book.factor()
            val seen = if (book.odo.size < 2) "Növbəti yazıdan sonra tətbiq nə qədər" to "yol qaçırdığını öyrənəcək."
                else "Tətbiq yolun ≈${String.format(Locale.US, "%.0f", 100 / f)}%-ni görür," to "qalanı hesaba əlavə olunur."
            d.text(c, d.fit(seen.first, 11f, 228f), 100f, 170f, 11f, d.soft)
            d.text(c, d.fit(seen.second, 11f, 228f), 100f, 185f, 11f, d.soft)
            if (now - last.at > 14 * 86_400_000L) d.text(c, "Odometri yeniləmək vaxtıdır.", 100f, 208f, 11f, Pal.amber, d.bold)
        }
        button(c, 100f, 232f, 328f, 268f, "Odometr yaz", Pal.green) { host.odoDialog() }
        button(c, 100f, 278f, 328f, 314f, "Yeni bənd əlavə et", Pal.blue) { host.serviceEdit(null) }
        button(c, 100f, 324f, 328f, 360f, if (showHistory) "Siyahıya qayıt" else "Tarixçə", Pal.purple) { showHistory = !showHistory; scroll = 0f }

        d.card(c, 354f, 62f, 832f, 378f)
        val top = 68f; val bot = 372f
        val h = if (showHistory) 36f else 58f
        val due = book.due(now)
        val n = if (showHistory) book.history.size else due.size
        maxScroll = max(0f, n * h - (bot - top)); scroll = scroll.coerceIn(0f, maxScroll)
        if (n == 0) {
            d.text(c, if (showHistory) "Hələ dəyişiklik yazılmayıb" else "Bənd yoxdur", 593f, 224f, 13f, Pal.dim, d.med, Paint.Align.CENTER)
            return
        }
        c.save(); c.clipRect(356f, top, 830f, bot)
        for (i in 0 until n) {
            val y = top + i * h - scroll
            // yalniz tam gorunen setirler cekilir
            if (y < top - 0.5f || y + h > bot + 0.5f) continue
            if (showHistory) {
                val e = book.history[i]
                d.text(c, d.fit(e.name, 12.5f, 220f, d.bold), 368f, y + 22f, 12.5f, Pal.ink, d.bold)
                d.text(c, "${km((e.km % 100_000).toInt().toDouble())} km · ${dateLabel(e.at)}", 818f, y + 22f, 11.5f, Pal.muted, d.reg, Paint.Align.RIGHT)
                continue
            }
            val x = due[i]
            val col = when (x.level) { 0 -> Pal.green; 1 -> Pal.amber; 2 -> Pal.red; else -> Pal.dim }
            d.rr(c, 364f, y + 3f, 822f, y + h - 3f, 9f, android.graphics.Color.rgb(28, 32, 38))
            d.text(c, d.fit(x.item.name, 13f, 180f, d.bold), 376f, y + 24f, 13f, Pal.ink, d.bold)
            val left = x.left
            val state = when {
                left == null -> "nə vaxt dəyişilib? ›"
                left <= 0 -> "${km(-left)} km keçib"
                else -> "${km(left)} km qalıb"
            }
            d.text(c, state, 712f, y + 24f, 12f, col, d.bold, Paint.Align.RIGHT)
            d.bar(c, 376f, y + 34f, 336f, if (left == null) 0f else (1 - left / x.item.interval).toFloat().coerceIn(0f, 1f), col)
            val last = x.item.lastKm
            val info = if (left == null || last == null) "hər ${km(x.item.interval)} km · son dəyişiklik km-ni yazın"
                else "dəyişilib: ${km((last % 100_000).toInt().toDouble())} km, ${dayLabel(x.item.lastAt)} · gedilib ${km(max(0.0, x.item.interval - left))} / ${km(x.item.interval)}"
            d.text(c, d.fit(info, 9.5f, 336f), 376f, y + 49f, 9.5f, if (left == null) Pal.dim else d.soft)
            button(c, 724f, y + 11f, 814f, y + h - 11f, if (left == null) "Yaz" else "Dəyişdim", Pal.green) { host.serviceDone(x.item.id) }
            // setrin qalan hissesi: yazilmayibsa son deyisiklik, yazilibsa tenzimleme
            hits.add(hits.size - 1, Hit(RectF(364f, y, 718f, y + h)) {
                if (x.item.lastKm == null) host.serviceDone(x.item.id) else host.serviceEdit(x.item.id)
            })
            // adin ustune toxunanda her iki halda tenzimleme
            hits.add(hits.size - 1, Hit(RectF(364f, y, 540f, y + 30f)) { host.serviceEdit(x.item.id) })
        }
        c.restore()
        if (maxScroll > 0) d.text(c, "↕", 826f, 376f, 10f, Pal.dim, d.reg, Paint.Align.RIGHT)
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
