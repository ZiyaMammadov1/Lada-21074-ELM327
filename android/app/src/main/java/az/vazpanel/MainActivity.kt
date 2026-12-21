package az.vazpanel

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.bluetooth.BluetoothManager
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.Locale

class MainActivity : Activity() {
    private val bg = Color.rgb(14, 16, 19)
    private val cardBg = Color.rgb(27, 31, 37)
    private val ink = Color.rgb(238, 241, 243)
    private val muted = Color.rgb(152, 162, 171)
    private val ok = Color.rgb(95, 227, 154)
    private val warn = Color.rgb(255, 210, 74)
    private val bad = Color.rgb(255, 123, 139)

    private class CardDef(val key: String, val label: String, val unit: String)

    private val defs = listOf(
        CardDef("0C", "Dövr sayı", "dövr/dəq"),
        CardDef("05", "Mühərrik temperaturu", "°C"),
        CardDef("0D", "Sürət", "km/s"),
        CardDef("volt", "Bort gərginliyi", "V"),
        CardDef("lh", "Sərfiyyat", "L/saat"),
        CardDef("l100", "Ani sərfiyyat", "L/100 km"),
        CardDef("11", "Drossel", "%"),
        CardDef("04", "Yüklənmə", "%"),
        CardDef("10", "Hava sərfi", "q/san"),
        CardDef("0E", "Alovlanma bucağı", "°"),
        CardDef("14", "Lyambda 1", "V"),
        CardDef("15", "Lyambda 2", "V"),
        CardDef("06", "Qısamüddətli korr.", "%"),
        CardDef("07", "Uzunmüddətli korr.", "%"),
        CardDef("0F", "Daxil olan hava", "°C"),
        CardDef("1F", "İşləmə vaxtı", "dəq:san"),
    )

