package az.vazpanel

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

/**
 * VAZ Panel - DEMO versiya.
 * Masina qosulmur: PowerShell test proqramindaki demo melumatlarini 100 ms-den bir gosterir.
 * Iki rejim: standart OBD (Mode 01) ve VAZ-in oz KWP2000 bloku (21 01).
 */
class MainActivity : Activity() {
    private val green = Color.rgb(0x5f, 0xe3, 0x9a)
    private val gray = Color.rgb(0x8a, 0x94, 0x9e)
    private val cyan = Color.rgb(0x6c, 0xc4, 0xff)
    private val yellow = Color.rgb(0xff, 0xd2, 0x4a)
    private val red = Color.rgb(0xff, 0x7b, 0x8b)

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var screen: TextView
    private lateinit var btnObd: Button
    private lateinit var btnVaz: Button
    private var vazMode = false
    private var t = 0.0
    private var temp = 86.0
    private val rnd = Random(7)
    private var prev: IntArray? = null
    private val changedAt = LongArray(64)
    private val clock = SimpleDateFormat("HH:mm:ss.S", Locale.US)

    private val tick = object : Runnable {
        override fun run() {
            val started = System.currentTimeMillis()
            t += 0.1
            screen.text = if (vazMode) vazScreen() else obdScreen()
            handler.postDelayed(this, max(0L, 100L - (System.currentTimeMillis() - started)))
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
            setPadding(16, 16, 16, 16)
        }
        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        btnObd = Button(this).apply { text = "OBD demo"; setOnClickListener { setMode(false) } }
        btnVaz = Button(this).apply { text = "VAZ KWP demo"; setOnClickListener { setMode(true) } }
        bar.addView(btnObd)
        bar.addView(btnVaz)
        screen = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 12f
            setTextColor(green)
        }
        val scroll = ScrollView(this).apply { addView(screen) }
        root.addView(bar)
        root.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
        setMode(false)
    }

    override fun onResume() {
        super.onResume()
        handler.post(tick)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(tick)
    }

    private fun setMode(vaz: Boolean) {
        vazMode = vaz
        prev = null
        btnObd.alpha = if (vaz) 0.5f else 1f
        btnVaz.alpha = if (vaz) 1f else 0.5f
    }

    // ---------- komekciler ----------
    private fun SpannableStringBuilder.put(s: String, c: Int): SpannableStringBuilder {
        val start = length
        append(s)
        setSpan(ForegroundColorSpan(c), start, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        return this
    }

    private fun SpannableStringBuilder.line(s: String, c: Int = green) = put(s + "\n", c)

    private fun SpannableStringBuilder.row(name: String, value: String, unit: String, c: Int = green) =
        line(String.format(Locale.US, "  %-32s%16s %s", name, value, unit), c)

    private fun f(v: Double, d: Int) = String.format(Locale.US, "%.${d}f", v)
    private fun j(x: Double) = (rnd.nextDouble() - 0.5) * 2 * x
    private fun phase() = max(0.0, sin(t / 2)).pow(2)   // 0 = bos gedis, 1 = tam qaz
    private fun now() = clock.format(Date())

    // ---------- OBD demo ----------
    private fun obdScreen(): CharSequence {
        val s = phase()
        val open = s > 0.85
        temp = min(96.0, temp + 0.01)
        val rpm = (800 + 2200 * s + j(12.0)).toInt()
        val speed = (55 * s).toInt()
        val maf = 2.7 + 38 * s + j(0.1)
        val run = (754 + t).toInt()
        val lh = maf * 3600 / (14.7 * 745)

        val sb = SpannableStringBuilder()
        sb.line("VAZ OBD test  (DEMO: saxta melumat)", cyan)
        sb.line("ECU: Yanvar 7.2 (demo)", cyan)
        sb.line("ECU: Hisse nomresi: 2111-1411020-81 (demo)", cyan)
        sb.line("[PC<->ELM] OK  ELM327 v2.1   [ELM<->Masin] OK  ISO 14230-4 (KWP FAST)")
        sb.line("Desteklenen PID-ler: 01 03 04 05 06 07 0C 0D 0E 0F 10 11 13 14 15 1C 1F 20 21", gray)
        sb.line("Check Engine (MIL): YANIR   Xetalar: P0505", red)
        sb.line("")
        sb.row("Dovr sayi", "$rpm", "dov/deq")
        sb.row("Suret", "$speed", "km/s")
        sb.row("Drossel", "${(4 + 70 * s).toInt()}", "%")
        sb.row("Yuklenme", "${(22 + 60 * s).toInt()}", "%")
        sb.row("Hava serfi", f(maf, 2), "q/san")
        sb.row("Lyambda 1 (katalizatordan evvel)", if (open) "0.86" else f(0.5 + 0.38 * sin(t * 6), 2), "V")
        sb.row("Alovlanma bucagi", f(13 + 18 * s - if (open) 6 else 0, 1), "der")
        sb.row("Lyambda 2 (katalizatordan sonra)", f(0.66 + j(0.02), 2), "V")
        sb.row("Qisamuddetli yanacaq korr.", if (open) "0.0" else f(3 * sin(t * 1.3), 1), "%")
        sb.row("Uzunmuddetli yanacaq korr.", "4.7", "%")
        sb.row("Muherrik temperaturu", "${temp.toInt()}", "C")
        sb.row("Daxil olan hava temp.", "31", "C")
        sb.row("Yanacaq sistemi", if (open) "aciq dovre: yuk" else "qapali dovre: lyambda", "")
        sb.row("Muherrik isleyir", String.format(Locale.US, "%d:%02d", run / 60, run % 60), "deq:san")
        sb.row("MIL yananda gedilen yol", "37", "km")
        sb.row("Serfiyyat (hesablanan)", f(lh, 2), "L/saat", yellow)
        sb.row("Ani serfiyyat (hesablanan)", if (speed > 3) f(lh / speed * 100, 1) else "--", "L/100 km", yellow)
        sb.row("Bort gerginliyi (adapter)", f(14.1 + j(0.05), 1), "V")
        sb.line("  yenilendi: ${now()}", gray)
        return sb
    }

    // ---------- VAZ KWP demo (21 01 bloku) ----------
    private class M(val n: String, val o: Int, val len: Int, val u: String, val fn: (Int) -> String)

    // DIQQET: ofsetler numunedir (vaz-map.csv ile eyni), real ECU ile yoxlanmayib.
    private val map = listOf(
        M("Muherrik temperaturu", 1, 1, "C") { "${it - 40}" },
        M("Drossel", 2, 1, "%") { "$it" },
        M("Dovr sayi", 3, 1, "dov/deq") { "${it * 40}" },
        M("Arzu olunan bos gedis dovru", 4, 1, "dov/deq") { "${it * 10}" },
        M("RXX veziyyeti", 5, 1, "addim") { "$it" },
        M("Alovlanma bucagi", 6, 1, "der") { f(it / 2.0, 1) },
        M("Suret", 7, 1, "km/s") { "$it" },
        M("Bort gerginliyi", 8, 1, "V") { f(it / 10.0, 1) },
        M("Lyambda zondu", 9, 1, "V") { f(it / 200.0, 2) },
        M("Forsunka vurma vaxti", 10, 2, "ms") { f(it / 125.0, 2) },
        M("Hava serfi", 12, 2, "kq/saat") { f(it / 10.0, 1) },
        M("Silindrin hava ile dolmasi", 14, 2, "mq/takt") { f(it / 10.0, 1) },
        M("Saatliq serfiyyat", 16, 2, "L/saat") { f(it / 50.0, 2) },
        M("Detonasiya korreksiyasi", 18, 1, "der") { f(it / 10.0, 1) },
        M("Yanacaq adaptasiyasi", 19, 1, "emsal") { f(it / 128.0, 2) },
        M("Daxil olan hava temp.", 20, 1, "C") { "${it - 40}" },
    )

    private fun put16(b: IntArray, o: Int, v: Double) {
        val x = v.toInt()
        b[o] = x and 255
        b[o + 1] = (x shr 8) and 255
    }

    private fun vazBlock(): IntArray {
        val s = phase()
        val rpm = 800 + 2200 * s + j(12.0)
        val b = IntArray(40)
        b[0] = 0x41
        b[1] = 135
        b[2] = (4 + 70 * s).toInt()
        b[3] = (rpm / 40).toInt()
        b[4] = 80
        b[5] = (32 + 25 * s).toInt()
        b[6] = ((13 + 18 * s) * 2).toInt()
        b[7] = (55 * s).toInt()
        b[8] = 141 + rnd.nextInt(-1, 2)
        b[9] = (100 + 76 * sin(t * 6)).toInt()
        put16(b, 10, (2.7 + 7 * s) * 125)
        put16(b, 12, (9.5 + 150 * s) * 10)
        put16(b, 14, (98 + 320 * s) * 10)
        put16(b, 16, (0.75 + 17.7 * s) * 50)
        b[18] = (15 * max(0.0, s - 0.85) / 0.15).toInt()
        b[19] = 133
        b[20] = 71
        for (i in 21 until 40) b[i] = (0x10 + (i - 21) * 7) % 256
        return b
    }

    private fun vazScreen(): CharSequence {
        val b = vazBlock()
        val sb = SpannableStringBuilder()
        sb.line("VAZ KWP rejimi  (DEMO: saxta melumat)", cyan)
        sb.line("ECU: 2111-1411020-81 (demo)  proqram J7ES-DEMO", cyan)
        sb.line("[PC<->ELM] OK   [ELM<->ECU] OK  KWP2000 fiziki: 81 10 F1, sessiya 10 81")
        sb.line("Xetalar (VAZ): P0505", red)
        sb.line("Blok 21 01: ${b.size} bayt   xerite YOXLANMAYIB (numune)", gray)
        sb.line("")
        for (m in map) {
            val x = if (m.len == 2) b[m.o] + 256 * b[m.o + 1] else b[m.o]
            sb.line(String.format(Locale.US, "  %-30s%10s %-8s [%d]", m.n, m.fn(x), m.u, m.o))
        }
        sb.line("")
        sb.line("  Xam blok (sari = son 1 saniyede deyisib):", gray)
        val nowMs = System.currentTimeMillis()
        val p = prev
        for (r in b.indices step 16) {
            sb.put(String.format(Locale.US, "  %02d: ", r), gray)
            for (i in r until min(r + 16, b.size)) {
                if (p != null && p[i] != b[i]) changedAt[i] = nowMs
                sb.put(String.format(Locale.US, "%02X ", b[i]), if (nowMs - changedAt[i] < 1000) yellow else gray)
            }
            sb.put("\n", gray)
        }
        prev = b
        sb.line("  yenilendi: ${now()}", gray)
        return sb
    }
}
