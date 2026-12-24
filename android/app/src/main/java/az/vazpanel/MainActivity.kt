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
import android.widget.EditText
import android.widget.LinearLayout
import android.text.InputType
import java.util.Locale
import java.io.File

class MainActivity : Activity(), TripHost {
    private lateinit var dash: DashView
    private var source: Source? = null
    private val prefs by lazy { getSharedPreferences("vaz", MODE_PRIVATE) }
    private lateinit var store: TripStore
    override lateinit var recorder: TripRecorder
    private var gpsOn = false
    private val volts = VoltMonitor()
    private var rawVolt: Double? = null
    private var engineRan = false
    private var demoMode = false
    override var book = ServiceBook()
    private var bookReady = false
    private val kmCounter = KmCounter()
    private var savedKm = 0.0
    private var parked: Park? = null
    private val engine = EngineStart()
    private val fan = FanMonitor()
    private val routeCache = HashMap<String, RouteTrip?>()
    private lateinit var tiles: TileLoader

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        store = TripStore(if (publicStorage()) publicDir() else privateDir()) { m ->
            runOnUiThread { dash.notice("Trip faylı yazılmadı: $m", Pal.red) }
        }
        recorder = TripRecorder(store)
        tiles = TileLoader(File(cacheDir, "map")) { dash.invalidate() }
        dash = DashView(this, this, onAdapter = { pickDevice() }, onReconnect = { wantObd(); reconnect() }, onClear = {
            toast("Tətbiq yalnız oxuyur: ECU-ya heç nə yazılmır, ona görə xətalar buradan silinmir.")
        }, onStopObd = { stopObd() })
        recorder.voltOff = prefs.getFloat("vOff", 0f).toDouble()
        recorder.fanC = fanTemp()
        recorder.engine = engine
        dash.health = healthInfo(dash.health.history)
        dash.screen = prefs.getInt("screen", 0).let { if (it == 8) 8 else it.coerceIn(0, 3) }
        setContentView(dash)
        hideBars()
        recorder.onNotice = { m, good -> dash.notice(m, if (good) Pal.green else Pal.amber) }

