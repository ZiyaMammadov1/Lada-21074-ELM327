package az.vazpanel

import org.json.JSONObject
import java.util.Calendar
import java.util.Locale
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round
import kotlin.math.sin
import kotlin.math.sqrt

// Trip mentiqi. Burada Android siniflerinden istifade olunmur ki, adi testlerle yoxlanila bilsin.

/** GPS noqtesi. spd m/san, brg derece (0 = simal). */
class Fix(val t: Long, val lat: Double, val lon: Double, val spd: Float, val brg: Float?, val acc: Float)

enum class Ev { START, LOST, BACK, WARN, DRIVE, APP, END, PAUSE, PLAY }

class TripEvent(val t: Long, val type: Ev, val msg: String)
class Sample(val t: Long, val v: Map<String, Double>)
class TripLog(val samples: List<Sample>, val events: List<TripEvent>)

/** Bir trip-in yekunu. Butun reqemler n xeritesindedir, ona gore fayla oldugu kimi yazilir. */
class Trip(val id: String) {
    val n = HashMap<String, Double>()
    private val d: MutableMap<String, Double> = n.withDefault { 0.0 }
    var name = ""
    var demo = false
    /** Taksi gedisi: yalniz GPS ile yazilir ve yalniz marsrutlarda nezere alinir. */
    var taxi = false
    var done = false
    /** Adi istifadeci ozu yazib: avtomatik ad onu evez etmir. */
    var custom = false

    var start: Double by d; var end: Double by d; var lastT: Double by d
    var km: Double by d            // OBD suretinden
    var gapKm: Double by d         // elaqe olmayanda GPS-den
    var gpsKm: Double by d         // butun yol GPS-le (muqayise ucun)
    var liters: Double by d
    var dataMs: Double by d; var idleMs: Double by d; var lostMs: Double by d; var lostN: Double by d
    var hiRpmMs: Double by d; var coldMs: Double by d; var fastMs: Double by d
    var acc: Double by d; var brk: Double by d
    var maxSpd: Double by d; var maxRpm: Double by d; var maxTemp: Double by d
    var lat0: Double by d; var lon0: Double by d; var lat1: Double by d; var lon1: Double by d
    /** 0 = qiymetlendirilmeyib */
    var score: Double by d

    /** pauseAt > 0: trip hazirda fasiledir. */
    var pauseAt: Double by d; var pausedMs: Double by d
    val paused get() = pauseAt > 0
    /** Fasilesiz muddet. */
    val durMs get() = max(0.0, (if (end > 0) end else lastT) - start - pausedMs)
    val label get() = if (custom) name else tripName(this)

    val totalKm get() = km + gapKm
    /** Orta serfiyyat yalniz OBD melumati olan yola gore hesablanir. */
    val avg: Double? get() = if (liters > 0.005 && km > 0.3) liters / km * 100 else null
    /** Butun gedisin benzini: adapterin olcmediyi yol eyni serfiyyatla texmin edilir. */
    val totalLiters: Double get() = avg?.let { it * totalKm / 100 } ?: liters
    /** Yolun nece faizinde adapterden melumat gelib. */
    val coverage: Int get() = when {
        dataMs == 0.0 && liters <= 0.005 -> 0
        totalKm > 0.3 -> Math.round(km / totalKm * 100).toInt().coerceIn(0, 100)
        else -> 100
    }
    /** true = benzinin bir hissesi texmindir. */
    val estimated get() = avg != null && gapKm > 0.05

    fun toJson(): String {
        val nums = JSONObject()
        for ((k, v) in n) if (!v.isNaN() && !v.isInfinite()) nums.put(k, v)
        return JSONObject().put("v", 1).put("id", id).put("name", name).put("demo", demo).put("taxi", taxi).put("done", done).put("custom", custom).put("n", nums).toString()
    }

    companion object {
        fun fromJson(s: String): Trip {
            val o = JSONObject(s)
            val t = Trip(o.getString("id"))
            t.name = o.optString("name"); t.demo = o.optBoolean("demo"); t.taxi = o.optBoolean("taxi"); t.done = o.optBoolean("done"); t.custom = o.optBoolean("custom")
            val nums = o.getJSONObject("n")
            for (k in nums.keys()) t.n[k] = nums.getDouble(k)
            return t
        }

        fun newId(now: Long): String = String.format(Locale.US, "trip_%1\$tY-%1\$tm-%1\$td_%1\$tH-%1\$tM-%1\$tS", now)
    }
}

