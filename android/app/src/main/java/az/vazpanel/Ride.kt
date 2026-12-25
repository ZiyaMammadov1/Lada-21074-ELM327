package az.vazpanel

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max

/** Yazma ekraninin Activity-den istediyi isler. */
interface RideHost {
    var rideSleep: Boolean
    fun dimScreen(dim: Boolean)
    /** Tesdiq sorusmadan bitirir: duyme onsuz da basib saxlanilir. */
    fun finishNow()
}

const val SLEEP_AFTER = 20_000L
const val HOLD_MS = 1000L

/** Az enerji aparan yazma ekrani (AMOLED): qara fon, solgun reqemler, animasiya yoxdur. */
class Ride(private val d: DashView, private val host: TripHost) {
    private val back = RectF(24f, 20f, 150f, 64f)
    private val gear = RectF(776f, 20f, 820f, 64f)
    private val left = RectF(24f, 290f, 412f, 366f)
    private val right = RectF(432f, 290f, 820f, 366f)
    private val menuBox = RectF(524f, 68f, 820f, 122f)
    var menu = false; private set

    private var touchedAt = 0L
    private var swallow = false
    private var downX = 0f; private var downY = 0f
    private var holdAt = 0L
    val holding get() = holdAt != 0L
    private val hold = Runnable { if (holding) { holdAt = 0L; swallow = true; host.finishNow(); d.invalidate() } }

    private var jamMs = 0L
    private var jamFor = ""
    private var jamAt = 0L

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val clockFmt = SimpleDateFormat("HH:mm", Locale.US)
    private val big = Color.rgb(154, 154, 149)
    private val mid = Color.rgb(110, 110, 106)
    private val low = Color.rgb(74, 74, 70)

    val asleep get() = host.rideSleep && !holding && System.currentTimeMillis() - touchedAt > SLEEP_AFTER

    fun wake() { touchedAt = System.currentTimeMillis() }
    fun open() { wake(); menu = false; holdAt = 0L; swallow = false }
    internal fun sleepNow() { touchedAt = 0L }

    private fun clock(ms: Double): String {
        val s = (max(0.0, ms) / 1000).toLong()
        return if (s >= 3600) String.format(Locale.US, "%d:%02d:%02d", s / 3600, s % 3600 / 60, s % 60) else String.format(Locale.US, "%02d:%02d", s / 60, s % 60)
    }

    fun elapsed(t: Trip, now: Long) = clock((if (t.paused) t.pauseAt else now.toDouble()) - t.start - t.pausedMs)

    /** Probka deqiqede bir defe yazilmis melumatdan hesablanir (gedisin detali ile eyni qayda). */
    private fun jam(t: Trip, now: Long) {
        if (jamFor != t.id) { jamFor = t.id; jamMs = 0L; jamAt = 0L }
        if (now - jamAt < 60_000) return
        jamAt = now
        host.loadTrip(t.id) { l -> if (jamFor == t.id) { jamMs = flowMs(jamSegments(t, l), Flow.JAM); d.invalidate() } }
    }

    private fun outline(c: Canvas, r: RectF, col: Int) {
        p.style = Paint.Style.STROKE; p.strokeWidth = 1.2f; p.color = col
        c.drawRoundRect(r, 14f, 14f, p)
        p.style = Paint.Style.FILL
    }

    private fun label(c: Canvas, s: String, x: Float, y: Float, size: Float, col: Int, al: Paint.Align = Paint.Align.CENTER) =
        d.text(c, s, x, y, size, col, d.med, al)

