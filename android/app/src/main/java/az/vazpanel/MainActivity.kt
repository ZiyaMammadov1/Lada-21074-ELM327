package az.vazpanel

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.bluetooth.BluetoothManager
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.widget.Toast

class MainActivity : Activity() {
    private lateinit var dash: DashView
    private var source: Source? = null
    private val prefs by lazy { getSharedPreferences("vaz", MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        dash = DashView(this, onAdapter = { pickDevice() }, onReconnect = { reconnect() }, onClear = {
            toast("Tətbiq yalnız oxuyur: ECU-ya heç nə yazılmır, ona görə xətalar buradan silinmir.")
        })
        dash.screen = prefs.getInt("screen", 0)
        setContentView(dash)
        hideBars()

        reconnect()
    }

    // Secilmis adapterle (ve ya demo ile) qosulmani sifirdan baslatir.
    private fun reconnect() {
        when (val saved = prefs.getString("dev", null)) {
            null -> pickDevice()
            "demo" -> start(DemoSource(::render))
            else -> if (hasBtPerm()) startDevice(saved) else pickDevice()
        }
    }

    @Suppress("DEPRECATION")
    private fun hideBars() {
        window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_FULLSCREEN
            or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideBars()
    }

    override fun onPause() {
        prefs.edit().putInt("screen", dash.screen).apply()
        super.onPause()
    }

    override fun onDestroy() {
        source?.stopSource()
        super.onDestroy()
    }

    private fun render(s: Snap) = dash.update(s)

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

}