    private val cards = mutableListOf<View>()
    private val valueViews = HashMap<String, TextView>()
    private lateinit var grid: GridLayout
    private lateinit var pillPhone: TextView
    private lateinit var pillEcu: TextView
    private lateinit var deviceText: TextView
    private lateinit var banner: TextView
    private lateinit var milText: TextView
    private lateinit var ecuText: TextView
    private lateinit var logText: TextView
    private var source: Source? = null
    private val prefs by lazy { getSharedPreferences("vaz", MODE_PRIVATE) }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun round(color: Int, r: Int = 14) = GradientDrawable().apply { setColor(color); cornerRadius = dp(r).toFloat() }
    private fun label(size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        textSize = size; setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }
    private fun f(x: Double, d: Int) = String.format(Locale.US, "%.${d}f", x)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.statusBarColor = bg

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(24))
        }

        // baslik + cihaz secimi
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(label(24f, ink, true).apply { text = "VAZ Panel" }, LinearLayout.LayoutParams(0, -2, 1f))
        head.addView(Button(this).apply { text = "Adapter"; setOnClickListener { pickDevice() } })
        col.addView(head)

        // qosulma statuslari
        val pills = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        pillPhone = label(14f, ink, true).apply { setPadding(dp(12), dp(8), dp(12), dp(8)) }
        pillEcu = label(14f, ink, true).apply { setPadding(dp(12), dp(8), dp(12), dp(8)) }
        pills.addView(pillPhone, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(6) })
        pills.addView(pillEcu, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(6) })
        col.addView(pills, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        deviceText = label(13f, muted).apply { setPadding(dp(2), dp(6), 0, dp(4)) }
        col.addView(deviceText)
        banner = label(14f, Color.rgb(60, 45, 5), true).apply {
            text = "DEMO rejimi: məlumat saxtadır"; background = round(warn, 10)
            setPadding(dp(12), dp(6), dp(12), dp(6)); visibility = View.GONE
        }
        col.addView(banner, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })

        // deyer kartlari
        grid = GridLayout(this)
        for (d in defs) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = round(cardBg)
                setPadding(dp(14), dp(12), dp(14), dp(12))
            }
            card.addView(label(13f, muted).apply { text = d.label })
            val v = label(32f, ink, true).apply { text = "--" }
            card.addView(v)
            card.addView(label(12f, muted).apply { text = d.unit })
            valueViews[d.key] = v
            cards += card
        }
        layoutGrid(resources.configuration.orientation)
        col.addView(grid)

        // Check Engine, ECU, jurnal
        milText = label(16f, ink, true).apply { background = round(cardBg); setPadding(dp(14), dp(12), dp(14), dp(12)) }
        col.addView(milText, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(5), dp(10), dp(5), 0) })
        ecuText = label(14f, ink).apply { background = round(cardBg); setPadding(dp(14), dp(12), dp(14), dp(12)) }
        col.addView(ecuText, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(5), dp(10), dp(5), 0) })
        col.addView(label(13f, muted).apply { text = "Jurnal"; setPadding(dp(6), dp(14), 0, dp(4)) })
        logText = label(12f, muted).apply { typeface = Typeface.MONOSPACE; setPadding(dp(6), 0, dp(6), 0) }
        col.addView(logText)

        setContentView(ScrollView(this).apply { setBackgroundColor(bg); addView(col) })
        render(Snap())

        when (val saved = prefs.getString("dev", null)) {
            null -> pickDevice()
            "demo" -> start(DemoSource(::render))
            else -> if (hasBtPerm()) startDevice(saved) else pickDevice()
        }
    }

    private fun layoutGrid(orientation: Int) {
        grid.removeAllViews()
        grid.columnCount = if (orientation == Configuration.ORIENTATION_LANDSCAPE) 4 else 2
        for (c in cards) {
            val lp = GridLayout.LayoutParams(GridLayout.spec(GridLayout.UNDEFINED), GridLayout.spec(GridLayout.UNDEFINED, 1f))
            lp.width = 0
            lp.setMargins(dp(5), dp(5), dp(5), dp(5))
            grid.addView(c, lp)
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        layoutGrid(newConfig.orientation)
    }

    override fun onDestroy() {
        source?.stopSource()
        super.onDestroy()
    }

    // ---------- Bluetooth ----------
    private fun hasBtPerm() = Build.VERSION.SDK_INT < 31 ||
        checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) pickDevice()
    }

    @SuppressLint("MissingPermission")
    private fun pickDevice() {
        if (!hasBtPerm()) { requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), 1); return }
        val adapter = getSystemService(BluetoothManager::class.java)?.adapter
        val devs = if (adapter != null && adapter.isEnabled) adapter.bondedDevices.toList() else emptyList()
        if (adapter == null || !adapter.isEnabled) toast("Bluetooth söndürülüb. Onu açın və yenidən 'Adapter' düyməsini basın.")
        else if (devs.isEmpty()) toast("Cütləşdirilmiş cihaz yoxdur. Telefonun Bluetooth ayarlarında OBDII adapterini cütləşdirin (PIN 1234).")
        val names = devs.map { "${it.name ?: "Adsız"}  (${it.address})" } + "Demo rejimi (saxta məlumat)"
        AlertDialog.Builder(this)
            .setTitle("OBD adapterini seçin")
            .setItems(names.toTypedArray()) { _, i ->
                if (i == devs.size) {
                    prefs.edit().putString("dev", "demo").apply()
                    start(DemoSource(::render))
                } else {
                    prefs.edit().putString("dev", devs[i].address).apply()
                    startDevice(devs[i].address)
                }
            }
            .show()
    }

    @SuppressLint("MissingPermission")
    private fun startDevice(address: String) {
        val adapter = getSystemService(BluetoothManager::class.java)?.adapter
        if (adapter == null || !adapter.isEnabled) { toast("Bluetooth söndürülüb"); return }
        start(ElmSource(adapter.getRemoteDevice(address), ::render))
    }

    private fun start(src: Source) {
        source?.stopSource()
        source = src
        src.start()
    }

    private fun toast(m: String) = Toast.makeText(this, m, Toast.LENGTH_LONG).show()

    // ---------- ekran ----------
    private fun pill(v: TextView, name: String, l: Link) {
        v.text = name + "\n" + when (l) { Link.OK -> "qoşulub"; Link.TRYING -> "qoşulur…"; Link.NO -> "yoxdur" }
        v.background = round(when (l) { Link.OK -> Color.rgb(24, 77, 51); Link.TRYING -> Color.rgb(84, 66, 14); Link.NO -> Color.rgb(84, 28, 36) }, 12)
    }

    private fun set(key: String, text: String?, color: Int = ink) {
        val v = valueViews[key] ?: return
        v.text = text ?: "--"
        v.setTextColor(if (text == null) muted else color)
    }

    private fun render(s: Snap) {
        banner.visibility = if (s.demo) View.VISIBLE else View.GONE
        pill(pillPhone, "Telefon ↔ ELM327", s.phone)
        pill(pillEcu, "ELM327 ↔ ECU", s.ecu)
        deviceText.text = listOf(s.device, s.elm, s.proto).filter { it.isNotBlank() }.joinToString("  ·  ")

        val v = s.values
        val rpm = v["0C"]
        for (p in PIDS) set(p.id, v[p.id]?.let { f(it, p.dp) })

        v["05"]?.let { set("05", f(it, 0), if (it > 105) bad else if (it > 100) warn else ok) }
        v["1F"]?.let { val sec = it.toInt(); set("1F", String.format(Locale.US, "%d:%02d", sec / 60, sec % 60)) }

        val volt = s.volt?.let { Regex("[0-9]+\\.?[0-9]*").find(it)?.value?.toDoubleOrNull() }
        set("volt", volt?.let { f(it, 1) }, when {
            volt == null -> ink
            volt < 12.0 -> bad
            rpm != null && rpm > 400 && (volt < 13.2 || volt > 14.8) -> warn
            else -> ok
        })

        val lh = v["10"]?.let { it * 3600 / (14.7 * 745) }
        val speed = v["0D"]
        set("lh", lh?.let { f(it, 2) })
        set("l100", if (lh != null && speed != null && speed > 3) f(lh / speed * 100, 1) else null)

        val mil = when (s.mil) { true -> "Check Engine: YANIR"; false -> "Check Engine: sönük"; null -> "Check Engine: --" }
        val dtc = if (s.dtcs.isEmpty()) "Xəta kodu yoxdur" else "Xəta kodları: " + s.dtcs.joinToString(", ")
        milText.text = listOfNotNull(mil, dtc, s.fuelSys?.let { "Yanacaq sistemi: $it" }).joinToString("\n")
        milText.setTextColor(when (s.mil) { true -> bad; false -> ok; null -> muted })

        ecuText.text = (s.ecuId.map { "ECU: $it" } +
            "Dəstəklənən PID-lər: ${s.supported.ifBlank { "--" }}" +
            "Yenilənmə dövrü: ${s.cycleMs} ms").joinToString("\n")
        logText.text = s.log.joinToString("\n")
    }
}
