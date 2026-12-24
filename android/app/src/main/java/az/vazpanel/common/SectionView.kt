package az.vazpanel

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import kotlin.math.abs
import kotlin.math.max

/** Trip bolmesinin butun hisselerine lazim olan Activity isleri. */
interface SectionHost {
    /** Xerite parcasi; null = hele yuklenmeyib ve ya internet yoxdur. */
    fun tile(z: Int, x: Int, y: Int): android.graphics.Bitmap?
    /** Telefonun son deqiq yeri; bilinmirse null. */
    fun lastPoint(): Pt?
    fun rename(fields: List<Triple<String, String, String>>)
    fun loadRoutes()
}

/** Bir hissenin (Gedisler, Yerler, Yollar, Masin) ekrani: solda siyahi, sagda secilen element. Olculer 844x390. */
abstract class SectionView(protected val d: DashView) {
    private class Hit(val r: RectF, val run: () -> Unit)
    private val hits = ArrayList<Hit>()
    protected var downX = 0f; private set
    protected var downY = 0f; private set
    private var lastY = 0f
    private var moved = false
    private var velocity = 0f          // ata buraxanda davam eden surusme (vahid/san)
    private var moveAt = 0L
    private var frameAt = 0L
    private var clip: RectF? = null
    private var listArea: RectF? = null
    protected var scroll = 0f
    protected var maxScroll = 0f
    protected val gray = Color.rgb(28, 32, 38)
    protected val p = Paint(Paint.ANTI_ALIAS_FLAG)
    /** Bu cekimde xerite gorunub: barmaq onun ustunde xeriteni idare edir. */
    protected var shownMap = false

    fun draw(c: Canvas) { hits.clear(); shownMap = false; glide(); content(c) }

    /** Barmaq galxandan sonra siyahi yavas-yavas dayanir. */
    private fun glide() {
        if (velocity == 0f) return
        val now = android.os.SystemClock.uptimeMillis()
        val dt = ((now - frameAt).coerceIn(0L, 50L)) / 1000f
        frameAt = now
        val before = scroll
        scroll = (scroll + velocity * dt).coerceIn(0f, maxScroll)
        velocity *= kotlin.math.exp(-dt / 0.33f)
        if (abs(velocity) < 12f || (dt > 0f && scroll == before)) velocity = 0f else d.postInvalidateOnAnimation()
    }
    protected abstract fun content(c: Canvas)
    open fun mapAt(x: Float, y: Float): MapPane? = null
    /** Geri duymesi: true = ozu hell etdi. */
    open fun back() = false

    protected fun hit(l: Float, t: Float, r: Float, b: Float, run: () -> Unit) {
        val box = RectF(l, t, r, b)
        clip?.let { if (!box.intersect(it)) return }   // gorunmeyen hisseye toxunmaq olmur
        hits += Hit(box, run)
    }

    protected fun chip(c: Canvas, x: Float, y: Float, s: String, on: Boolean, run: () -> Unit): Float {
        val w = d.textW(s, 11f, d.bold) + 16f
        d.rr(c, x, y, x + w, y + 24f, 8f, if (on) withAlpha(Pal.green, 0.2f) else gray)
        d.text(c, s, x + w / 2, y + 16f, 11f, if (on) Pal.green else d.soft, d.bold, Paint.Align.CENTER)
        hit(x - 2f, y - 4f, x + w + 2f, y + 28f, run)
        return x + w + 4f
    }

    protected fun button(c: Canvas, l: Float, t: Float, r: Float, b: Float, s: String, col: Int, run: () -> Unit) {
        d.rr(c, l, t, r, b, 9f, withAlpha(col, 0.18f))
        d.text(c, d.fit(s, 12.5f, r - l - 8f, d.bold), (l + r) / 2, (t + b) / 2 + 4.5f, 12.5f, col, d.bold, Paint.Align.CENTER)
        hit(l, t, r, b, run)
    }

    /** Bir setirde beraber enli duymeler. */
    protected fun actions(c: Canvas, l: Float, r: Float, t: Float, list: List<Triple<String, Int, () -> Unit>>) {
        if (list.isEmpty()) return
        val w = (r - l - 8f * (list.size - 1)) / list.size
        for ((i, a) in list.withIndex()) button(c, l + i * (w + 8f), t, l + i * (w + 8f) + w, t + 30f, a.first, a.second, a.third)
    }

    /** Surusen siyahi: kenardaki setirler yarimciq gorunur, sagda movqe zolagi var. */
    protected fun rows(c: Canvas, n: Int, top: Float, bot: Float, h: Float, l: Float = 86f, r: Float = 354f, row: (Int, Float) -> Unit) {
        val all = n * h
        maxScroll = max(0f, all - (bot - top)); scroll = scroll.coerceIn(0f, maxScroll)
        val area = RectF(l, top, r, bot)
        c.save(); c.clipRect(area)
        clip = area; d.textClip = area; listArea = area
        for (i in 0 until n) {
            val y = top + i * h - scroll
            if (y + h > top && y < bot) row(i, y)
        }
        clip = null; d.textClip = null
        c.restore()
        if (maxScroll <= 0f) return
        // zolaq: siyahinin uzunlugu ve harada oldugumuz
        val x = r - 4f
        d.rr(c, x, top, x + 3.5f, bot, 1.75f, Color.rgb(38, 44, 52))
        val len = max(24f, (bot - top) * (bot - top) / all)
        val at = top + (bot - top - len) * (scroll / maxScroll)
        d.rr(c, x, at, x + 3.5f, at + len, 1.75f, Color.rgb(150, 160, 172))
        // altda daha setir varsa solma
        if (scroll < maxScroll - 1f) {
            p.style = Paint.Style.FILL
            for (i in 0 until 4) { p.color = Color.argb(45 + i * 45, 23, 26, 31); c.drawRect(l, bot - 16f + i * 4f, x - 2f, bot - 12f + i * 4f, p) }
        }
    }

