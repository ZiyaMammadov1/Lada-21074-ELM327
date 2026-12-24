package az.vazpanel

// Gedisin probka bolgusu: her deqiqenin orta sureti mesafe yazilarindan hesablanir
// (OBD olanda da, yalniz GPS olanda da eyni qayda ile).

const val JAM_KMH = 10.0
const val SLOW_KMH = 25.0

enum class Flow(val title: String) { FREE("Rahat"), SLOW("Yavaş"), JAM("Probka"), PAUSE("Fasilə"), UNKNOWN("Məlumat yoxdur") }

class Seg(val from: Long, val to: Long, val kind: Flow) { val ms get() = to - from }

fun flowOf(kmh: Double) = if (kmh < JAM_KMH) Flow.JAM else if (kmh < SLOW_KMH) Flow.SLOW else Flow.FREE

fun jamSegments(t: Trip, log: TripLog): List<Seg> {
    val start = t.start.toLong()
    val end = maxOf(start, if (t.end > 0) t.end.toLong() else t.lastT.toLong())
    if (end - start < 1000) return emptyList()

    // (vaxt, o ana qeder gedilen km)
    val times = ArrayList<Long>(); val kms = ArrayList<Double>()
    fun point(at: Long, km: Double) {
        if (times.isNotEmpty() && at <= times.last()) return
        times += at; kms += maxOf(km, kms.lastOrNull() ?: 0.0)
    }
    point(start, 0.0)
    for (s in log.samples) s.v["km"]?.let { if (s.t in start..end) point(s.t, it) }
    point(end, t.totalKm)

    fun kmAt(at: Long): Double {
        var i = times.binarySearch(at)
        if (i >= 0) return kms[i]
        i = -i - 1
        if (i == 0) return kms.first()
        if (i >= times.size) return kms.last()
        return kms[i - 1] + (kms[i] - kms[i - 1]) * (at - times[i - 1]) / (times[i] - times[i - 1])
    }

    // fasileler ve tetbiqin bagli oldugu araliqlar hesaba qatilmir
    val skip = ArrayList<Seg>()
    var pause = 0L
    for (e in log.events) when (e.type) {
        Ev.PAUSE -> pause = e.t
        Ev.PLAY -> if (pause > 0) { skip += Seg(pause, e.t, Flow.PAUSE); pause = 0 }
        Ev.END -> if (pause > 0) { skip += Seg(pause, maxOf(pause, end), Flow.PAUSE); pause = 0 }
        Ev.APP -> if (pause == 0L) {
            val before = log.samples.lastOrNull { it.t < e.t }?.t ?: start
            if (e.t - before > 90_000) skip += Seg(before, e.t, Flow.UNKNOWN)
        }
        else -> {}
    }
    if (pause > 0) skip += Seg(pause, end, Flow.PAUSE)

    val raw = ArrayList<Seg>()
    val blind = t.totalKm < 0.05   // ne GPS, ne OBD: "probka" demek olmaz
    fun active(a: Long, b: Long) {
        var x = a
        while (x < b) {
            // sonda qalan qisa parca evvelki deqiqeye qosulur
            val y = if (b - x < 90_000) b else x + 60_000
            val kind = if (blind) Flow.UNKNOWN else flowOf((kmAt(y) - kmAt(x)) / ((y - x) / 3.6e6))
            raw += Seg(x, y, kind)
            x = y
        }
    }
    var at = start
    for (s in skip.sortedBy { it.from }) {
        val a = s.from.coerceIn(at, end); val b = s.to.coerceIn(a, end)
        active(at, a)
        if (b > a) raw += Seg(a, b, s.kind)
        at = b
    }
    active(at, end)

    val out = ArrayList<Seg>()
    for (s in raw) {
        val last = out.lastOrNull()
        if (last != null && last.kind == s.kind) out[out.size - 1] = Seg(last.from, s.to, s.kind) else out += s
    }
    return out
}

/** Fasileden basqa hec ne melum deyil: "probka 0" yazmaq olmaz. */
fun noData(s: List<Seg>) = s.none { it.kind != Flow.PAUSE && it.kind != Flow.UNKNOWN }

fun flowMs(s: List<Seg>, k: Flow) = s.filter { it.kind == k }.sumOf { it.ms }
