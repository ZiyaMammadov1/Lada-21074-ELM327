package az.vazpanel

// Termostat ve ventilyator yoxlamasi.

const val COLD_C = 40.0
const val WARM_C = 85.0
const val OPEN_C = 78.0            // trassada bundan asagi: termostat aciq qalib
const val WARM_LIMIT_MIN = 15.0
const val FAN_DEFAULT = 95.0

/** cold: soyuq baslanigic. minutes: 85 C-ye catma muddeti. late: 15 deqiqeye catmayib. */
class ThermoTrip(
    val start: Long, val cold: Boolean, val startTmp: Double, val minutes: Double?, val late: Boolean,
    val highway: Boolean, val dropped: Boolean,
)

/** engAt/engTmp: muherrikin ise dusduyu an (bilinmirse gedisin evveli). */
fun tripThermo(log: TripLog, tripStart: Long, engAt: Long?, engTmp: Double?): ThermoTrip {
    val temps = log.samples.filter { it.v["tmp"] != null }
    val at = engAt ?: tripStart
    val t0 = engTmp ?: temps.firstOrNull { it.t - tripStart < 120_000 }?.v?.get("tmp")
    val cold = t0 != null && t0 < COLD_C
    var minutes: Double? = null
    var warm = t0 != null && t0 >= WARM_C
    var low = 0L; var fast = 0L; var dropped = false
    var prev: Sample? = null
    for (s in temps) {
        val tmp = s.v.getValue("tmp")
        if (!warm && tmp >= WARM_C) { warm = true; if (cold) minutes = (s.t - at) / 60_000.0 }
        val p = prev
        val dt = if (p == null) 0L else s.t - p.t
        if (warm && (s.v["spd"] ?: 0.0) >= 60 && dt in 1..6_000) {
            fast += dt
            if (tmp < OPEN_C) { low += dt; if (low >= 120_000) dropped = true } else low = 0
        } else low = 0
        prev = s
    }
    val seen = temps.lastOrNull()?.let { (it.t - at) / 60_000.0 } ?: 0.0
    val late = cold && (minutes?.let { it > WARM_LIMIT_MIN } ?: (seen >= WARM_LIMIT_MIN))
    return ThermoTrip(tripStart, cold, t0 ?: 0.0, minutes, late, fast >= 120_000, dropped)
}

class ThermoVerdict(val level: Int, val title: String, val advice: List<String>)

/** Gedisler kohneden yeniye. */
class ThermoHistory(val trips: List<ThermoTrip> = emptyList()) {
    val colds = trips.filter { it.cold && (it.minutes != null || it.late) }
    private val warmed = colds.filter { it.minutes != null }
    private val last = warmed.takeLast(3)
    /** Muqayise: son 3-den evvelki, baslanigic temperaturu yaxin (+-15) ilk 5 soyuq baslanigic. */
    val baseline: Double? = if (last.size < 3) null else {
        val t = last.map { it.startTmp }.average()
        val x = warmed.dropLast(3).filter { kotlin.math.abs(it.startTmp - t) <= 15 }.take(5)
        if (x.size == 5) median(x.map { it.minutes!! }) else null
    }
    val recent: Double? = if (last.size < 3) null else median(last.map { it.minutes!! })
    private val dropped = trips.filter { it.highway }.takeLast(3).any { it.dropped }
    private val late = colds.lastOrNull()?.late == true
    private val slow = baseline != null && recent!! >= baseline * 1.4

    val verdict: ThermoVerdict = when {
        dropped -> ThermoVerdict(2, "Termostat açıq qalıb",
            listOf("Trassada temperatur 78°C-dən aşağı düşüb.", "Termostatı dəyişdirin."))
        late -> ThermoVerdict(1, "Gec qızır",
            listOf("Son soyuq başlanğıcda 15 dəqiqəyə 85°C-yə çatmayıb.", "Termostatı yoxlatdırın."))
        slow -> ThermoVerdict(1, "Gec qızır",
            listOf("Normaldan 40%-dən çox gec qızır.", "Termostatı yoxlatdırın."))
        baseline != null -> ThermoVerdict(0, "Normal", listOf("Mühərrik adi müddətdə qızır."))
        warmed.isEmpty() -> ThermoVerdict(-1, "Məlumat yoxdur",
            listOf("Mühərrik 40°C-dən soyuq olanda tətbiq açıq və qoşulu olsun."))
        else -> ThermoVerdict(-1, "Öyrənilir ${minOf(warmed.size, 8)}/8",
            listOf("Müqayisə üçün 8 soyuq başlanğıc lazımdır."))
    }
}

/** Temperatur ventilyator heddinden 5 derece yuxari 1 deqiqe qalirsa, ventilyator islemir. */
class FanMonitor {
    var alert = false; private set
    private var since = 0L

    fun feed(tmp: Double?, fanC: Double, now: Long): Boolean {
        if (tmp == null || tmp <= fanC + 5) { since = 0; if (tmp != null) alert = false; return false }
        if (since == 0L) since = now
        if (!alert && now - since >= 60_000) { alert = true; return true }
        return false
    }
}

/** Muherrikin ise dusduyu ani yadda saxlayir (avtomatik trip yalniz masin terpenende baslayir). */
class EngineStart {
    var at = 0L; private set
    var tmp = 0.0; private set
    private var seenAt = 0L

    fun feed(running: Boolean?, t: Double?, now: Long) {
        if (running == false) { at = 0; return }
        if (running == null) { if (at > 0 && now - seenAt > 180_000) at = 0; return }
        if (at > 0 && now - seenAt > 180_000) at = 0
        seenAt = now
        if (at == 0L && t != null) { at = now; tmp = t }
    }
}