    protected fun empty(c: Canvas, x: Float, y: Float, s: String) = d.text(c, s, x, y, 12.5f, Pal.dim, d.med, Paint.Align.CENTER)

    /** Xeriteden yer secerken ortadaki nisan. */
    protected fun crosshair(c: Canvas, box: RectF) {
        val x = box.centerX(); val y = box.centerY()
        p.style = Paint.Style.FILL; p.color = Color.WHITE; c.drawCircle(x, y, 9f, p)
        p.color = Color.rgb(200, 30, 30); c.drawCircle(x, y, 6f, p)
        c.drawRect(x - 18f, y - 1f, x + 18f, y + 1f, p); c.drawRect(x - 1f, y - 18f, x + 1f, y + 18f, p)
    }

    /** Ortaq filtr paneli (Gedisler ve Analiz). */
    protected fun filterPanel(c: Canvas, f: TripFilter, found: Int, close: () -> Unit) {
        fun pill(x: Float, y: Float, w: Float, s: String, on: Boolean, run: () -> Unit) {
            d.rr(c, x, y, x + w, y + 38f, 11f, if (on) withAlpha(Pal.green, 0.22f) else gray)
            d.text(c, d.fit(s, 13.5f, w - 10f, d.bold), x + w / 2, y + 24f, 13.5f, if (on) Pal.green else d.soft, d.bold, Paint.Align.CENTER)
            hit(x, y - 3f, x + w, y + 41f, run)
        }
        fun label(s: String, y: Float) = d.text(c, s, 100f, y, 12f, Pal.muted, d.bold)
        d.card(c, 84f, 62f, 832f, 378f)
        label("Dövr", 86f)
        for ((i, s) in f.periods.withIndex()) pill(100f + i * 120f, 94f, 112f, s, f.period == i) { f.choose(i) }
        if (f.period != 0) {
            pill(590f, 94f, 40f, "‹", false) { f.offset-- }
            d.text(c, f.title(), 708f, 118f, 13f, Pal.ink, d.bold, Paint.Align.CENTER)
            pill(776f, 94f, 40f, "›", false) { if (f.offset < 0) f.offset++ }
        }
        label("Həftənin günü (bir neçəsini seçmək olar)", 154f)
        pill(100f, 162f, 84f, "Hamısı", f.days.isEmpty()) { f.days.clear() }
        for ((i, s) in DAYS.withIndex()) pill(192f + i * 89f, 162f, 82f, s, i in f.days) { if (!f.days.remove(i)) f.days.add(i) }
        label("Çıxış saatı", 222f)
        for ((i, s) in f.dayparts.withIndex()) pill(100f + i * 168f, 230f, 160f, s, f.daypart == i) { f.daypart = i }
        button(c, 524f, 340f, 628f, 370f, "Sıfırla", Pal.muted) { f.reset() }
        button(c, 636f, 340f, 816f, 370f, "Göstər · $found trip", Pal.green, close)
    }

    /** true = bu toxunma secim sayilmir (mes. qrafikde surusdurme). */
    protected open fun captured(action: Int, x: Float, y: Float) = false
    protected open fun drag(dy: Float) { scroll = (scroll + dy).coerceIn(0f, maxScroll) }

    fun touch(action: Int, x: Float, y: Float) {
        if (action == MotionEvent.ACTION_DOWN) {
            // surusen siyahiya toxunmaq onu saxlayir, setir secmir
            val stopping = abs(velocity) > 60f && listArea?.contains(x, y) == true   // yuxari duymeler hemise isleyir
            velocity = 0f; downX = x; downY = y; lastY = y; moved = stopping; moveAt = android.os.SystemClock.uptimeMillis()
        }
        val own = captured(action, x, y)
        if (action == MotionEvent.ACTION_MOVE) {
            if (abs(y - downY) > 6f || abs(x - downX) > 6f) moved = true
            if (moved && !own) {
                val before = scroll
                drag(lastY - y)
                val now = android.os.SystemClock.uptimeMillis()
                val dt = (now - moveAt).coerceAtLeast(8L) / 1000f
                velocity = if (scroll == before) 0f else velocity * 0.4f + (scroll - before) / dt * 0.6f
                moveAt = now
            }
            lastY = y
        }
        if (action == MotionEvent.ACTION_UP && !moved && !own) hits.lastOrNull { it.r.contains(x, y) }?.run?.invoke()
        if (action == MotionEvent.ACTION_UP) {
            // barmaq dayanib sonra galxibsa, davam etmir
            if (android.os.SystemClock.uptimeMillis() - moveAt > 90L) velocity = 0f
            velocity = velocity.coerceIn(-2500f, 2500f)
            frameAt = android.os.SystemClock.uptimeMillis()
        }
        d.invalidate()
    }
}
