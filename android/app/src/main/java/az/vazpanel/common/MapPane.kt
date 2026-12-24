package az.vazpanel

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min

class MapLine(val pts: List<Pt>, val color: Int, val width: Float = 2.6f)

/** s = bir z0 dunya pikselinin ekrandaki olcusu. 0.62 * 2^z = bir parca pikseli 0.62 ekran vahididir. */
private const val K = 0.62

/** Surusdurulen ve yaxinlasdirilan xerite. */
class MapPane(private val d: DashView, private val tile: (Int, Int, Int) -> android.graphics.Bitmap?) {
    val box = RectF()
    private var cx = 0.0; private var cy = 0.0; private var s = K * 32768
    private var key = ""
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bmpPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val path = Path(); private val rect = RectF()

    fun x(pt: Pt) = (box.centerX() + (mercX(pt.lon, 0) - cx) * s).toFloat()
    fun y(pt: Pt) = (box.centerY() + (mercY(pt.lat, 0) - cy) * s).toFloat()
    val scale get() = s

    /** Yeni mezmun ve ya yeni olcu: butun noqteler sigsin. Eks halda istifadecinin baxdigi yer qalir. */
    fun fit(area: RectF, pts: List<Pt>, id: String) {
        val k = "$id|${area.left}|${area.top}|${area.right}|${area.bottom}"
        box.set(area)
        if (k == key || pts.isEmpty()) return
        key = k
        val x0 = pts.minOf { mercX(it.lon, 0) }; val x1 = pts.maxOf { mercX(it.lon, 0) }
        val y0 = pts.minOf { mercY(it.lat, 0) }; val y1 = pts.maxOf { mercY(it.lat, 0) }
        cx = (x0 + x1) / 2; cy = (y0 + y1) / 2
        s = limit(min((area.width() - 28) / max(x1 - x0, 1e-9), (area.height() - 28) / max(y1 - y0, 1e-9)))
    }

    fun reset() { key = "" }

    /** Noqte gorunmurse, xerite onu ortaya getirir (miqyas deyismir). */
    fun follow(pt: Pt) {
        val px = x(pt); val py = y(pt)
        if (px > box.left + 20 && px < box.right - 20 && py > box.top + 20 && py < box.bottom - 20) return
        cx = mercX(pt.lon, 0); cy = mercY(pt.lat, 0)
    }

    /** Xeritenin ortasindaki noqte (yer secmek ucun). */
    fun center() = Pt(Math.toDegrees(kotlin.math.atan(kotlin.math.sinh(Math.PI * (1 - cy / 128.0)))), cx / 256.0 * 360 - 180)

    private fun limit(v: Double) = v.coerceIn(K * 16, K * (1 shl 19))

    fun pan(dx: Float, dy: Float) { cx -= dx / s; cy -= dy / s }

    /** (ax, ay) noqtesi yerinde qalir. */
    fun zoom(f: Float, ax: Float = box.centerX(), ay: Float = box.centerY()) {
        val wx = cx + (ax - box.centerX()) / s; val wy = cy + (ay - box.centerY()) / s
        s = limit(s * f)
        cx = wx - (ax - box.centerX()) / s; cy = wy - (ay - box.centerY()) / s
    }

    fun draw(c: Canvas, lines: List<MapLine>, dots: List<Triple<Pt, Int, Float>>, labels: List<Pair<Pt, String>> = emptyList()) {
        c.save(); c.clipRect(box)
        p.style = Paint.Style.FILL; p.color = Color.rgb(28, 32, 38); c.drawRect(box, p)
        val z = floor(ln(s / K) / ln(2.0) + 0.5).toInt().coerceIn(2, 19)
        val n = 1 shl z
        val ts = 256 * s / n                       // bir parcanin ekrandaki olcusu
        val left = cx * s - box.width() / 2; val top = cy * s - box.height() / 2
        var any = false
        for (tx in floor(left / ts).toInt()..floor((left + box.width()) / ts).toInt())
            for (ty in floor(top / ts).toInt()..floor((top + box.height()) / ts).toInt()) {
                if (ty < 0 || ty >= n) continue
                val bmp = tile(z, ((tx % n) + n) % n, ty) ?: continue
                any = true
                val l = (box.left + tx * ts - left).toFloat(); val t = (box.top + ty * ts - top).toFloat()
                rect.set(l, t, l + ts.toFloat() + 0.5f, t + ts.toFloat() + 0.5f)
                c.drawBitmap(bmp, null, rect, bmpPaint)
            }
        p.style = Paint.Style.STROKE; p.strokeJoin = Paint.Join.ROUND; p.strokeCap = Paint.Cap.ROUND
        for (line in lines) {
            path.reset()
            for ((i, pt) in line.pts.withIndex()) if (i == 0) path.moveTo(x(pt), y(pt)) else path.lineTo(x(pt), y(pt))
            if (any) { p.strokeWidth = line.width + 2.2f; p.color = Color.WHITE; c.drawPath(path, p) }
            p.strokeWidth = line.width; p.color = line.color; c.drawPath(path, p)
        }
        p.style = Paint.Style.FILL
        for ((pt, col, r) in dots) { p.color = col; c.drawCircle(x(pt), y(pt), r, p) }
        for ((pt, text) in labels) {
            val px = x(pt); val py = y(pt)
            if (!box.contains(px, py)) continue
            val name = d.fit(text, 11f, 120f, d.bold)
            val w = d.textW(name, 11f, d.bold) + 12f
            val lx = px.coerceIn(box.left + w / 2, box.right - w / 2); val ly = max(box.top + 17f, py - 12f)
            d.rr(c, lx - w / 2, ly - 16f, lx + w / 2, ly + 1f, 6f, Color.argb(235, 14, 17, 22))
            d.text(c, name, lx, ly - 4f, 11f, Pal.ink, d.bold, Paint.Align.CENTER)
        }
        // OSM sertine gore menbe gosterilir
        val credit = if (any) "© OpenStreetMap" else "Xəritə üçün internet lazımdır"
        val w = d.textW(credit, 9f, d.reg) + 8f
        p.color = Color.argb(200, 255, 255, 255); c.drawRect(box.right - w, box.bottom - 13f, box.right, box.bottom, p)
        d.text(c, credit, box.right - 4f, box.bottom - 3.5f, 9f, Color.BLACK, d.reg, Paint.Align.RIGHT)
        c.restore()
    }

    /** + / − duymeleri sol ust kosede; toxunma sahelerini sahibi qeyd edir. */
    fun buttons(c: Canvas, hit: (Float, Float, Float, Float, () -> Unit) -> Unit) {
        for ((i, t) in listOf("+", "−").withIndex()) {
            val l = box.left + 6f; val t0 = box.top + 6f + i * 32f
            d.rr(c, l, t0, l + 28f, t0 + 28f, 8f, Color.argb(225, 14, 17, 22))
            d.text(c, t, l + 14f, t0 + 20f, 18f, Pal.ink, d.bold, Paint.Align.CENTER)
            hit(l - 4f, t0 - 2f, l + 34f, t0 + 30f) { zoom(if (i == 0) 1.7f else 1 / 1.7f) }
        }
    }
}
