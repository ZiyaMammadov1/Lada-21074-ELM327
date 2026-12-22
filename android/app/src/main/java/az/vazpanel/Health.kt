package az.vazpanel

import java.util.Locale

// Generator ve akkumulyator sagligi. Android siniflerinden istifade olunmur.

enum class VoltAlert { NONE, LOW, HIGH }

/** Muherrik isleyerken gerginlik 30 saniye fasilesiz normadan kenardadirsa xeberdarliq. */
class VoltMonitor {
    var alert = VoltAlert.NONE; private set
    private var side = VoltAlert.NONE
    private var since = 0L

    /** Xeberdarliq yeni yarananda onu qaytarir, qalan hallarda null. */
    fun feed(volt: Double?, rpm: Double?, now: Long): VoltAlert? {
        val s = when {
            volt == null || rpm == null || rpm <= 400 -> VoltAlert.NONE
            volt < LOW_V -> VoltAlert.LOW
            volt > HIGH_V -> VoltAlert.HIGH
            else -> VoltAlert.NONE
        }
        if (s != side) { side = s; since = now }
        if (s == VoltAlert.NONE) { alert = s; return null }
        if (alert != s && now - since >= HOLD) { alert = s; return s }
        if (alert != s) alert = VoltAlert.NONE
        return null
    }

    companion object {
        const val LOW_V = 13.0
        const val HIGH_V = 15.0
        const val HOLD = 30_000L
    }
}

fun median(x: List<Double>): Double {
    val s = x.sorted()
    return if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2
}

/** Bir gedisin tipik gerginliyi: muherrik isleyen anlar, ilk 2 deqiqe nezere alinmir. null = melumat azdir. */
fun tripVolt(log: TripLog, start: Long): Double? {
    val v = log.samples.filter { it.t - start >= 120_000 && (it.v["rpm"] ?: 0.0) > 400 }.mapNotNull { it.v["vlt"] }
    return if (v.size >= 30) median(v) else null
}

class VoltTrip(val start: Long, val volt: Double)

/** Gedisler kohneden yeniye. Ilk 10 gedis "normal"dir, son 3-u onunla muqayise olunur. */
class VoltHistory(val trips: List<VoltTrip>) {
    val learned = minOf(trips.size, BASE)
    val baseline: Double? = if (trips.size >= BASE) median(trips.take(BASE).map { it.volt }) else null
    val recent: Double? = if (trips.isEmpty()) null else trips.takeLast(3).map { it.volt }.average()
    val dropped = baseline != null && trips.size >= BASE + 3 && trips.takeLast(3).all { it.volt <= baseline - DROP + 1e-6 }

    companion object {
        const val BASE = 10
        const val DROP = 0.3
    }
}

/** level: 0 normal, 1 diqqet, 2 tehlike, -1 melumat yoxdur. */
class VoltStatus(val level: Int, val short: String, val advice: String)

fun voltStatus(volt: Double?, rpm: Double?, alert: VoltAlert, h: VoltHistory): VoltStatus = when {
    alert == VoltAlert.LOW -> VoltStatus(2, "Doldurulmur", "Akkumulyator doldurulmur. Generator qayışını və generatoru yoxlayın.")
    alert == VoltAlert.HIGH -> VoltStatus(2, "Artıq gərginlik", "Rele-regulyatoru yoxlatdırın: akkumulyator qaynaya bilər.")
    h.dropped -> VoltStatus(1, "Zəifləyir", "Son 3 gediş normaldan aşağıdır. Generatoru və qayışı yoxlatdırın.")
    volt == null -> VoltStatus(-1, "Məlumat yoxdur", "Adapter qoşulanda gərginlik görünəcək.")
    rpm == null || rpm <= 400 -> when {
        volt >= 12.4 -> VoltStatus(0, "Mühərrik sönülü", "Akkumulyatorun sakit gərginliyi yaxşıdır.")
        volt >= 12.2 -> VoltStatus(1, "Mühərrik sönülü", "Akkumulyator tam dolu deyil.")
        else -> VoltStatus(1, "Akkumulyator zəif", "Sakit gərginlik aşağıdır. Akkumulyatoru doldurun və ya yoxlatdırın.")
    }
    volt < VoltMonitor.LOW_V -> VoltStatus(1, "Aşağıdır", "30 saniyədən çox davam etsə, xəbərdarlıq veriləcək.")
    volt > VoltMonitor.HIGH_V -> VoltStatus(1, "Yüksəkdir", "30 saniyədən çox davam etsə, xəbərdarlıq veriləcək.")
    else -> VoltStatus(0, "Normal", "Generator akkumulyatoru doldurur.")
}

/** Kalibrleme: multimetr - adapter. null = reqem inandirici deyil. */
fun voltOffset(adapterRaw: Double, meter: Double): Double? {
    val d = meter - adapterRaw
    return if (meter in 9.0..17.0 && d >= -1.5 && d <= 1.5) d else null
}

fun shiftVolt(s: String?, off: Double): String? {
    if (s == null || off == 0.0) return s
    val v = TripRecorder.voltOf(Snap(volt = s)) ?: return s
    return String.format(Locale.US, "%.1fV", v + off)
}

class HealthInfo(
    val history: VoltHistory = VoltHistory(emptyList()),
    val offset: Double = 0.0,
    val restVolt: Double? = null,
    val restAt: Long = 0,
    val fuel: FuelHistory = FuelHistory(),
    val mix: MixHistory = MixHistory(),
    val idle: IdleHistory = IdleHistory(),
    val eco: EcoHistory = EcoHistory(),
    val thermo: ThermoHistory = ThermoHistory(),
    val fanC: Double = FAN_DEFAULT,
)
