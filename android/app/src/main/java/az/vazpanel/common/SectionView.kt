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
    protected var scroll = 0f
    protected var maxScroll = 0f
    protected val gray = Color.rgb(28, 32, 38)
    protected val p = Paint(Paint.ANTI_ALIAS_FLAG)
    /** Bu cekimde xerite gorunub: barmaq onun ustunde xeriteni idare edir. */
    protected var shownMap = false

    fun draw(c: Canvas) { hits.clear(); shownMap = false; content(c) }
    protected abstract fun content(c: Canvas)
    open fun mapAt(x: Float, y: Float): MapPane? = null
    /** Geri duymesi: true = ozu hell etdi. */
    open fun back() = false

    protected fun hit(l: Float, t: Float, r: Float, b: Float, run: () -> Unit) { hits += Hit(RectF(l, t, r, b), run) }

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

    /** Yalniz tam gorunen setirler cekilir; qalani surusdurme ile. */
    protected fun rows(c: Canvas, n: Int, top: Float, bot: Float, h: Float, row: (Int, Float) -> Unit) {
        maxScroll = max(0f, n * h - (bot - top)); scroll = scroll.coerceIn(0f, maxScroll)
        for (i in 0 until n) {
            val y = top + i * h - scroll
            if (y >= top - 0.5f && y + h <= bot + 0.5f) row(i, y)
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

    /** true = bu toxunma secim sayilmir (mes. qrafikde surusdurme). */
    protected open fun captured(action: Int, x: Float, y: Float) = false
    protected open fun drag(dy: Float) { scroll = (scroll + dy).coerceIn(0f, maxScroll) }

    fun touch(action: Int, x: Float, y: Float) {
        if (action == MotionEvent.ACTION_DOWN) { downX = x; downY = y; lastY = y; moved = false }
        val own = captured(action, x, y)
        if (action == MotionEvent.ACTION_MOVE) {
            if (abs(y - downY) > 6f || abs(x - downX) > 6f) moved = true
            if (moved && !own) drag(lastY - y)
            lastY = y
        }
        if (action == MotionEvent.ACTION_UP && !moved && !own) hits.lastOrNull { it.r.contains(x, y) }?.run?.invoke()
        d.invalidate()
    }
}