// ---------- cografiya ----------
fun distKm(la0: Double, lo0: Double, la1: Double, lo1: Double): Double {
    val r = PI / 180
    val a = sin((la1 - la0) * r / 2).let { it * it } + cos(la0 * r) * cos(la1 * r) * sin((lo1 - lo0) * r / 2).let { it * it }
    return 2 * 6371.0 * atan2(sqrt(a), sqrt(max(0.0, 1 - a)))
}

fun bearing(la0: Double, lo0: Double, la1: Double, lo1: Double): Double {
    val r = PI / 180
    val y = sin((lo1 - lo0) * r) * cos(la1 * r)
    val x = cos(la0 * r) * sin(la1 * r) - sin(la0 * r) * cos(la1 * r) * cos((lo1 - lo0) * r)
    return (atan2(y, x) / r + 360) % 360
}

private val DIRS = listOf("şimal", "şimal-şərq", "şərq", "cənub-şərq", "cənub", "cənub-qərb", "qərb", "şimal-qərb")
fun dirName(deg: Double) = DIRS[(((deg % 360 + 360) % 360 + 22.5) / 45).toInt() % 8]

private val MONTHS = listOf("yan", "fev", "mar", "apr", "may", "iyn", "iyl", "avq", "sen", "okt", "noy", "dek")
fun dateLabel(t: Long): String {
    val c = Calendar.getInstance().apply { timeInMillis = t }
    return String.format(Locale.US, "%d %s %02d:%02d", c.get(Calendar.DAY_OF_MONTH), MONTHS[c.get(Calendar.MONTH)],
        c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE))
}

fun durLabel(ms: Double): String {
    val s = (max(0.0, ms) / 1000).toLong()
    return when {
        s < 60 -> "$s san"
        s < 3600 -> "${s / 60} dəq"
        else -> "${s / 3600} saat ${s % 3600 / 60} dəq"
    }
}

/** Mes: "Seher gedisi, simal-qerb · 22 dek 08:30" */
fun tripName(t: Trip): String {
    val h = Calendar.getInstance().apply { timeInMillis = t.start.toLong() }.get(Calendar.HOUR_OF_DAY)
    val part = when (h) { in 5..10 -> "Səhər"; in 11..16 -> "Gündüz"; in 17..21 -> "Axşam"; else -> "Gecə" }
    var where = ""
    if (t.lat0 != 0.0 && t.lat1 != 0.0) {
        val away = distKm(t.lat0, t.lon0, t.lat1, t.lon1)
        if (away >= 0.5) where = ", " + dirName(bearing(t.lat0, t.lon0, t.lat1, t.lon1))
        else if (t.totalKm > 2) where = ", gediş-gəliş"
    }
    val till = if (t.end > 0) "–" + dateLabel(t.end.toLong()).substringAfterLast(' ') else ""
    return (if (t.taxi) "Taksi · " else "") + "$part gedişi$where · ${dateLabel(t.start.toLong())}$till"
}

// ---------- suruse qiymet ----------
class ScorePart(val name: String, val minus: Double, val note: String)
class Score(val total: Double?, val parts: List<ScorePart>)

