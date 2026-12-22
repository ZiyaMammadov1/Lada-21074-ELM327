package az.vazpanel

import kotlin.math.abs

// Bos gedis sabitliyi: isti muherrik, masin dayanib, qaz basilmayib.

const val IDLE_WARN = 80.0
const val IDLE_BAD = 150.0
const val IDLE_HIGH = 1000.0
const val IDLE_LOW = 700.0

/** mean: orta dovr; dev: ortadan yayinma (+-). null = gedisde kifayet qeder dayanma yoxdur. */
class IdleTrip(val start: Long, val mean: Double?, val dev: Double?)

fun tripIdle(log: TripLog, start: Long): IdleTrip {
    fun calm(s: Sample) = (s.v["tmp"] ?: 0.0) > 70 && (s.v["spd"] ?: 99.0) < 3 && (s.v["rpm"] ?: 0.0) > 400
    // bagli drossel adapterde 0 olmaya biler: gedisin dayanma anlarindaki en kicik deyer esas goturulur
    val closed = log.samples.filter(::calm).mapNotNull { it.v["thr"] }.minOrNull()
    val means = ArrayList<Double>(); val devs = ArrayList<Double>()
    val seg = ArrayList<Sample>()
    fun flush() {
        if (seg.size > 1 && seg.last().t - seg.first().t >= 20_000) {
            // dayanandan sonraki ilk saniyelerde dovr hele oturmayib
            val r = seg.filter { it.t - seg.first().t >= 6_000 }.map { it.v.getValue("rpm") }
            if (r.size >= 6) {
                val m = r.average()
                val d = r.map { abs(it - m) }.sorted()
                means += m; devs += d[(d.size - 1) * 9 / 10]
            }
        }
        seg.clear()
    }
    for (s in log.samples) {
        val th = s.v["thr"]
        val ok = calm(s) && (closed == null || th == null || th <= closed + 3)
        if (!ok || (seg.isNotEmpty() && s.t - seg.last().t > 8_000)) flush()
        if (ok) seg += s
    }
    flush()
    return if (means.isEmpty()) IdleTrip(start, null, null) else IdleTrip(start, median(means), median(devs))
}

fun idleDevLevel(dev: Double) = if (dev >= IDLE_BAD) 2 else if (dev > IDLE_WARN) 1 else 0
fun idleMeanLevel(mean: Double) = if (mean > IDLE_HIGH || mean < IDLE_LOW) 1 else 0

class IdleVerdict(val level: Int, val title: String, val advice: List<String>)

/** Gedisler kohneden yeniye, son 3 uygun gedisin medianı. lean: bos gedisde qarisiq kasibdir. */
class IdleHistory(val trips: List<IdleTrip> = emptyList(), lean: Boolean = false) {
    private val usable = trips.filter { it.mean != null && it.dev != null }
    val counted = usable.size
    val mean = if (counted >= 3) median(usable.takeLast(3).map { it.mean!! }) else null
    val dev = if (counted >= 3) median(usable.takeLast(3).map { it.dev!! }) else null

    val verdict: IdleVerdict = run {
        if (mean == null || dev == null) return@run IdleVerdict(-1, "Toplanır $counted/3",
            listOf("İsti mühərriklə, ən azı 20 saniyə dayanma olan 3 gediş lazımdır."))
        val dl = idleDevLevel(dev)
        val level = maxOf(dl, idleMeanLevel(mean))
        val title = when {
            dl >= 1 -> "Boş gediş üzür"
            mean > IDLE_HIGH -> "Boş gediş yüksəkdir"
            mean < IDLE_LOW -> "Boş gediş aşağıdır"
            else -> "Normal"
        }
        val advice = when {
            level == 0 -> listOf("Boş gediş sabitdir.")
            lean -> listOf("Qarışıq da kasıbdır: əvvəlcə hava sızmasını yoxlayın.", "Hava şlanqları və kollektor contası.")
            dl == 2 -> listOf("Drosseli və РХХ-nı təmizlətdirin.", "Şamları və hava sızmasını da yoxlatdırın.")
            dl == 1 -> listOf("Drosseli və РХХ-nı təmizlətdirin.")
            else -> listOf("РХХ-nı və hava sızmasını yoxlayın.")
        }
        IdleVerdict(level, title, advice)
    }
}
