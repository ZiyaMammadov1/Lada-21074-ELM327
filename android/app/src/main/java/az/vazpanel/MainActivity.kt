package az.vazpanel

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.bluetooth.BluetoothManager
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import java.io.File

class MainActivity : Activity(), TripHost {
    private lateinit var dash: DashView
    private var source: Source? = null
    private val prefs by lazy { getSharedPreferences("vaz", MODE_PRIVATE) }
    private lateinit var store: TripStore
    override lateinit var recorder: TripRecorder
    private var gpsOn = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        store = TripStore(if (publicStorage()) publicDir() else privateDir()) { m ->
            runOnUiThread { dash.notice("Trip faylı yazılmadı: $m", Pal.red) }
        }
        recorder = TripRecorder(store)
        dash = DashView(this, this, onAdapter = { pickDevice() }, onReconnect = { reconnect() }, onClear = {
            toast("Tətbiq yalnız oxuyur: ECU-ya heç nə yazılmır, ona görə xətalar buradan silinmir.")
        })
        dash.screen = prefs.getInt("screen", 0)
        setContentView(dash)
        hideBars()
        recorder.onNotice = { m, good -> dash.notice(m, if (good) Pal.green else Pal.amber) }

        // yarimciq trip varsa evvelce o berpa olunur, sonra adapter qosulur
        openStore { reconnect() }
    }

    // ---------- Trip ----------
    private fun privateDir() = File(filesDir, "trips")
    private fun publicDir() = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS), "VAZPanel/trips")

    override fun publicStorage() = if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
        else checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    /** Siyahini oxuyur, yarimciq trip-i davam etdirir (30 deqiqeden kohnedirse baglayir). */
    private fun openStore(then: () -> Unit = {}) {
        val isDemo = prefs.getString("dev", null) == "demo"
        store.run {
            val all = try { store.list() } catch (_: Exception) { emptyList() }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                val now = System.currentTimeMillis()
                val open = all.filter { !it.done && it.id != recorder.trip?.id }
                val last = open.firstOrNull()
                for (t in open) {
                    if (t === last && recorder.trip == null && t.demo == isDemo && now - t.lastT < 30 * 60_000) {
                        recorder.resume(t, now); trackingOn()
                    } else recorder.close(t, t.lastT.toLong())
                }
                dash.trips.list = all.filter { it.done }
                dash.invalidate()
                then()
            }
        }
    }

    override fun startTrip() {
        if (recorder.trip != null) return
        recorder.start(System.currentTimeMillis(), dash.snap)
        trackingOn()
        val need = mutableListOf<String>()
        if (!recorder.trip!!.demo && !hasGps()) need += listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        if (Build.VERSION.SDK_INT >= 33) need += Manifest.permission.POST_NOTIFICATIONS
        if (need.isNotEmpty()) requestPermissions(need.toTypedArray(), 2)
        dash.notice("Trip başladı", Pal.green)
    }

    override fun stopTrip() {
        AlertDialog.Builder(this).setTitle("Trip bitirilsin?")
            .setPositiveButton("Bitir") { _, _ -> finishTrip(true) }
            .setNegativeButton("Davam et", null).show()
    }

    private fun finishTrip(show: Boolean) {
        val t = recorder.finish(System.currentTimeMillis()) ?: return
        trackingOff()
        dash.trips.list = listOf(t) + dash.trips.list.filter { it.id != t.id }
        if (show) { dash.screen = 3; dash.trips.open(t) }
        dash.notice(if (t.score > 0) "Trip saxlanıldı · sürüş xalı ${t.score}/10" else "Trip saxlanıldı · xal üçün yol çox qısadır", Pal.green)
        // icazesiz trip-ler tetbiqle birlikde silinir, ona gore bir defe ozumuz soruşuruq
        if (show && !publicStorage() && !prefs.getBoolean("askedStorage", false)) {
            prefs.edit().putBoolean("askedStorage", true).apply()
            askStorage()
        }
    }

    override fun loadTrip(id: String, done: (TripLog) -> Unit) = store.run {
        val l = store.load(id)
        runOnUiThread { done(l) }
    }

    override fun deleteTrip(t: Trip) {
        AlertDialog.Builder(this).setTitle("Trip silinsin?").setMessage("${t.name}\n\nBunu geri qaytarmaq olmur.")
            .setPositiveButton("Sil") { _, _ ->
                store.run { store.delete(t.id) }
                dash.trips.list = dash.trips.list.filter { it.id != t.id }
                dash.trips.close(); dash.invalidate()
            }
            .setNegativeButton("Saxla", null).show()
    }

    override fun askStorage() {
        AlertDialog.Builder(this).setTitle("Trip-lər harada saxlanılsın?")
            .setMessage("İcazə versəniz, trip-lər telefonun Documents/VAZPanel/trips qovluğunda saxlanılır. " +
                "Tətbiq silinəndə və ya yenisi quraşdırılanda orada qalır və yenidən görünür.\n\n" +
                "Android bunun üçün \"bütün fayllara giriş\" icazəsi tələb edir. Tətbiq yalnız öz qovluğundan istifadə edir. " +
                "İcazəsiz trip-lər tətbiqin daxilində qalır və onunla birlikdə silinir.")
            .setPositiveButton("İcazə ver") { _, _ ->
                if (Build.VERSION.SDK_INT >= 30) {
                    try {
                        startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName")))
                    } catch (_: Exception) { startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
                } else requestPermissions(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), 3)
            }
            .setNegativeButton("Sonra", null).show()
    }

    /** Fayl icazesi yeni verilibse, daxili trip-ler umumi qovluga kocurulur. */
    private fun syncStorage() {
        val want = if (publicStorage()) publicDir() else privateDir()
        if (store.dir == want) return
        store.run {
            store.dir = want
            if (want != privateDir()) store.moveFrom(privateDir())
        }
        openStore()
    }

    override fun onResume() {
        super.onResume()
        syncStorage()
    }

    @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
    override fun onBackPressed() {
        when {
            dash.screen == 3 && dash.trips.detail != null -> { dash.trips.close(); dash.invalidate() }
            recorder.trip != null -> moveTaskToBack(true)   // trip yazilir: tetbiq baglanmir
            else -> super.onBackPressed()
        }
    }

    // ---------- GPS ----------
    private fun hasGps() = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    override fun gpsReady() = hasGps()

    private val gps = object : LocationListener {
        override fun onLocationChanged(l: Location) {
            if (recorder.trip?.demo == true) return
            recorder.onFix(Fix(System.currentTimeMillis(), l.latitude, l.longitude, l.speed, if (l.hasBearing()) l.bearing else null,
                if (l.hasAccuracy()) l.accuracy else 99f), System.currentTimeMillis())
        }
        // kohne Android versiyalarinda bu metodlar mecburidir
        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {}
        @Deprecated("API 29") override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
    }

    @SuppressLint("MissingPermission")
    private fun trackingOn() {
        TripService.start(this, hasGps(), Build.VERSION.SDK_INT >= 31 && hasBtPerm())
        if (gpsOn || recorder.trip?.demo != false || !hasGps()) return
        val lm = getSystemService(LocationManager::class.java) ?: return
        try {
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, gps)
            gpsOn = true
            if (!lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) toast("Telefonun GPS-i söndürülüb: marşrut yazılmayacaq.")
        } catch (e: IllegalArgumentException) { toast("Bu telefonda GPS yoxdur: marşrut yazılmayacaq.") }
    }

    private fun trackingOff() {
        if (gpsOn) getSystemService(LocationManager::class.java)?.removeUpdates(gps)
        gpsOn = false
        TripService.stop(this)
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
        if (gpsOn) getSystemService(LocationManager::class.java)?.removeUpdates(gps)
        TripService.stop(this)
        super.onDestroy()
    }

    private fun render(s: Snap) {
        val now = System.currentTimeMillis()
        s.fix?.let { recorder.onFix(it, now) }
        recorder.onSnap(s, now)
        dash.update(s)
    }

    // ---------- Bluetooth ----------
    private fun hasBtPerm() = Build.VERSION.SDK_INT < 31 ||
        checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        val ok = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
        when (requestCode) {
            1 -> if (ok) pickDevice()
            2 -> {
                if (recorder.trip != null) trackingOn()
                if (recorder.trip?.demo == false && !hasGps()) toast("GPS icazəsi yoxdur: trip marşrutsuz yazılır.")
            }
            3 -> syncStorage()
        }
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
        // demo ile real melumat bir trip-de qarismir
        if (recorder.trip != null && recorder.trip?.demo != (src is DemoSource)) finishTrip(false)
        source?.stopSource()
        source = src
        src.start()
    }

    private fun toast(m: String) = Toast.makeText(this, m, Toast.LENGTH_LONG).show()

}