/** 10 baldan baslayir, her amil bal cixir. Elaqe kesilmesi surucunun sehvi deyil, bal cixmir. */
fun scoreTrip(t: Trip): Score {
    if (t.km < 0.5 || t.dataMs < 60_000) return Score(null, emptyList())
    fun r1(x: Double) = round(x * 10) / 10
    fun pct(ms: Double) = ms / t.dataMs
    val per10 = 10 / max(t.km, 5.0)
    val avg = t.avg
    val parts = listOf(
        ScorePart("Kəskin qaz", r1(min(1.5, t.acc * per10 * 0.3)), "${t.acc.toInt()} dəfə"),
        ScorePart("Kəskin əyləc", r1(min(2.0, t.brk * per10 * 0.5)), "${t.brk.toInt()} dəfə"),
        ScorePart("Yüksək dövr (4000+)", r1(min(1.5, pct(t.hiRpmMs) * 10)), "vaxtın ${(pct(t.hiRpmMs) * 100).toInt()}%-i"),
        ScorePart("Yüksək sürət (110+)", r1(min(1.5, pct(t.fastMs) * 6)), "maks ${t.maxSpd.toInt()} km/s"),
        ScorePart("Yanacaq sərfi", if (avg != null && t.km >= 2) r1(((avg - 10) * 0.4).coerceIn(0.0, 2.0)) else 0.0,
            if (avg != null) String.format(Locale.US, "%.1f L/100 km", avg) else "məlumat yoxdur"),
        ScorePart("Boş dayanma", r1(((pct(t.idleMs) - 0.25) * 3).coerceIn(0.0, 1.0)), "vaxtın ${(pct(t.idleMs) * 100).toInt()}%-i"),
        ScorePart("Soyuq mühərriklə qaz", r1(min(1.0, t.coldMs / 30_000)), "${(t.coldMs / 1000).toInt()} san"),
        ScorePart("Qızma", if (t.maxTemp > 105) 1.0 else 0.0, "maks ${t.maxTemp.toInt()}°C"),
    )
    return Score(r1((10 - parts.sumOf { it.minus }).coerceIn(1.0, 10.0)), parts)
}

// ---------- fayl setirleri ----------
fun sampleLine(t: Long, v: Map<String, Double>): String {
    val o = JSONObject().put("k", "s").put("t", t)
    for ((k, x) in v) if (!x.isNaN() && !x.isInfinite()) {
        val m = if (k == "lat" || k == "lon") 1e6 else 1e3
        o.put(k, round(x * m) / m)
    }
    return o.toString()
}

fun eventLine(e: TripEvent) = JSONObject().put("k", "e").put("t", e.t).put("y", e.type.name).put("m", e.msg).toString()

/** Yarimciq qalan son setir (telefon sonende) kecilir. */
fun parseLog(lines: Sequence<String>): TripLog {
    val sm = ArrayList<Sample>(); val ev = ArrayList<TripEvent>()
    for (l in lines) {
        try {
            val o = JSONObject(l)
            val t = o.getLong("t")
            if (o.getString("k") == "e") ev += TripEvent(t, Ev.valueOf(o.getString("y")), o.getString("m"))
            else {
                val m = HashMap<String, Double>()
                for (k in o.keys()) if (k != "k" && k != "t") m[k] = o.getDouble(k)
                sm += Sample(t, m)
            }
        } catch (_: Exception) {
        }
    }
    return TripLog(sm, ev)
}

/**
 * Aktiv trip-i yazir. Mesafe OBD suretinin zamana gore inteqralidir; elaqe olmayanda GPS mesafesi elave olunur.
 * Butun cagirislar eyni (esas) axindan olmalidir.
 */
class TripRecorder(private val sink: Sink) {
    interface Sink {
        fun line(id: String, line: String)
        fun summary(t: Trip)
    }

    var trip: Trip? = null; private set
    var linked = false; private set
    var lostAt = 0L; private set
    var fix: Fix? = null; private set
    var brg: Double? = null; private set
    var onNotice: (String, Boolean) -> Unit = { _, _ -> }

    private var spdAt = 0L; private var spd = 0.0
    private var mafAt = 0L; private var lh = 0.0
    private var accAt = 0L; private var accV = 0.0
    private var accEvAt = 0L; private var brkEvAt = 0L
    private var pending = 0.0      // son OBD suretinden beri GPS mesafesi
    private var sampleAt = 0L; private var saveAt = 0L
    private var hot = false; private var volts = VoltMonitor()
    /** Cari multimetr duzelisi: trip-e yazilir ki, sonra kalibrleme deyisende kohne gedisler de duzgun hesablansin. */
    var voltOff = 0.0
    /** Ventilyatorun ise dusme temperaturu (tenzimlenen). */
    var fanC = FAN_DEFAULT
    var engine: EngineStart? = null
    private var fan = FanMonitor()
    private var dtcs: Set<String> = emptySet()
    private var vals: Map<String, Double> = emptyMap()

    private var gpsAt = 0L
    private var driveRun = 0
    private var lastOk = false
    /** OBD olmayanda GPS ile gedilen butun mesafe (sifirlanmir): servis saygaci ucun. */
    var blindKm = 0.0; private set