    fun draw(c: Canvas) {
        val r = host.recorder
        val t = r.trip ?: return
        val now = System.currentTimeMillis()
        jam(t, now)
        val km = String.format(Locale.US, "%.1f", r.kmNow(now))
        if (asleep) {
            // yazi her deqiqe yerini deyisir: ekranda iz qalmasin
            val spot = ((now / 60_000) % 4).toInt()
            val x = 422f + floatArrayOf(-160f, 130f, -90f, 180f)[spot]
            val y = 190f + floatArrayOf(-60f, 45f, 85f, -75f)[spot]
            if (t.paused) label(c, "Fasilə", x, y - 52f, 16f, low)
            label(c, elapsed(t, now), x, y, 48f, low)
            label(c, "$km km", x, y + 36f, 24f, low)
            return
        }
        outline(c, back, Color.rgb(47, 106, 69))
        label(c, "‹ Tətbiq", back.centerX(), back.centerY() + 6f, 16f, Color.rgb(143, 191, 159))
        outline(c, gear, Color.rgb(58, 58, 54))
        label(c, "⚙", gear.centerX(), gear.centerY() + 7f, 20f, big)

        val gps = when {
            r.fix != null && now - r.fix!!.t < 10_000 -> "GPS yaxşıdır"
            !t.demo && !host.gpsReady() -> "GPS icazəsi yox"
            else -> "GPS axtarılır"
        }
        val state = if (t.paused) "Fasilə · ${durLabel(now - t.pauseAt)}" else "Yazılır · $gps" + if (t.demo) " · demo" else ""
        p.style = Paint.Style.FILL; p.color = if (t.paused) Color.rgb(128, 102, 47) else Color.rgb(47, 106, 69)
        c.drawCircle(172f, 42f, 4f, p)
        label(c, state, 184f, 47f, 14f, mid, Paint.Align.LEFT)
        label(c, clockFmt.format(Date(now)), 762f, 47f, 14f, mid, Paint.Align.RIGHT)

        d.text(c, elapsed(t, now), 230f, 192f, 84f, big, d.reg, Paint.Align.CENTER)
        label(c, "müddət", 230f, 220f, 14f, low)
        d.text(c, km, 614f, 192f, 84f, big, d.reg, Paint.Align.CENTER)
        label(c, "km", 614f, 220f, 14f, low)
        val extra = listOfNotNull("probka ${durLabel(jamMs.toDouble())}",
            if (!t.taxi && t.dataMs > 0.0) "benzin ${String.format(Locale.US, "%.2f", t.liters)} L ölçülüb" else null)
        label(c, extra.joinToString(" · "), 422f, 260f, 17f, Color.rgb(128, 102, 47))

        outline(c, left, Color.rgb(58, 58, 54))
        label(c, if (t.paused) "Davam et" else "Fasilə", left.centerX(), left.centerY() + 6f, 18f, big)
        if (holding) {
            val f = ((now - holdAt).toFloat() / HOLD_MS).coerceIn(0f, 1f)
            p.color = Color.rgb(79, 42, 42)
            c.drawRoundRect(right.left, right.top, right.left + right.width() * f, right.bottom, 14f, 14f, p)
        }
        outline(c, right, Color.rgb(79, 42, 42))
        label(c, "Bitir · basıb saxlayın", right.centerX(), right.centerY() + 6f, 18f, Color.rgb(156, 94, 94))

        if (menu) {
            d.rr(c, menuBox.left, menuBox.top, menuBox.right, menuBox.bottom, 14f, Color.rgb(22, 24, 28))
            label(c, "Yuxu rejimi", menuBox.left + 18f, menuBox.centerY() + 6f, 16f, big, Paint.Align.LEFT)
            val on = host.rideSleep
            d.rr(c, 744f, 81f, 800f, 109f, 14f, if (on) Color.rgb(47, 106, 69) else Color.rgb(58, 58, 54))
            p.color = Color.rgb(232, 232, 228); c.drawCircle(if (on) 786f else 758f, 95f, 11f, p)
        }
    }

    fun touch(action: Int, x: Float, y: Float) {
        if (action == MotionEvent.ACTION_DOWN) {
            // yuxudan oyadan toxunus hec ne basmir
            swallow = asleep
            wake()
            downX = x; downY = y
            if (!swallow && right.contains(x, y)) { holdAt = touchedAt; d.postDelayed(hold, HOLD_MS) }
        } else if (action == MotionEvent.ACTION_MOVE) {
            if (holding && !right.contains(x, y)) cancel()
        } else {
            wake()
            val tap = action == MotionEvent.ACTION_UP && !swallow
            cancel()
            if (tap) tap(x, y)
        }
        d.invalidate()
    }

    private fun cancel() { holdAt = 0L; d.removeCallbacks(hold) }

    private fun tap(x: Float, y: Float) {
        fun on(r: RectF) = r.contains(x, y) && r.contains(downX, downY)
        val t = host.recorder.trip ?: return
        when {
            on(gear) -> menu = !menu
            menu && on(menuBox) -> host.rideSleep = !host.rideSleep
            menu -> menu = false
            on(back) -> { d.screen = 3 }
            on(left) -> if (t.paused) host.resumeTrip() else host.pauseTrip()
        }
    }
}