        // yarimciq trip varsa evvelce o berpa olunur, sonra adapter qosulur
        if (!obdWanted()) dash.setObdOff(true)
        openStore { askStartPermissions() }
    }

    /** Adapter yalniz istifadeci isteyende qosulur. */
    private fun obdWanted() = prefs.getBoolean("obd", false)

    private fun wantObd() {
        prefs.edit().putBoolean("obd", true).apply()
        if (dash.obdOff) dash.setObdOff(false)
    }

    private fun stopObd() {
        prefs.edit().putBoolean("obd", false).apply()
        source?.stopSource(); source = null
        recorder.onSnap(Snap(demo = recorder.trip?.demo == true), System.currentTimeMillis())
        dash.setObdOff(true)
        dash.notice("OBD dayandırıldı · yenidən qoşmaq üçün Adapter düyməsi", Pal.amber)
    }

    /** Ilk acilisda lazim olan butun icazeler bir yerde istenilir. */
    private fun askStartPermissions() {
        val need = ArrayList<String>()
        if (!hasGps()) need += listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        if (!hasBtPerm()) need += Manifest.permission.BLUETOOTH_CONNECT
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            need += Manifest.permission.POST_NOTIFICATIONS
        if (Build.VERSION.SDK_INT < 30 && !publicStorage()) need += Manifest.permission.WRITE_EXTERNAL_STORAGE
        if (need.isEmpty()) afterPermissions() else requestPermissions(need.toTypedArray(), 4)
    }

    private fun afterPermissions() {
        gpsOn()
        syncStorage()
        if (Build.VERSION.SDK_INT >= 30 && !publicStorage() && !prefs.getBoolean("askedStorage", false)) {
            prefs.edit().putBoolean("askedStorage", true).apply()
            askStorage()
        }
        if (obdWanted()) reconnect()
    }

    override fun tile(z: Int, x: Int, y: Int) = tiles.get(z, x, y)

    override fun pauseTrip() {
        recorder.pause(System.currentTimeMillis())
        dash.notice("Fasilə · davam etmək üçün Trip səhifəsinə toxunun", Pal.amber)
        dash.invalidate()
    }

    override fun resumeTrip() {
        recorder.unpause(System.currentTimeMillis())
        trackingOn()
        dash.notice("Trip davam edir", Pal.green)
        dash.invalidate()
    }

    override fun renameTrip(t: Trip) {
        val input = EditText(this).apply { hint = "Boş saxlasanız, avtomatik ad qayıdacaq"; setText(if (t.custom) t.name else "") }
        AlertDialog.Builder(this).setTitle("Trip-in adı").setView(input)
            .setPositiveButton("Yadda saxla") { _, _ ->
                val n = input.text.toString().trim()
                t.custom = n.isNotEmpty()
                t.name = if (t.custom) n else tripName(t)
                store.summary(t)
                dash.invalidate()
            }
            .setNegativeButton("Ləğv et", null).show()
    }

    // ---------- Termostat ve ventilyator ----------
    private fun fanTemp() = prefs.getInt("fanC", FAN_DEFAULT.toInt()).toDouble()

    override fun editFanTemp() {
        val input = numberInput("Ventilyator neçə °C-də işə düşür", fanTemp().toInt())
        AlertDialog.Builder(this).setTitle("Ventilyator temperaturu")
            .setMessage("Xəbərdarlıq bundan 5°C yuxarı 1 dəqiqə qalanda verilir.")
            .setView(input)
            .setPositiveButton("Yadda saxla") { _, _ ->
                val v = input.text.toString().toIntOrNull()
                if (v == null || v !in 85..105) { toast("85–105 arası rəqəm yazın."); return@setPositiveButton }
                prefs.edit().putInt("fanC", v).apply()
                recorder.fanC = v.toDouble()
                dash.health = healthInfo(dash.health.history)
                dash.invalidate()
            }
            .setNegativeButton("Ləğv et", null).show()
    }

    // ---------- Masinin yeri ----------
    private fun remember(p: Park?) {
        // kohne yarimciq trip daha yeni yeri evez etmir
        if (p == null || p.at < (parked?.at ?: 0L)) return
        parked = p
        store.savePark(p)
    }

    /** Trip silinende ve ya birlesdirilende yer qalan trip-lerden yeniden hesablanir. */
    private fun syncPark(trips: List<Trip>) {
        val p = Park.latest(trips, parked)
        parked = p
        if (p == null) store.clearPark() else store.savePark(p)
    }

    override fun park() = parked?.takeIf { !it.cleared }

    @SuppressLint("MissingPermission")
    override fun parkWhere(): String? {
        val p = parked ?: return null
        if (!hasGps()) return null
        val lm = getSystemService(LocationManager::class.java) ?: return null
        val here = lm.getProviders(true).mapNotNull { lm.getLastKnownLocation(it) }.maxByOrNull { it.time } ?: return null
        // cox kohne yer yaniltmasin
        return if (System.currentTimeMillis() - here.time > 10 * 60_000) null else p.from(here.latitude, here.longitude)
    }

    override fun openPark() {
        val p = parked ?: return
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:${p.lat},${p.lon}?q=${p.lat},${p.lon}(${Uri.encode("Maşın")})")))
        } catch (_: Exception) {
            try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(p.link))) }
            catch (_: Exception) { toast("Xəritə tətbiqi tapılmadı.") }
        }
    }

    override fun sharePark() {
        val p = parked ?: return
        val text = "Maşınım burada: ${p.link}" + if (p.note.isEmpty()) "" else "\n${p.note}"
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), "Yeri göndər"))
    }

    override fun editParkNote() {
        val p = parked ?: return
        val input = EditText(this).apply { hint = "məs. B2 mərtəbə, 14-cü yer"; setText(p.note) }
        AlertDialog.Builder(this).setTitle("Qeyd").setView(input)
            .setPositiveButton("Yadda saxla") { _, _ -> remember(p.withNote(input.text.toString().trim())); dash.invalidate() }
            .setNegativeButton("Ləğv et", null).show()
    }

    // ---------- Marsrutlar ----------
    override fun loadRoutes() {
        val demo = prefs.getString("dev", null) == "demo"
        store.run {
            val list = store.list().filter { it.done && it.demo == demo }
                .mapNotNull { t -> routeCache.getOrPut(t.id) { routeTrip(t, store.load(t.id)) } }
            val rb = RouteBook(list, store.loadNames())
            runOnUiThread { dash.section.book = rb; dash.invalidate() }
        }
    }

    override fun rename(fields: List<Triple<String, String, String>>) {
        val inputs = fields.map { f -> EditText(this).apply { hint = f.first; setText(f.third) } }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (20 * resources.displayMetrics.density).toInt()
            setPadding(pad, 0, pad, 0)
            for (i in inputs) addView(i)
        }
        AlertDialog.Builder(this).setTitle("Ad ver").setView(box)
            .setPositiveButton("Yadda saxla") { _, _ ->
                store.saveName(fields.indices.associate { fields[it].second to inputs[it].text.toString().trim() })
                loadRoutes()
            }
            .setNegativeButton("Ləğv et", null).show()
    }

    // ---------- Yerler ve yollar ----------
    private fun saveNames(changes: Map<String, String>) {
        store.saveName(changes)
        loadRoutes()
    }

    @SuppressLint("MissingPermission")
    override fun lastPoint(): Pt? {
        lastPlace?.let { return it }
        if (!hasGps()) return null
        val lm = getSystemService(LocationManager::class.java) ?: return null
        val l = lm.getProviders(true).mapNotNull { lm.getLastKnownLocation(it) }.maxByOrNull { it.time } ?: return null
        return Pt(l.latitude, l.longitude)
    }

    override fun addPlace(at: Pt) = rename(listOf(Triple("Yerin adı (məsələn: Ev, İş)", placeKey(at), "")))

    override fun movePlace(key: String, name: String, to: Pt) = saveNames(mapOf(key to "", placeKey(to) to name))

    private fun deletePlace(key: String, name: String) {
        AlertDialog.Builder(this).setTitle("Yer silinsin?")
            .setMessage("$name\n\nTrip-lər silinmir. Bu nöqtədə gediş varsa, yer adsız görünəcək.")
            .setPositiveButton("Sil") { _, _ -> saveNames(mapOf(key to "")) }
            .setNegativeButton("Saxla", null).show()
    }

    private fun menu(title: String, items: List<Pair<String, () -> Unit>>) {
        AlertDialog.Builder(this).setTitle(title)
            .setItems(items.map { it.first }.toTypedArray()) { _, i -> items[i].second(); dash.invalidate() }
            .setNegativeButton("Bağla", null).show()
    }

    override fun tripMenu(t: Trip, previous: Trip?) = menu(t.label, listOfNotNull(
        "Adını dəyiş" to { renameTrip(t) },
        previous?.let { p -> "Əvvəlki trip ilə birləşdir" to { joinTrips(p, t) } },
        "Sil" to { deleteTrip(t) },
    ))

    override fun placeMenu(key: String, name: String, move: () -> Unit) = menu(name, listOf(
        "Yerini xəritədə dəyiş" to move,
        "Sil" to { deletePlace(key, name) },
    ))

    override fun roadMenu(road: Variant, others: List<Variant>) = menu(road.name, listOfNotNull(
        if (others.isEmpty()) null else "Başqa yolla birləşdir" to { mergeRoad(road, others) },
        if (road.parts.isEmpty()) null else "Birləşdirilənləri ayır" to { saveNames(road.parts.associate { RouteBook.mergeKey(it) to "" }) },
        (if (road.hidden) "Yenidən göstər" else "Gizlət") to { saveNames(mapOf(RouteBook.hideKey(road.key) to if (road.hidden) "" else "1")) },
    ))

    private fun mergeRoad(road: Variant, others: List<Variant>) {
        menu("\"${road.name}\" hansı yola qoşulsun?", others.map { o -> "${o.name} · ${o.trips.size} gediş" to { saveNames(mapOf(RouteBook.mergeKey(road.key) to o.key)) } })
    }

    override fun parkMenu(pick: () -> Unit) = menu("Maşının yeri", listOf(
        "Qeyd yaz (mərtəbə, yer)" to { editParkNote() },
        "Yerini xəritədə dəyiş" to pick,
        "İndi burada saxladım" to { parkHere() },
        "Sil" to { deletePark() },
    ))

    // ---------- Masinin yeri (istifadeci emeliyyatlari) ----------
    private fun replacePark(p: Park) {
        parked = p
        store.savePark(p)
        dash.invalidate()
    }

    override fun setPark(at: Pt) {
        val old = park()
        replacePark(Park(at.lat, at.lon, old?.at ?: System.currentTimeMillis(), false, old?.note ?: "", manual = true))
    }

    override fun parkHere() {
        val at = if (System.currentTimeMillis() - gpsSeenAt > 2 * 60_000) freshPoint() else lastPlace
        if (at == null) { toast("GPS siqnalı yoxdur. Xəritədən seçin."); return }
        replacePark(Park(at.lat, at.lon, System.currentTimeMillis(), false, manual = true))
    }

    /** Izleme sonulu olanda sistemin son 2 deqiqede aldigi deqiq yer. */
    @SuppressLint("MissingPermission")
    private fun freshPoint(): Pt? {
        if (!hasGps()) return null
        val lm = getSystemService(LocationManager::class.java) ?: return null
        val l = lm.getProviders(true).mapNotNull { lm.getLastKnownLocation(it) }
            .filter { System.currentTimeMillis() - it.time < 2 * 60_000 && it.accuracy <= 50f }.maxByOrNull { it.time } ?: return null
        return Pt(l.latitude, l.longitude)
    }

    private fun deletePark() {
        AlertDialog.Builder(this).setTitle("Maşının yeri silinsin?")
            .setPositiveButton("Sil") { _, _ -> replacePark(Park(0.0, 0.0, System.currentTimeMillis(), false, manual = true, cleared = true)) }
            .setNegativeButton("Saxla", null).show()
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
            val loaded = store.loadBook()
            val savedPark = store.loadPark()
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                val now = System.currentTimeMillis()
                val open = all.filter { !it.done && it.id != recorder.trip?.id }
                val last = open.firstOrNull()
                for (t in open) {
                    if (t === last && recorder.trip == null && t.demo == isDemo &&
                        (now - t.lastT < 30 * 60_000 || (t.paused && now - t.pauseAt < 24 * 3_600_000))) {
                        recorder.resume(t, now); trackingOn()
                    } else {
                        recorder.close(t, t.lastT.toLong())
                        remember(Park.of(t))
                    }
                }
                dash.trips.list = all.filter { it.done }
                // yuklenene qeder sayilan yol itmesin
                if (!bookReady) loaded.counted += book.counted
                book = loaded; bookReady = true; savedKm = book.counted
                parked = savedPark
                syncPark(all)
                serviceNotice()
                loadHealth()
                dash.invalidate()
                then()
            }
        }
    }

    override fun startTrip() {
        if (recorder.trip != null) return
        AlertDialog.Builder(this).setTitle("Necə gedirsiniz?")
            .setItems(arrayOf("Öz maşınım", "Taksi (yalnız marşrut yazılır)")) { _, i -> beginTrip(i == 1) }
            .show()
    }

    private var lastPlace: Pt? = null
    private var gpsSeenAt = 0L

    private fun beginTrip(taxi: Boolean) {
        if (recorder.trip != null) return
        // yolda dayanib "Bitir" basilibsa: yaxin yerde ve yaxin vaxtda yeni trip evvelkinin davami ola biler
        val now = System.currentTimeMillis()
        val here = lastPlace
        val demo = dash.snap.demo && !taxi
        val prev = dash.trips.list.filter { it.done && it.taxi == taxi && it.demo == demo && now - it.end < 2 * 3_600_000 && it.lat1 != 0.0 }
            .maxByOrNull { it.start }
        if (prev == null || here == null || distKm(here.lat, here.lon, prev.lat1, prev.lon1) > 0.3) { newTrip(taxi); return }
        AlertDialog.Builder(this).setTitle("Əvvəlki trip davam etsin?")
            .setMessage("${prev.label}\n\nBu yerdə ${durLabel(now - prev.end)} əvvəl bitib. Davam etsəniz, bir trip olacaq və aradakı vaxt fasilə sayılacaq.")
            .setPositiveButton("Davam etsin") { _, _ ->
                if (recorder.trip == null) {
                    routeCache.remove(prev.id); dash.section.forget()
                    recorder.reopen(prev, dash.snap, System.currentTimeMillis())
                    dash.trips.list = dash.trips.list.filter { it.id != prev.id }
                    tripStarted("Əvvəlki trip davam edir")
                }
            }
            .setNegativeButton("Yeni trip") { _, _ -> newTrip(taxi) }.show()
    }

    override fun joinTrips(first: Trip, second: Trip) {
        AlertDialog.Builder(this).setTitle("İki trip birləşdirilsin?")
            .setMessage("${first.label}\n+\n${second.label}\n\nAradakı vaxt fasilə sayılacaq. Bunu geri qaytarmaq olmur.")
            .setPositiveButton("Birləşdir") { _, _ ->
                val demo = second.demo
                store.run {
                    store.merge(first, second)
                    val all = store.list()
                    val list = all.filter { it.done && it.demo == demo }
                    runOnUiThread {
                        syncPark(all)
                        routeCache.remove(first.id); routeCache.remove(second.id); dash.section.forget()
                        dash.trips.list = list
                        list.firstOrNull { it.id == first.id }?.let { dash.trips.open(it) }
                        loadHealth(); dash.invalidate()
                    }
                }
            }
            .setNegativeButton("Ləğv et", null).show()
    }

    private fun newTrip(taxi: Boolean) {
        if (recorder.trip != null) return
        if (taxi) recorder.startTaxi(System.currentTimeMillis()) else recorder.start(System.currentTimeMillis(), dash.snap)
        tripStarted(if (taxi) "Taksi gedişi başladı" else "Trip başladı")
    }

    private fun tripStarted(message: String) {
        trackingOn()
        val need = mutableListOf<String>()
        if (!recorder.trip!!.demo && !hasGps()) need += listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        if (Build.VERSION.SDK_INT >= 33) need += Manifest.permission.POST_NOTIFICATIONS
        if (need.isNotEmpty()) requestPermissions(need.toTypedArray(), 2)
        dash.notice(message, Pal.green)
    }

    override fun stopTrip() {
        AlertDialog.Builder(this).setTitle("Trip bitirilsin?")
            .setPositiveButton("Bitir") { _, _ -> finishTrip(true) }
            .setNegativeButton("Ləğv et", null).show()
    }

    private fun finishTrip(show: Boolean, at: Long = System.currentTimeMillis()) {
        val t = recorder.finish(at) ?: return
        countKm(kmCounter.gps(recorder.blindKm))
        saveBook()
        remember(Park.of(t))
        trackingOff()
        dash.trips.list = listOf(t) + dash.trips.list.filter { it.id != t.id }
        loadHealth()
        if (show) { dash.screen = 3; dash.trips.open(t) }
        dash.notice(if (t.taxi) "Taksi gedişi marşrutlara yazıldı" else if (t.score > 0) "Trip saxlanıldı · sürüş xalı ${t.score}/10" else "Trip saxlanıldı · xal üçün yol çox qısadır", Pal.green)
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

    private fun deleteTrip(t: Trip) {
        AlertDialog.Builder(this).setTitle("Trip silinsin?").setMessage("${t.label}\n\nBunu geri qaytarmaq olmur.")
            .setPositiveButton("Sil") { _, _ ->
                store.run {
                    store.delete(t.id)
                    val left = store.list()
                    runOnUiThread { routeCache.remove(t.id); syncPark(left); loadRoutes(); dash.invalidate() }
                }
                loadHealth()
                dash.trips.list = dash.trips.list.filter { it.id != t.id }
                dash.section.forget(); dash.invalidate()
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
        saveBook()
        bookReady = false
        book = ServiceBook()
        store.run {
            store.dir = want
            if (want != privateDir()) store.moveFrom(privateDir())
        }
        openStore()
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        gpsOn()
        syncStorage()
    }

    @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
    override fun onBackPressed() {
        when {
            dash.screen >= 4 -> { dash.screen = if (dash.screen == 6) 1 else 0; dash.invalidate() }
            dash.screen == 3 && dash.section.back() -> {}
            recorder.trip != null -> moveTaskToBack(true)   // trip yazilir: tetbiq baglanmir
            else -> super.onBackPressed()
        }
    }

    // ---------- GPS ----------
    private fun hasGps() = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    override fun gpsReady() = hasGps()

    private val gps = object : LocationListener {
        override fun onLocationChanged(l: Location) {
            if (l.accuracy <= 30f) { lastPlace = Pt(l.latitude, l.longitude); gpsSeenAt = System.currentTimeMillis() }
            if (l.hasSpeed() && l.accuracy <= 30f) dash.onGps(l.speed * 3.6f)
            if (recorder.trip?.demo == true) return
            recorder.onFix(Fix(System.currentTimeMillis(), l.latitude, l.longitude, l.speed, if (l.hasBearing()) l.bearing else null,
                if (l.hasAccuracy()) l.accuracy else 99f), System.currentTimeMillis())
            countKm(kmCounter.gps(recorder.blindKm))
            dash.invalidate()
        }
        // kohne Android versiyalarinda bu metodlar mecburidir
        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {}
        @Deprecated("API 29") override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
    }

    private var resumed = false

    private fun countKm(add: Double) {
        book.counted += add
        if (book.counted - savedKm >= 0.2) saveBook()
    }

    /** Ekran acig olanda ve ya trip yazilanda GPS isleyir. */
    @SuppressLint("MissingPermission")
    private fun gpsOn() {
        if (gpsOn || !hasGps()) return
        val lm = getSystemService(LocationManager::class.java) ?: return
        try {
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, gps)
            gpsOn = true
        } catch (_: IllegalArgumentException) {}
    }

    private fun gpsOff() {
        if (gpsOn) getSystemService(LocationManager::class.java)?.removeUpdates(gps)
        gpsOn = false
    }

    private fun trackingOn() {
        TripService.start(this, hasGps(), Build.VERSION.SDK_INT >= 31 && hasBtPerm())
        if (recorder.trip?.demo != false || !hasGps()) return
        gpsOn()
        val lm = getSystemService(LocationManager::class.java) ?: return
        if (!gpsOn) toast("Bu telefonda GPS yoxdur: marşrut yazılmayacaq.")
        else if (!lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) toast("Telefonun GPS-i söndürülüb: marşrut yazılmayacaq.")
    }

    private fun trackingOff() {
        if (!resumed) gpsOff()
        TripService.stop(this)
    }

    // Secilmis adapterle (ve ya demo ile) qosulmani sifirdan baslatir.
    private fun reconnect() {
        if (!obdWanted()) return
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
        prefs.edit().putInt("screen", if (dash.screen == 6) 1 else if (dash.screen >= 4 && dash.screen != 8) 0 else dash.screen).apply()
        saveBook()
        resumed = false
        if (recorder.trip == null) gpsOff()
        super.onPause()
    }

    override fun onDestroy() {
        source?.stopSource()
        if (gpsOn) getSystemService(LocationManager::class.java)?.removeUpdates(gps)
        TripService.stop(this)
        super.onDestroy()
    }

    private fun render(raw: Snap) {
        // dayandirilandan sonra novbede qalan cavablar atilir
        if (!obdWanted()) return
        val now = System.currentTimeMillis()
        demoMode = raw.demo
        rawVolt = if (raw.phone == Link.OK) TripRecorder.voltOf(raw) else null
        // demo deyerlerine real kalibrleme tetbiq olunmur
        val s = if (raw.demo) raw else raw.copy(volt = shiftVolt(raw.volt, offset()))
        recorder.voltOff = if (s.demo) 0.0 else offset()
        s.fix?.let { if (recorder.trip?.taxi != true) recorder.onFix(it, now) }
        val coolant = if (s.ecu == Link.OK) s.values["05"] else null
        if (!s.demo) engine.feed(if (s.ecu == Link.OK) s.values["0C"]?.let { it > 400 } else null, coolant, now)
        recorder.onSnap(s, now)
        if (fan.feed(coolant, fanTemp(), now)) dash.notice("Ventilyator işə düşməyib ola bilər: ${coolant?.toInt()}°C · yoxlayın", Pal.red)
        countKm(kmCounter.feed(s, recorder.blindKm))

        val v = TripRecorder.voltOf(s)
        val rpm = if (s.ecu == Link.OK) s.values["0C"] else null
        if (rpm != null && rpm > 400) engineRan = true
        // sakit gerginlik yalniz muherrik hele islemeyibse (sonra seth yuku yalniz gosterir)
        if (!s.demo && !engineRan && rpm != null && rpm < 50 && v != null && now - dash.health.restAt > 60_000) {
            prefs.edit().putFloat("restV", v.toFloat()).putLong("restAt", now).apply()
            dash.health = healthInfo(dash.health.history)
        }
        when (volts.feed(if (s.phone == Link.OK) v else null, rpm, now)) {
            VoltAlert.LOW -> dash.notice("Akkumulyator doldurulmur: $v V", Pal.red)
            VoltAlert.HIGH -> dash.notice("Artıq gərginlik: $v V · rele-regulyatoru yoxlayın", Pal.red)
            else -> {}
        }
        dash.voltAlert = volts.alert
        dash.update(s)
    }

    // ---------- Generator sagligi ----------
    private fun offset() = prefs.getFloat("vOff", 0f).toDouble()

    private fun healthInfo(h: VoltHistory, fuel: FuelHistory = dash.health.fuel, mix: MixHistory = dash.health.mix,
        idle: IdleHistory = dash.health.idle, eco: EcoHistory = dash.health.eco,
        thermo: ThermoHistory = dash.health.thermo) = HealthInfo(h, offset(),
        if (prefs.contains("restV")) prefs.getFloat("restV", 0f).toDouble() else null, prefs.getLong("restAt", 0), fuel, mix, idle, eco, thermo, fanTemp())

    /** Bitmis gedislerin tipik gerginliyi bir defe hesablanib yekuna yazilir (vMed: -1 = melumat azdir). */
    override fun loadHealth() {
        val demo = prefs.getString("dev", null) == "demo"
        val off = offset()
        store.run {
            val rows = ArrayList<VoltTrip>()
            val fuel = ArrayList<FuelTrip>()
            val mix = ArrayList<MixTrip>()
            val idle = ArrayList<IdleTrip>()
            val eco = ArrayList<EcoBin>()
            val thermo = ArrayList<ThermoTrip>()
            for (t in store.list().filter { it.done && it.demo == demo && !it.taxi }.sortedBy { it.start }) {
                fuelTrip(t)?.let { fuel += it }
                if ("vMed" !in t.n || "mix" !in t.n || "idle" !in t.n || "eco" !in t.n || "th" !in t.n) {
                    val log = store.load(t.id)
                    t.n["vMed"] = tripVolt(log, t.start.toLong()) ?: -1.0
                    val x = tripMix(log, t.start.toLong())
                    t.n["mix"] = 1.0
                    val q = tripIdle(log, t.start.toLong())
                    t.n["idle"] = 1.0
                    for (b in tripEco(log)) { t.n["eco${b.from}K"] = b.km; t.n["eco${b.from}L"] = b.liters; t.n["eco${b.from}S"] = b.sec }
                    t.n["eco"] = 1.0
                    val h = tripThermo(log, t.start.toLong(), t.n["engAt"]?.toLong(), t.n["engTmp"])
                    t.n["th"] = 1.0
                    t.n["thC"] = if (h.cold) 1.0 else 0.0
                    t.n["thS"] = h.startTmp
                    h.minutes?.let { t.n["thM"] = it }
                    t.n["thL"] = if (h.late) 1.0 else 0.0
                    t.n["thH"] = if (h.highway) 1.0 else 0.0
                    t.n["thD"] = if (h.dropped) 1.0 else 0.0
                    q.mean?.let { t.n["idleM"] = it }
                    q.dev?.let { t.n["idleD"] = it }
                    x.idle?.let { t.n["mixI"] = it }
                    x.load?.let { t.n["mixL"] = it }
                    store.summary(t)
                }
                mix += MixTrip(t.start.toLong(), t.n["mixI"], t.n["mixL"])
                idle += IdleTrip(t.start.toLong(), t.n["idleM"], t.n["idleD"])
                for (f in ECO_BINS) t.n["eco${f}S"]?.let { s -> eco += EcoBin(f, t.n["eco${f}K"] ?: 0.0, t.n["eco${f}L"] ?: 0.0, s) }
                thermo += ThermoTrip(t.start.toLong(), t.n["thC"] == 1.0, t.n["thS"] ?: 0.0, t.n["thM"], t.n["thL"] == 1.0,
                    t.n["thH"] == 1.0, t.n["thD"] == 1.0)
                val m = t.n.getValue("vMed")
                if (m > 0) rows += VoltTrip(t.start.toLong(), if (demo) m else m - (t.n["vOff"] ?: 0.0) + off)
            }
            val m = MixHistory(mix)
            val iq = IdleHistory(idle, lean = m.idle != null && m.idle >= MIX_WARN)
            runOnUiThread { dash.health = healthInfo(VoltHistory(rows), FuelHistory(fuel), m, iq, EcoHistory(eco), ThermoHistory(thermo)); dash.invalidate() }
        }
    }

    override fun calibrate() {
        if (demoMode) { toast("Demo rejimində kalibrləmə olmur: real adapteri qoşun."); return }
        if (rawVolt == null) { toast("Əvvəlcə adapteri qoşun."); return }
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            hint = "məs. 14.2"
        }
        AlertDialog.Builder(this).setTitle("Multimetrlə kalibrləmə")
            .setMessage("Mühərrik işləyərkən multimetri akkumulyatorun klemmalarına qoyun və göstərdiyi voltu yazın. " +
                "Adapter hazırda ${String.format(Locale.US, "%.1f", rawVolt)} V göstərir.")
            .setView(input)
            .setPositiveButton("Yadda saxla") { _, _ ->
                val meter = input.text.toString().replace(',', '.').toDoubleOrNull()
                val off = if (meter != null) rawVolt?.let { voltOffset(it, meter) } else null
                if (off == null) toast("Rəqəm uyğun deyil: adapterlə fərq 1.5 V-dan çox olmamalıdır.")
                else setOffset(off)
            }
            .setNeutralButton("Sıfırla") { _, _ -> setOffset(0.0) }
            .setNegativeButton("Ləğv et", null).show()
    }

    private fun setOffset(off: Double) {
        prefs.edit().putFloat("vOff", off.toFloat()).apply()
        recorder.voltOff = off
        dash.health = healthInfo(dash.health.history)
        loadHealth()
    }

    // ---------- Servis ----------
    /** Odometr yazisi olmayan bos defter fayla yazilmir (yeniden qurasdirmada kohnesini ortmesin). */
    private fun saveBook() {
        if (!bookReady || (book.odo.isEmpty() && book.history.isEmpty() && !userEdited)) return
        savedKm = book.counted
        store.saveBook(book)
    }
    private var userEdited = false

    private fun changed() { userEdited = true; saveBook(); dash.invalidate() }

    private fun serviceNotice() {
        val due = book.due(System.currentTimeMillis()).filter { it.level >= 1 }
        if (due.isEmpty()) return
        val worst = due.maxByOrNull { it.level }!!
        val more = if (due.size > 1) " (+${due.size - 1})" else ""
        dash.notice("Servis: ${worst.item.name} ${if (worst.level == 2) "vaxtı keçib" else "vaxtı yaxınlaşır"}$more",
            if (worst.level == 2) Pal.red else Pal.amber)
    }

    private fun numberInput(hintText: String, value: Int? = null) = EditText(this).apply {
        inputType = InputType.TYPE_CLASS_NUMBER
        hint = hintText
        value?.let { setText(it.toString()) }
    }

    private fun notReady() = !bookReady.also { if (!it) toast("Məlumat hələ yüklənir, bir saniyə gözləyin.") }

    override fun odoDialog() {
        if (notReady()) return
        val input = numberInput("Odometrdəki km (onda birsiz)")
        AlertDialog.Builder(this).setTitle("Odometr yaz")
            .setMessage("Cihaz panelindəki rəqəmi yazın. Qırmızı (onda bir) rəqəmi yazmayın.")
            .setView(input)
            .setPositiveButton("Yadda saxla") { _, _ ->
                val v = input.text.toString().toIntOrNull()
                if (v == null || v !in 0..999_999) { toast("Rəqəm uyğun deyil."); return@setPositiveButton }
                fun add() { book.addOdo(v.toDouble(), System.currentTimeMillis()); changed(); serviceNotice() }
                val doubt = book.doubt(v.toDouble())
                if (doubt == null) add()
                else AlertDialog.Builder(this).setTitle("Rəqəm düzdür?").setMessage(doubt)
                    .setPositiveButton("Bəli, yaz") { _, _ -> add() }.setNegativeButton("Ləğv et", null).show()
            }
            .setNegativeButton("Ləğv et", null).show()
    }

    override fun serviceDone(id: String) {
        if (notReady()) return
        val item = book.items.firstOrNull { it.id == id } ?: return
        val cur = book.current(System.currentTimeMillis())
        if (cur == null) { toast("Əvvəlcə odometri yazın."); odoDialog(); return }
        val input = numberInput("Dəyişiləndə odometr", book.reading(cur))
        AlertDialog.Builder(this).setTitle("${item.name}: son dəyişiklik")
            .setMessage("Hansı odometr rəqəmində dəyişilib? Keçmiş dəyişikliyi də yaza bilərsiniz. " +
                "Bu rəqəm saxlanılır, odometri yeniləyəndə dəyişmir.")
            .setView(input)
            .setPositiveButton("Yadda saxla") { _, _ ->
                val now = System.currentTimeMillis()
                val v = input.text.toString().toIntOrNull()
                if (v != null && v in 0..999_999 && book.recordDone(id, v.toDouble(), now)) changed()
                else toast("Rəqəm uyğun deyil: hazırkı odometrdən çox böyükdür.")
            }
            .setNegativeButton("Ləğv et", null).show()
    }

    override fun serviceEdit(id: String?) {
        if (notReady()) return
        val item = book.items.firstOrNull { it.id == id }
        val name = EditText(this).apply { hint = "Adı (məs. Antifriz)"; setText(item?.name ?: "") }
        val interval = numberInput("Neçə km-dən bir", item?.interval?.toInt())
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (20 * resources.displayMetrics.density).toInt()
            setPadding(pad, 0, pad, 0)
            addView(name); addView(interval)
        }
        val b = AlertDialog.Builder(this).setTitle(if (item == null) "Yeni bənd" else "Tənzimləmə")
            .setView(box)
            .setPositiveButton("Yadda saxla") { _, _ ->
                val n = name.text.toString().trim()
                val i = interval.text.toString().toIntOrNull()
                if (n.isEmpty() || i == null || i < 100) { toast("Ad və ən azı 100 km interval yazın."); return@setPositiveButton }
                if (item == null) book.items += ServiceItem("x${System.currentTimeMillis()}", n, i.toDouble())
                else { item.name = n; item.interval = i.toDouble() }
                changed()
            }
            .setNegativeButton("Ləğv et", null)
        if (item != null) b.setNeutralButton("Bəndi sil") { _, _ ->
            AlertDialog.Builder(this).setTitle("${item.name} silinsin?")
                .setPositiveButton("Sil") { _, _ -> book.items.remove(item); changed() }
                .setNegativeButton("Saxla", null).show()
        }
        b.show()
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
                gpsOn()
                if (recorder.trip != null) trackingOn()
                if (recorder.trip?.demo == false && !hasGps()) toast("GPS icazəsi yoxdur: trip marşrutsuz yazılır.")
            }
            3 -> syncStorage()
            4 -> afterPermissions()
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
                wantObd()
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
        if (recorder.trip != null && recorder.trip?.taxi != true && recorder.trip?.demo != (src is DemoSource)) finishTrip(false)
        source?.stopSource()
        source = src
        loadHealth()   // demo ve real gedisler ayri hesablanir
        src.start()
    }

    private fun toast(m: String) = Toast.makeText(this, m, Toast.LENGTH_LONG).show()

}