    val paused get() = trip?.paused == true

    /** Fasile: melumat yazilmir, bu muddet ve bu vaxt gedilen yol tripe daxil edilmir. */
    fun pause(now: Long) {
        val t = trip ?: return
        if (t.paused) return
        if (stale(now)) closeGap()
        if (!linked && !t.taxi) t.lostMs += max(0L, now - lostAt)
        event(now, Ev.PAUSE, "Fasilə")
        t.pauseAt = now.toDouble(); pending = 0.0
        sink.summary(t)
    }

    fun unpause(now: Long) {
        val t = trip ?: return
        if (!t.paused) return
        t.pausedMs += max(0.0, now - t.pauseAt)
        t.pauseAt = 0.0
        // kohne koordinat ve deyerler atilir: fasiledeki yol sayilmir
        reset()
        linked = t.taxi || lastOk; lostAt = now; t.lastT = now.toDouble()
        event(now, Ev.PLAY, "Davam edildi")
    }

    fun startTaxi(now: Long): Trip {
        val t = Trip(Trip.newId(now))
        t.start = now.toDouble(); t.lastT = t.start; t.taxi = true
        t.n["pv"] = 1.0
        t.name = tripName(t)
        reset(); trip = t
        linked = true
        event(now, Ev.START, "Taksi gedişi başladı")
        return t
    }

    fun start(now: Long, s: Snap): Trip {
        val t = Trip(Trip.newId(now))
        t.start = now.toDouble(); t.lastT = t.start; t.demo = s.demo
        t.n["vOff"] = voltOff
        t.n["pv"] = 1.0
        t.name = tripName(t)
        reset(); trip = t
        linked = s.ecu == Link.OK; lostAt = now; lastOk = linked
        if (linked) takeVals(s)
        event(now, Ev.START, "Trip başladı")
        if (!linked) event(now, Ev.LOST, "Adapter hələ qoşulu deyil, qoşulma gözlənilir")
        return t
    }

    /** Tetbiq baglanib yeniden acilanda yarimciq trip davam etdirilir. */
    fun resume(t: Trip, now: Long) {
        reset(); trip = t; linked = t.taxi; lostAt = t.lastT.toLong(); lastOk = false
        if (t.paused) return
        if (!t.taxi) t.lostN += 1
        event(now, Ev.APP, "Tətbiq yenidən açıldı, trip davam edir")
    }

    /** Bitmis trip yeniden acilir: bitisden indiye qeder olan vaxt fasiledir. */
    fun reopen(t: Trip, s: Snap, now: Long) {
        val was = t.end
        reset(); trip = t
        t.done = false; t.end = 0.0; t.score = 0.0
        sink.line(t.id, eventLine(TripEvent(was.toLong(), Ev.PAUSE, "Fasilə")))
        t.pauseAt = was
        lastOk = t.taxi || s.ecu == Link.OK
        unpause(now)
    }

    private fun reset() {
        spdAt = 0; mafAt = 0; accAt = 0; accEvAt = 0; brkEvAt = 0; pending = 0.0; sampleAt = 0; saveAt = 0; gpsAt = 0
        driveRun = 0; fix = null; brg = null; hot = false; volts = VoltMonitor(); fan = FanMonitor(); dtcs = emptySet(); vals = emptyMap()
    }

    /** Ekranda gosterilen canli mesafe (elaqe olmayanda GPS hissesi ile). */
    fun kmNow(now: Long): Double = (trip?.totalKm ?: 0.0) + (if (stale(now)) pending else 0.0)
    private fun stale(now: Long) = spdAt == 0L || now - spdAt > GAP

    private fun event(now: Long, type: Ev, msg: String) {
        val t = trip ?: return
        if (vals.isNotEmpty() || fix != null) writeSample(now)
        sink.line(t.id, eventLine(TripEvent(now, type, msg)))
        sink.summary(t); saveAt = now
    }

    private fun writeSample(now: Long) {
        val t = trip ?: return
        val m = HashMap<String, Double>()
        // elaqe yoxdursa kohne OBD deyerleri yeni kimi yazilmir
        if (linked) m.putAll(vals)
        m["km"] = kmNow(now); m["l"] = t.liters
        fix?.let { if (now - it.t < 10_000) {
            m["lat"] = it.lat; m["lon"] = it.lon; brg?.let { b -> m["brg"] = b }
            // adaptersiz hissede suret GPS-den
            if (!linked || t.taxi) m["gs"] = it.spd * 3.6
        } }
        sink.line(t.id, sampleLine(now, m)); sampleAt = now
    }

