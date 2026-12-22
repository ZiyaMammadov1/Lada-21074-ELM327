package az.vazpanel

import kotlin.math.abs

// Qenaetli suret: 30 saniyelik parcalarda orta suret ve (cemi benzin / cemi yol).

const val ECO_WINDOW = 30_000L
const val ECO_SWING = 8.0          // parcanin ortasindan icaze verilen oynama, km/s
const val ECO_MIN_SEC = 300.0      // araliq neticeye yalniz 5 deqiqelik melumatdan sonra dusur
val ECO_BINS = listOf(30, 40, 50, 60, 70, 80, 90, 100, 110)

class EcoBin(val from: Int, val km: Double, val liters: Double, val sec: Double) {
    val l100: Double? get() = if (sec >= ECO_MIN_SEC && km > 0) liters / km * 100 else null
    val range get() = "$from–${from + 10}"
}

/** Bir gedisin araliqlar uzre yigimi. */
fun tripEco(log: TripLog): List<EcoBin> {
    val km = DoubleArray(ECO_BINS.size); val lit = DoubleArray(ECO_BINS.size); val sec = DoubleArray(ECO_BINS.size)
    // qaz basilmayib: gedisde drosselin en kicik deyeri esas goturulur
    val closed = log.samples.mapNotNull { it.v["thr"] }.minOrNull()
    val w = ArrayList<Sample>()
    var prev: Sample? = null

    fun take() {
        if (w.size >= 8 && w.last().t - w.first().t >= ECO_WINDOW - 6_000) {
            val v = w.map { it.v.getValue("spd") }
            val mean = v.average()
            val gliding = if (closed == null) 0 else w.count { (it.v["thr"] ?: 100.0) <= closed + 3 }
            // yavas suretlenme de atilir: iki yarinin ortasi ferqlenmemelidir (oynama ise ortada itir)
            val drift = abs(v.drop(v.size / 2).average() - v.take(v.size / 2).average())
            val bin = ECO_BINS.indexOfLast { mean >= it }
            if (bin >= 0 && mean < ECO_BINS.last() + 10 && drift <= 6 && v.all { abs(it - mean) <= ECO_SWING } && gliding <= w.size / 5) {
                for (i in 1 until w.size) {
                    val dt = (w[i].t - w[i - 1].t).toDouble()
                    km[bin] += (v[i] + v[i - 1]) / 2 * dt / 3.6e6
                    lit[bin] += (w[i].v.getValue("lh") + w[i - 1].v.getValue("lh")) / 2 * dt / 3.6e6
                    sec[bin] += dt / 1000
                }
            }
        }
        w.clear()
    }

    for (s in log.samples) {
        val spd = s.v["spd"]
        val p = prev
        // tek sicrayis (2 saniyede 60-dan 90-a) sensor sehvidir
        val spike = spd != null && p != null && s.t - p.t <= 3_000 && abs(spd - p.v.getValue("spd")) > 15
        if (spike) continue
        val ok = spd != null && s.v["lh"] != null && (s.v["tmp"] ?: 0.0) > 70
        if (!ok || (w.isNotEmpty() && s.t - w.last().t > 6_000)) take()
        if (ok) { w += s; prev = s } else prev = null
        if (w.isNotEmpty() && w.last().t - w.first().t >= ECO_WINDOW) take()
    }
    take()
    return ECO_BINS.indices.filter { sec[it] > 0 }.map { EcoBin(ECO_BINS[it], km[it], lit[it], sec[it]) }
}

class EcoHistory(parts: List<EcoBin> = emptyList()) {
    val bins = ECO_BINS.map { f ->
        val x = parts.filter { it.from == f }
        EcoBin(f, x.sumOf { it.km }, x.sumOf { it.liters }, x.sumOf { it.sec })
    }
    private val ready = bins.filter { it.l100 != null }
    /** Muqayise ucun en azi 2 araliq lazimdir. */
    val best: EcoBin? = if (ready.size >= 2) ready.minByOrNull { it.l100!! } else null
    /** Muqayise olunan: en qenaetliden suretli en yuksek araliq, yoxdursa en cox yandiran. */
    val other: EcoBin? = best?.let { b -> ready.lastOrNull { it.from > b.from } ?: ready.filter { it !== b }.maxByOrNull { it.l100!! } }
    val saving: Double? = other?.let { it.l100!! - best!!.l100!! }
}
