package az.vazpanel

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RectF
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

// ---------- reng komekcileri ----------
fun mix(a: Int, b: Int, t: Float): Int {
    val u = t.coerceIn(0f, 1f)
    fun ch(x: Int, y: Int) = (x + (y - x) * u).toInt()
    return Color.rgb(ch(Color.red(a), Color.red(b)), ch(Color.green(a), Color.green(b)), ch(Color.blue(a), Color.blue(b)))
}

fun withAlpha(c: Int, a: Float) = Color.argb((a.coerceIn(0f, 1f) * 255).toInt(), Color.red(c), Color.green(c), Color.blue(c))

/** Pilleli reng skalasi: (deyer, reng) cutleri arasinda reng reval qarisir. */
fun colorScale(x: Float, stops: List<Pair<Float, Int>>): Int {
    if (x <= stops[0].first) return stops[0].second
    for (i in 1 until stops.size) {
        if (x <= stops[i].first) {
            val (x0, c0) = stops[i - 1]; val (x1, c1) = stops[i]
            return mix(c0, c1, (x - x0) / (x1 - x0))
        }
    }
    return stops.last().second
}

object Pal {
    val bg = Color.rgb(11, 13, 16)
    val rail = Color.rgb(8, 9, 11)
    val card = Color.rgb(21, 24, 29)
    val line = Color.rgb(35, 39, 46)
    val track = Color.rgb(37, 42, 49)
    val ink = Color.rgb(242, 244, 247)
    val muted = Color.rgb(154, 163, 174)
    val dim = Color.rgb(96, 104, 114)
    val green = Color.rgb(74, 222, 128)
    val red = Color.rgb(239, 68, 68)
    val blue = Color.rgb(56, 189, 248)
    val purple = Color.rgb(167, 139, 250)
    val amber = Color.rgb(245, 158, 11)
    val yellow = Color.rgb(250, 204, 21)
    val orange = Color.rgb(251, 146, 60)
    val teal = Color.rgb(45, 212, 191)
}

/**
 * Animasiyali ikonlar. Her ikon 24x24 vahidlik qutuda (-12..12) cekilir,
 * cagiran terefden olcu ve merkez verilir.
 */