    private fun takeVals(s: Snap) {
        val m = HashMap<String, Double>()
        for ((k, id) in KEYS) s.values[id]?.let { m[k] = it }
        voltOf(s)?.let { m["vlt"] = it }
        m["maf"]?.let { m["lh"] = litersPerHour(it) }
        // cl = 1: ECU lyambdaya gore isleyir (qapali dovre), korreksiya yalniz bu halda menalidir
        if ("st" in m) m["cl"] = if (s.fuelSys?.startsWith("qapalı") != false) 1.0 else 0.0
        vals = m
    }

    fun onSnap(s: Snap, now: Long) {
        val t = trip ?: return
        if (t.taxi || s.demo != t.demo) return
        val ok = s.ecu == Link.OK
        lastOk = ok
        if (t.paused) return
        if (!ok) {
            if (linked) {
                closeGap()   // adapter itdi: yigilan GPS yolu derhal tripe yazilir
                val why = s.console.lastOrNull { it.kind == LK.ERR }?.text?.trim()
                event(now, Ev.LOST, "Bağlantı itdi" + (if (why.isNullOrBlank()) "" else ": $why"))
                linked = false; lostAt = now; t.lostN += 1
                sink.summary(t)
                onNotice("Bağlantı itdi · trip saxlanılıb, yenidən qoşulur", false)
            }
            return
        }
        if (!linked) {
            if (max(s.spdAt, s.mafAt) <= lostAt) return   // hele yeni deyer oxunmayib
            linked = true
            val gap = (now - lostAt).toDouble()
            t.lostMs += gap
            closeGap(); spdAt = 0; mafAt = 0; accAt = 0
            takeVals(s)
            event(now, Ev.BACK, "Bağlantı quruldu · ${durLabel(gap)} OBD məlumatı olmayıb")
            onNotice("Bağlantı quruldu · trip davam edir (${durLabel(gap)} fasilə)", true)
        }
        takeVals(s)
        val v = s.values
        val rpm = v["0C"] ?: 0.0
        val tmp = v["05"]

        val sp = v["0D"]
        if (sp != null && s.spdAt > 0 && s.spdAt != spdAt) {
            val dt = s.spdAt - spdAt
            if (spdAt > 0 && dt in 1..GAP) {
                val ms = dt.toDouble()
                t.km += (spd + sp) / 2 * ms / 3.6e6
                t.dataMs += ms
                if (sp < 1 && rpm > 300) t.idleMs += ms
                if (rpm > 4000) t.hiRpmMs += ms
                if (rpm > 3000 && tmp != null && tmp < 60) t.coldMs += ms
                if (sp > 110) t.fastMs += ms
                pending = 0.0
            } else closeGap()
            spdAt = s.spdAt; spd = sp
            // masin gedir, amma GPS coxdan yoxdur (yeralti parkinq): yadda qalan yer zeifdir
            if (sp > DRIVE && "fixT" in t.n && now - t.n.getValue("fixT") > 60_000) t.n["pWeak"] = 1.0
            t.lastT = now.toDouble()
            t.maxSpd = max(t.maxSpd, sp)
            harsh(t, s.spdAt, sp, now)
        }
        val maf = v["10"]
        if (maf != null && s.mafAt > 0 && s.mafAt != mafAt) {
            val l = litersPerHour(maf)
            val dt = s.mafAt - mafAt
            if (mafAt > 0 && dt in 1..GAP) t.liters += (lh + l) / 2 * dt / 3.6e6
            mafAt = s.mafAt; lh = l
        }
        t.maxRpm = max(t.maxRpm, rpm)
        if (tmp != null) {
            t.maxTemp = max(t.maxTemp, tmp)
            // gedisin evvelinde muherrik soyuq idimi
            if ("tmp0" !in t.n && now - t.start < 120_000) t.n["tmp0"] = tmp
        }
        warnings(s, tmp, rpm, now)
        engine?.let { e ->
            // yalniz gedisden az evvel (30 deq) ise dusen muherrik bu gedise aiddir
            if ("engAt" !in t.n && e.at > 0 && t.start - e.at < 30 * 60_000) { t.n["engAt"] = e.at.toDouble(); t.n["engTmp"] = e.tmp }
        }
        if (fan.feed(tmp, fanC, now)) event(now, Ev.WARN, "Ventilyator işə düşməyib ola bilər: ${tmp?.toInt()}°C")

        if (now - sampleAt >= 2000) writeSample(now)
        if (now - saveAt >= 10_000) { sink.summary(t); saveAt = now }
    }

    private fun closeGap() { trip?.let { it.gapKm += pending }; pending = 0.0 }

    /** Suret 1 km/s addimla gelir, ona gore tecil en azi 0.8 saniyelik araliqda olculur. */
    private fun harsh(t: Trip, at: Long, sp: Double, now: Long) {
        if (accAt == 0L) { accAt = at; accV = sp; return }
        val dt = at - accAt
        if (dt < 800) return
        if (dt <= 4000) {
            val a = (sp - accV) / 3.6 / (dt / 1000.0)
            val txt = "${accV.toInt()} → ${sp.toInt()} km/s"
            if (a >= 2.5 && now - accEvAt > 3000) { accEvAt = now; t.acc += 1; event(now, Ev.DRIVE, "Kəskin qaz: $txt") }
            if (a <= -3.0 && now - brkEvAt > 3000) { brkEvAt = now; t.brk += 1; event(now, Ev.DRIVE, "Kəskin əyləc: $txt") }
        }
        accAt = at; accV = sp
    }

    private fun warnings(s: Snap, tmp: Double?, rpm: Double, now: Long) {
        if (tmp != null) {
            if (!hot && tmp > 105) { hot = true; event(now, Ev.WARN, "Mühərrik qızır: ${tmp.toInt()}°C") }
            if (hot && tmp < 100) hot = false
        }
        val vt = voltOf(s)
        when (volts.feed(vt, rpm, now)) {
            VoltAlert.LOW -> event(now, Ev.WARN, "Akkumulyator doldurulmur: $vt V")
            VoltAlert.HIGH -> event(now, Ev.WARN, "Artıq gərginlik: $vt V")
            else -> {}
        }
        val fresh = s.dtcs.toSet() - dtcs
        if (fresh.isNotEmpty()) event(now, Ev.WARN, "Xəta kodu: ${fresh.joinToString(", ")}")
        dtcs = dtcs + s.dtcs
    }

    fun onFix(f: Fix, now: Long) {
        val t = trip ?: return
        if (f.acc > 30f || t.paused) return
        t.n["fixT"] = now.toDouble()
        // masinin yeri: yalniz ardicil suret olcmeleri surus sayilir (piyada ve GPS sicrayisi yox)
        driveRun = if (f.spd * 3.6 > DRIVE) driveRun + 1 else 0
        if (driveRun >= 3) { t.n["pLat"] = f.lat; t.n["pLon"] = f.lon; t.n["pT"] = now.toDouble(); t.n.remove("pWeak") }
        if (t.taxi) {
            // takside dayanma vaxti ve maks suret GPS-den gelir
            val dt = now - gpsAt
            if (gpsAt > 0 && dt in 1..GAP && f.spd < 1f) t.idleMs += dt
            gpsAt = now
            t.maxSpd = max(t.maxSpd, f.spd * 3.6)
        } else if (!linked) {
            // adaptersiz: suret, dayanma ve trassa vaxti GPS-den
            val dt = now - gpsAt
            if (gpsAt > 0 && dt in 1..GAP) {
                if (f.spd < 1f) t.idleMs += dt
                if (f.spd * 3.6 > 110) t.fastMs += dt
            }
            gpsAt = now
            t.maxSpd = max(t.maxSpd, f.spd * 3.6)
        }
        val p = fix
        if (p != null) {
            val d = distKm(p.lat, p.lon, f.lat, f.lon)
            val sec = max(0.2, (f.t - p.t) / 1000.0)
            if (d * 1000 / sec > 70) return                                   // GPS sicrayisi
            if (f.spd < 0.7f && d * 1000 < max(f.acc, 8f)) {
                // dayananda "uzme": yer deyismir, amma vaxt yazisi davam edir
                fix = Fix(f.t, p.lat, p.lon, f.spd, p.brg, f.acc)
                if (!t.taxi && t.dataMs == 0.0) t.lastT = now.toDouble()
                gpsSample(t, now)
                return
            }
            if (!t.taxi && stale(now)) blindKm += d
            t.gpsKm += d
            // adapter yoxdursa yol derhal tripe yazilir: tetbiq baglansa da itmir.
            // Adapter qosuludursa muveqqeti saxlanilir ki, OBD ile iki defe sayilmasin.
            if (t.taxi) t.gapKm += d else if (linked) pending += d else { closeGap(); t.gapKm += d }
            if (d > 0.003) brg = f.brg?.toDouble() ?: bearing(p.lat, p.lon, f.lat, f.lon)
            t.lastT = now.toDouble()
        }
        if (t.lat0 == 0.0) { t.lat0 = f.lat; t.lon0 = f.lon }
        t.lat1 = f.lat; t.lon1 = f.lon
        fix = f
        gpsSample(t, now)
    }