class Icons {
    private val sp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND; strokeWidth = 1.8f
    }
    private val fp = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val path = Path()
    private val seg = Path()
    private val pm = PathMeasure()
    private val r = RectF()

    private inline fun box(c: Canvas, cx: Float, cy: Float, size: Float, body: () -> Unit) {
        c.save(); c.translate(cx, cy); c.scale(size / 24f, size / 24f)
        sp.strokeWidth = 1.8f; sp.pathEffect = null
        body()
        c.restore()
    }

    private fun stroke(col: Int, w: Float = 1.8f): Paint { sp.color = col; sp.strokeWidth = w; sp.pathEffect = null; return sp }
    private fun fill(col: Int): Paint { fp.color = col; return fp }
    private fun dashed(col: Int, on: Float, off: Float, phase: Float, w: Float = 1.8f): Paint {
        sp.color = col; sp.strokeWidth = w; sp.pathEffect = DashPathEffect(floatArrayOf(on, off), phase); return sp
    }

    private fun thermo(c: Canvas, x: Float, f: Float, col: Int) {
        r.set(x - 2.6f, -11f, x + 2.6f, 4f)
        c.drawRoundRect(r, 2.6f, 2.6f, stroke(col))
        c.drawCircle(x, 6.6f, 4.2f, fill(Pal.card))
        c.drawCircle(x, 6.6f, 4.2f, stroke(col))
        c.drawCircle(x, 6.6f, 2.4f, fill(col))
        val top = 4.5f - 13.5f * f.coerceIn(0f, 1f)
        r.set(x - 1.1f, top, x + 1.1f, 6f)
        c.drawRect(r, fill(col))
    }

    /** Termometr: f = dolma (0..1), heat = istilik dalgasinin fazasi. */
    fun thermometer(c: Canvas, cx: Float, cy: Float, size: Float, f: Float, col: Int, heat: Float) = box(c, cx, cy, size) {
        thermo(c, -3f, f, col)
        for (i in 0..1) {
            val ph = ((heat + i * 0.5f) % 1f)
            val x = 4.5f + i * 4f
            val y0 = 6f - ph * 6f
            path.reset(); path.moveTo(x, y0)
            path.quadTo(x + 1.8f, y0 - 2f, x, y0 - 4f); path.quadTo(x - 1.8f, y0 - 6f, x, y0 - 8f)
            c.drawPath(path, stroke(withAlpha(col, sin(PI.toFloat() * ph)), 1.6f))
        }
    }

    /** Daxil olan hava: termometr + soldan axan hava xetleri. */
    fun intake(c: Canvas, cx: Float, cy: Float, size: Float, f: Float, col: Int, air: Float, airCol: Int) = box(c, cx, cy, size) {
        thermo(c, 5f, f, col)
        for ((i, y) in listOf(-6f, -1f, 4f).withIndex()) {
            c.drawLine(-11f, y, -1f, y, dashed(airCol, 3f, 2f, -(air + i * 0.3f) * 10f, 1.6f))
        }
    }

    /** Drossel: plate = qapagin bucagi (0 bagli, 90 tam aciq), f = aciqliq, air = axin fazasi. */
    fun throttle(c: Canvas, cx: Float, cy: Float, size: Float, plate: Float, f: Float, col: Int, air: Float) = box(c, cx, cy, size) {
        val p = stroke(col)
        c.drawLine(-11f, -6f, 11f, -6f, p); c.drawLine(-11f, 6f, 11f, 6f, p)
        c.drawLine(-11f, -9f, -11f, 9f, p); c.drawLine(11f, -9f, 11f, 9f, p)
        if (f > 0.02f) {
            for (i in 0..2) {
                val x = -10f + ((air + i / 3f) % 1f) * 18f
                val y = -3f + i * 3f
                c.drawLine(x, y, x + 3.5f, y, stroke(withAlpha(col, 0.25f + 0.75f * f), 1.3f))
            }
        }
        c.save(); c.rotate(-plate)
        c.drawLine(0f, -5.2f, 0f, 5.2f, stroke(col, 2.4f))
        c.restore()
        c.drawCircle(0f, 0f, 1.6f, fill(col))
    }

    /** Yuklenme: 4 sutun, lit qeder yanir. */
    fun load(c: Canvas, cx: Float, cy: Float, size: Float, lit: Int, col: Int) = box(c, cx, cy, size) {
        for (i in 0..3) {
            val h = 4f + i * 4.5f
            r.set(-9f + i * 5f, 9f - h, -6f + i * 5f, 9f)
            c.drawRoundRect(r, 1f, 1f, fill(if (i < lit) col else withAlpha(col, 0.22f)))
        }
    }

    /** Batareya: f = dolma (11V..15V), blink = ildirimin parlaqligi. */
    fun battery(c: Canvas, cx: Float, cy: Float, size: Float, f: Float, col: Int, blink: Float) = box(c, cx, cy, size) {
        r.set(-10.5f, -6.5f, 8f, 6.5f); c.drawRoundRect(r, 2f, 2f, stroke(col))
        r.set(8.5f, -2.5f, 11f, 2.5f); c.drawRoundRect(r, 0.8f, 0.8f, fill(col))
        r.set(-8.6f, -4.6f, -8.6f + 14.7f * f.coerceIn(0f, 1f), 4.6f); c.drawRect(r, fill(withAlpha(col, 0.3f)))
        path.reset()
        path.moveTo(0.5f, -5f); path.lineTo(-3.5f, 0.8f); path.lineTo(-0.6f, 0.8f)
        path.lineTo(-1.6f, 5f); path.lineTo(2.6f, -0.8f); path.lineTo(-0.3f, -0.8f); path.close()
        c.drawPath(path, fill(withAlpha(col, 0.35f + 0.65f * blink)))
    }

    /** Yanacaq damcisi: drop = kicik damcinin dusme fazasi (0..1). */
    fun drop(c: Canvas, cx: Float, cy: Float, size: Float, col: Int, drop: Float) = box(c, cx, cy, size) {
        path.reset()
        path.moveTo(0f, -11f)
        path.cubicTo(4f, -6f, 6f, -3f, 6f, 0f)
        path.cubicTo(6f, 3.6f, 3.3f, 5.5f, 0f, 5.5f)
        path.cubicTo(-3.3f, 5.5f, -6f, 3.6f, -6f, 0f)
        path.cubicTo(-6f, -3f, -4f, -6f, 0f, -11f)
        c.drawPath(path, stroke(col))
        c.drawCircle(0f, 0.6f, 2f, fill(withAlpha(col, 0.5f)))
        val y = 7.5f + drop * 4f
        c.drawCircle(0f, y, 1.4f, fill(withAlpha(col, 1f - drop)))
    }

    /** Yanacaq kolonkasi: flow = sanginin icinde axin fazasi. */
    fun pump(c: Canvas, cx: Float, cy: Float, size: Float, col: Int, flow: Float) = box(c, cx, cy, size) {
        r.set(-9.5f, -10f, 1.5f, 9.5f); c.drawRoundRect(r, 1.8f, 1.8f, stroke(col))
        r.set(-7f, -7.5f, -1f, -2.5f); c.drawRoundRect(r, 0.8f, 0.8f, fill(withAlpha(col, 0.45f)))
        c.drawLine(-11.5f, 9.5f, 3.5f, 9.5f, stroke(col))
        path.reset()
        path.moveTo(1.5f, -3f); path.lineTo(5f, -3f); path.quadTo(8f, -3f, 8f, 0f)
        path.lineTo(8f, 5f); path.quadTo(8f, 7.5f, 10f, 7.5f)
        c.drawPath(path, dashed(col, 2f, 1.6f, -flow * 7.2f))
        c.drawLine(8f, -3f, 9.5f, -7f, stroke(col))
    }

    /** Porsen: phase = deveran fazasi (0..1). */
    fun piston(c: Canvas, cx: Float, cy: Float, size: Float, col: Int, phase: Float) = box(c, cx, cy, size) {
        val p = stroke(col)
        c.drawLine(-7.5f, -11f, -7.5f, 3f, p); c.drawLine(7.5f, -11f, 7.5f, 3f, p)
        val th = phase * 2f * PI.toFloat()
        val yp = -9.5f + 3.5f * (1f - cos(th))
        r.set(-5.8f, yp, 5.8f, yp + 5f); c.drawRoundRect(r, 1f, 1f, fill(col))
        val px = 2.6f * sin(th); val py = 7.5f - 2.6f * cos(th)
        c.drawLine(0f, yp + 3f, px, py, stroke(col, 1.8f))
        c.drawCircle(0f, 7.5f, 2.6f, stroke(withAlpha(col, 0.5f), 1.2f))
        c.drawCircle(px, py, 1.2f, fill(col))
    }

    /** Kicik spidometr: needle -80..80 derece, road = yol xetlerinin fazasi. */
    fun speedo(c: Canvas, cx: Float, cy: Float, size: Float, col: Int, needle: Float, road: Float) = box(c, cx, cy, size) {
        r.set(-10f, -9f, 10f, 11f)
        c.drawArc(r, 180f, 180f, false, stroke(col))
        c.save(); c.rotate(needle, 0f, 1f)
        c.drawLine(0f, 1f, 0f, -6.5f, stroke(col, 2f))
        c.restore()
        c.drawCircle(0f, 1f, 1.7f, fill(col))
        c.drawLine(-11f, 8.5f, 11f, 8.5f, dashed(col, 3f, 2.5f, -road * 5.5f, 1.6f))
    }

    /** Ventilyator: rot = firlanma bucagi. */
    fun fan(c: Canvas, cx: Float, cy: Float, size: Float, col: Int, rot: Float) = box(c, cx, cy, size) {
        c.drawCircle(0f, 0f, 11f, stroke(withAlpha(col, 0.35f), 1.4f))
        c.save(); c.rotate(rot)
        for (i in 0..3) {
            c.rotate(90f)
            r.set(1.2f, -2.8f, 9.6f, 2.8f)
            c.drawOval(r, stroke(col, 1.7f))
        }
        c.restore()
        c.drawCircle(0f, 0f, 1.8f, fill(col))
    }

    /** Sam: flash = qigilcimin parlaqligi (0..1). */
    fun sparkPlug(c: Canvas, cx: Float, cy: Float, size: Float, col: Int, flash: Float) = box(c, cx, cy, size) {
        r.set(-1.6f, -12f, 1.6f, -9f); c.drawRect(r, fill(col))
        r.set(-3f, -9f, 3f, -2f); c.drawRoundRect(r, 1f, 1f, stroke(col))
        r.set(-4.8f, -2f, 4.8f, 1.5f); c.drawRect(r, fill(col))
        r.set(-2.6f, 1.5f, 2.6f, 5.5f); c.drawRect(r, stroke(col, 1.4f))
        c.drawLine(0f, 5.5f, 0f, 7.6f, stroke(col))
        path.reset(); path.moveTo(2.6f, 5.5f); path.lineTo(2.6f, 9.6f); path.lineTo(0.8f, 9.6f)
        c.drawPath(path, stroke(col, 1.4f))
        if (flash > 0.02f) {
            val sc = withAlpha(Pal.yellow, flash)
            for (a in listOf(-150f, -110f, -70f, -30f, 200f)) {
                val rad = Math.toRadians(a.toDouble())
                val x0 = (cos(rad) * 1.3f).toFloat(); val y0 = 9f + (sin(rad) * 1.3f).toFloat()
                val x1 = (cos(rad) * 3.4f).toFloat(); val y1 = 9f + (sin(rad) * 3.4f).toFloat()
                c.drawLine(x0 - 3f, y0, x1 - 3f, y1, stroke(sc, 1.2f))
            }
            c.drawCircle(-3f, 9f, 1f, fill(sc))
        }
    }

    /** Lyambda dalgasi: phase = dalganin surusmesi, amp/len = forma, dot = noqtenin hundurluyu (0 asagi, 1 yuxari). */
    fun wave(c: Canvas, cx: Float, cy: Float, size: Float, col: Int, phase: Float, amp: Float, len: Float, dot: Float) = box(c, cx, cy, size) {
        path.reset()
        var x = -11f
        while (x <= 7f) {
            val y = amp * sin((x / len + phase) * 2f * PI.toFloat())
            if (x == -11f) path.moveTo(x, y) else path.lineTo(x, y)
            x += 0.5f
        }
        c.drawPath(path, stroke(col))
        val dy = 7f - 14f * dot.coerceIn(0f, 1f)
        c.drawCircle(9f, dy, 2.2f, fill(Color.WHITE))
    }

    /** Qisamuddetli korreksiya: v = -10..10 %, ox yuxari/asagi surusur. */
    fun trimShort(c: Canvas, cx: Float, cy: Float, size: Float, col: Int, v: Float) = box(c, cx, cy, size) {
        c.drawLine(-11f, 0f, 11f, 0f, dashed(withAlpha(col, 0.6f), 2f, 2f, 0f, 1.4f))
        val o = -(v / 10f).coerceIn(-1f, 1f) * 3.5f
        val p = stroke(col)
        c.drawLine(0f, -7f + o, 0f, 7f + o, p)
        c.drawLine(-3f, -4f + o, 0f, -7f + o, p); c.drawLine(3f, -4f + o, 0f, -7f + o, p)
        c.drawLine(-3f, 4f + o, 0f, 7f + o, p); c.drawLine(3f, 4f + o, 0f, 7f + o, p)
    }

    /** Uzunmuddetli korreksiya: v = -6..6 %, flow = kesik xettin axini. */
    fun trimLong(c: Canvas, cx: Float, cy: Float, size: Float, col: Int, v: Float, flow: Float) = box(c, cx, cy, size) {
        val p = stroke(col)
        c.drawLine(-10f, -10f, -10f, 9f, p); c.drawLine(-10f, 9f, 11f, 9f, p)
        val o = -(v / 6f).coerceIn(-1f, 1f) * 4f
        c.drawLine(-7f, 1f + o, 11f, 1f + o, dashed(withAlpha(col, 0.55f), 2f, 2f, -flow * 8f, 1.3f))
        path.reset()
        path.moveTo(-7f, 5f + o); path.lineTo(-3f, 1.5f + o); path.lineTo(0.5f, 3f + o)
        path.lineTo(5f, -1.5f + o); path.lineTo(9f, -3.5f + o)
        c.drawPath(path, p)
        c.drawCircle(9f, -3.5f + o, 1.4f, fill(col))
    }

    /** Saniyeolcen: angle = eqrebin bucagi. */
    fun stopwatch(c: Canvas, cx: Float, cy: Float, size: Float, col: Int, angle: Float) = box(c, cx, cy, size) {
        c.drawCircle(0f, 2f, 8.6f, stroke(col))
        r.set(-2.4f, -11.5f, 2.4f, -9.3f); c.drawRoundRect(r, 0.8f, 0.8f, fill(col))
        c.drawLine(0f, -9.3f, 0f, -6.6f, stroke(col))
        c.drawLine(6.3f, -5f, 7.8f, -6.5f, stroke(col))
        c.save(); c.rotate(angle, 0f, 2f)
        c.drawLine(0f, 2f, 0f, -4f, stroke(col, 2f))
        c.restore()
        c.drawCircle(0f, 2f, 1.5f, fill(col))
    }

    /** Muherrik (Check Engine): a = parlaqliq. */
    fun engine(c: Canvas, cx: Float, cy: Float, size: Float, col: Int, a: Float = 1f) = box(c, cx, cy, size) {
        path.reset()
        path.moveTo(-10f, -2f); path.lineTo(-7f, -2f); path.lineTo(-7f, -5f); path.lineTo(-3f, -5f)
        path.lineTo(-3f, -7.5f); path.lineTo(2f, -7.5f); path.lineTo(2f, -5f); path.lineTo(4f, -5f)
        path.lineTo(6.5f, -2f); path.lineTo(8f, -2f); path.lineTo(8f, -4f); path.lineTo(10.5f, -4f)
        path.lineTo(10.5f, 5f); path.lineTo(8f, 5f); path.lineTo(8f, 3f); path.lineTo(6.5f, 3f)
        path.lineTo(4f, 7f); path.lineTo(-4f, 7f); path.lineTo(-7f, 4f); path.lineTo(-10f, 4f); path.close()
        c.drawPath(path, stroke(withAlpha(col, a)))
    }

    /** Qalxan + tesdiq isaresi: draw = isarenin cekilme hissesi (0..1). */
    fun shield(c: Canvas, cx: Float, cy: Float, size: Float, col: Int, draw: Float) = box(c, cx, cy, size) {
        path.reset()
        path.moveTo(0f, -11f); path.lineTo(8.5f, -7.5f); path.lineTo(8.5f, 0f)
        path.quadTo(8.5f, 7.5f, 0f, 11f); path.quadTo(-8.5f, 7.5f, -8.5f, 0f); path.lineTo(-8.5f, -7.5f); path.close()
        c.drawPath(path, stroke(col))
        path.reset(); path.moveTo(-4f, 0f); path.lineTo(-1f, 3.2f); path.lineTo(4.5f, -3.2f)
        pm.setPath(path, false)
        seg.reset(); pm.getSegment(0f, pm.length * draw.coerceIn(0f, 1f), seg, true)
        c.drawPath(seg, stroke(col, 2.1f))
    }

    /** Dovre oxlari: rot = firlanma bucagi. */
    fun cycle(c: Canvas, cx: Float, cy: Float, size: Float, col: Int, rot: Float) = box(c, cx, cy, size) {
        c.save(); c.rotate(rot)
        r.set(-8f, -8f, 8f, 8f)
        val p = stroke(col)
        for (k in 0..1) {
            val start = 200f + k * 180f
            c.drawArc(r, start, 120f, false, p)
            val e = Math.toRadians((start + 120f).toDouble())
            val ex = (8 * cos(e)).toFloat(); val ey = (8 * sin(e)).toFloat()
            val tx = (-sin(e)).toFloat(); val ty = cos(e).toFloat()
            c.drawLine(ex, ey, ex - tx * 3f + ex / 8f * 2f, ey - ty * 3f + ey / 8f * 2f, p)
            c.drawLine(ex, ey, ex - tx * 3f - ex / 8f * 2f, ey - ty * 3f - ey / 8f * 2f, p)
        }
        c.restore()
        c.drawCircle(0f, 0f, 1.6f, fill(col))
    }

    /** Yol: flow = orta xetlerin axini. */
    fun road(c: Canvas, cx: Float, cy: Float, size: Float, col: Int, flow: Float) = box(c, cx, cy, size) {
        val p = stroke(col)
        c.drawLine(-4f, -11f, -9f, 11f, p); c.drawLine(4f, -11f, 9f, 11f, p)
        c.drawLine(0f, -11f, 0f, 11f, dashed(col, 3f, 3f, -flow * 6f, 1.8f))
    }

    /** Prosessor: pulse = merkezin parlaqligi. */
    fun chip(c: Canvas, cx: Float, cy: Float, size: Float, col: Int, pulse: Float) = box(c, cx, cy, size) {
        r.set(-6.5f, -6.5f, 6.5f, 6.5f); c.drawRoundRect(r, 1.6f, 1.6f, stroke(col))
        r.set(-2.8f, -2.8f, 2.8f, 2.8f); c.drawRoundRect(r, 0.8f, 0.8f, fill(withAlpha(col, 0.25f + 0.75f * pulse)))
        val p = stroke(col, 1.5f)
        for (i in -1..1) {
            val q = i * 3.6f
            c.drawLine(q, -6.5f, q, -10f, p); c.drawLine(q, 6.5f, q, 10f, p)
            c.drawLine(-6.5f, q, -10f, q, p); c.drawLine(6.5f, q, 10f, q, p)
        }
    }

    /** Yenileme isaresi: rot = firlanma bucagi. */
    fun refresh(c: Canvas, cx: Float, cy: Float, size: Float, col: Int, rot: Float) = box(c, cx, cy, size) {
        c.save(); c.rotate(rot)
        r.set(-8f, -8f, 8f, 8f)
        val p = stroke(col, 2f)
        c.drawArc(r, 0f, 290f, false, p)
        c.drawLine(8f, 0f, 8f, -5f, p); c.drawLine(8f, 0f, 3.5f, -1f, p)
        c.restore()
    }

    // ---------- menyu ikonlari ----------
    fun navGauge(c: Canvas, cx: Float, cy: Float, size: Float, col: Int) = box(c, cx, cy, size) {
        r.set(-10f, -8f, 10f, 12f)
        c.drawArc(r, 160f, 220f, false, stroke(col, 2f))
        c.drawLine(0f, 2f, 5f, -3f, stroke(col, 2f))
        c.drawCircle(0f, 2f, 1.6f, fill(col))
    }

    fun navPulse(c: Canvas, cx: Float, cy: Float, size: Float, col: Int) = box(c, cx, cy, size) {
        path.reset()
        path.moveTo(-11f, 0f); path.lineTo(-5f, 0f); path.lineTo(-2.5f, -7f)
        path.lineTo(1.5f, 7f); path.lineTo(4f, 0f); path.lineTo(11f, 0f)
        c.drawPath(path, stroke(col, 2f))
    }

    fun navEngine(c: Canvas, cx: Float, cy: Float, size: Float, col: Int) = engine(c, cx, cy, size, col, 1f)

    /** Trip: iki noqte arasinda yol. */
    fun navTrip(c: Canvas, cx: Float, cy: Float, size: Float, col: Int) = box(c, cx, cy, size) {
        c.drawCircle(-7f, 7f, 2.6f, stroke(col, 2f)); c.drawCircle(7f, -7f, 2.6f, stroke(col, 2f))
        path.reset(); path.moveTo(-4f, 7f); path.lineTo(4f, 7f); path.quadTo(8f, 7f, 8f, 3.5f)
        path.quadTo(8f, 0f, 4f, 0f); path.lineTo(-4f, 0f); path.quadTo(-8f, 0f, -8f, -3.5f)
        path.quadTo(-8f, -7f, -4f, -7f); path.lineTo(4f, -7f)
        c.drawPath(path, stroke(col, 2f))
    }

    /** Servis: acar. */
    fun navService(c: Canvas, cx: Float, cy: Float, size: Float, col: Int) = box(c, cx, cy, size) {
        path.reset(); path.moveTo(-8f, 8f); path.lineTo(1f, -1f)
        c.drawPath(path, stroke(col, 3.4f))
        path.reset(); path.moveTo(8f, -5f); path.lineTo(5f, -2f); path.lineTo(2f, -5f); path.lineTo(5f, -8f)
        path.quadTo(-1f, -10f, -1f, -4f); path.quadTo(0f, 2f, 7f, 0f); path.quadTo(10f, -2f, 8f, -5f)
        c.drawPath(path, stroke(col, 2f))
    }

    companion object {
        fun pulse(t: Float, period: Float) = 0.5f + 0.5f * sin(t / period * 2f * PI.toFloat())
        fun blink(t: Float, period: Float) = abs(sin(t / period * PI.toFloat()))
    }
}