    private fun gpsSample(t: Trip, now: Long) {
        if (linked && !t.taxi) return
        if (now - sampleAt >= 2000) writeSample(now)
        if (now - saveAt >= 10_000) { sink.summary(t); saveAt = now }
    }

    fun finish(now: Long): Trip? {
        val t = trip ?: return null
        if (!t.paused && stale(now)) closeGap()
        // elaqe coxdan kesilibse ve masin terpenmeyibse, bitis vaxti son melumatin vaxtidir
        // fasiledirse gedis fasile baslayanda bitib
        val end = if (t.paused) t.pauseAt.toLong() else if (!linked && now - t.lastT > 120_000) t.lastT.toLong() else now
        if (!linked && !t.paused) t.lostMs += max(0L, end - lostAt)
        event(end, Ev.END, "Trip bitdi")
        close(t, end)
        trip = null
        return t
    }

    /** Yekun: ad, xal. Tetbiq olduyu ucun yarimciq qalan trip-ler ucun de istifade olunur. */
    fun close(t: Trip, end: Long) {
        t.end = end.toDouble(); t.done = true
        t.n["kmFix"] = 1.0
        if (t.paused) t.pauseAt = 0.0
        if (!t.custom) t.name = tripName(t)
        t.score = if (t.taxi) 0.0 else scoreTrip(t).total ?: 0.0
        sink.summary(t)
    }

    companion object {
        const val GAP = 8000L
        const val DRIVE = 10.0
        val KEYS = mapOf("rpm" to "0C", "spd" to "0D", "tmp" to "05", "thr" to "11", "lod" to "04", "maf" to "10", "lam" to "14", "st" to "06", "lt" to "07")
        fun litersPerHour(maf: Double) = maf * 3600 / (14.7 * 745)
        fun voltOf(s: Snap) = s.volt?.let { Regex("[0-9]+(\\.[0-9]+)?").find(it)?.value?.toDoubleOrNull() }
    }
}

/**
 * Kohne sehv: adaptersiz GPS yolu yalniz yaddasda yigilirdi ve tetbiq baglananda yekundan itirdi.
 * Yazilmis setirlerde "o ana qeder km" qalib, yekun onlardan berpa olunur. Qaytarir: elave olunan km.
 */
fun repairKm(t: Trip, log: TripLog): Double {
    if (t.taxi) return 0.0
    val km = log.samples.mapNotNull { s -> s.v["km"]?.let { s.t to it } }
    if (km.isEmpty()) return 0.0
    var lost = 0.0
    // her yeniden acilmada reqem asagi dusub: dusen hisse itmis yoldur
    for (e in log.events) {
        if (e.type != Ev.APP) continue
        val before = km.lastOrNull { it.first < e.t }?.second ?: continue
        val after = km.firstOrNull { it.first >= e.t }?.second ?: t.totalKm
        if (before - after > 0.05) lost += before - after
    }
    // tetbiq acilmadan baglanmis trip-ler: setirlerdeki en boyuk reqem yekundan cox ola biler
    val top = km.maxOf { it.second }
    if (top - (t.totalKm + lost) > 0.5) lost = top - t.totalKm
    if (lost <= 0.05) return 0.0
    t.gapKm += lost
    return lost
}
