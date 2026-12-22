package az.vazpanel

// Serfiyyat artimi: gedis yalniz ozune oxsayanla (orta surete gore) muqayise olunur.

enum class FuelGroup(val title: String, val range: String) {
    CITY("Şəhər", "25 km/s-dən az"), MIXED("Qarışıq", "25–55 km/s"), ROAD("Trassa", "55 km/s-dən çox")
}

class FuelTrip(
    val start: Long, val km: Double, val liters: Double, val idle: Double, val cold: Boolean, val group: FuelGroup,
)

/** Muqayiseye yaramayan gedis (qisa, baglanti cox kesilib, melumat yoxdur) null qaytarir. */
fun fuelTrip(t: Trip): FuelTrip? {
    val dur = t.end - t.start
    val data = t.dataMs
    if (t.totalKm < 3 || t.avg == null || data < 60_000 || dur <= 0) return null
    if (t.lostMs > dur * 0.3 || t.gapKm > t.totalKm * 0.3) return null
    val speed = t.km / (data / 3.6e6)
    val g = if (speed < 25) FuelGroup.CITY else if (speed <= 55) FuelGroup.MIXED else FuelGroup.ROAD
    val startTmp = t.n["tmp0"]
    return FuelTrip(t.start.toLong(), t.km, t.liters, t.idleMs / data, startTmp != null && startTmp < 50, g)
}

/** Bir qrupun tarixi (kohneden yeniye): ilk 10 gedis normaldir, son 5-i onunla muqayise olunur. */
class FuelGroupStats(val group: FuelGroup, val trips: List<FuelTrip>) {
    private fun per100(x: List<FuelTrip>) = x.sumOf { it.liters } / x.sumOf { it.km } * 100
    private val base = if (trips.size >= BASE) trips.take(BASE) else null
    private val last = if (trips.size >= BASE + LAST) trips.takeLast(LAST) else null

    val learned = minOf(trips.size, BASE)
    val baseline: Double? = base?.let { per100(it) }
    val recent: Double? = if (trips.isEmpty()) null else per100(trips.takeLast(LAST))
    /** Faizle ferq; yalniz 15 gedisden sonra. */
    val change: Double? = if (last != null && baseline != null) (per100(last) / baseline - 1) * 100 else null
    val level = change?.let { if (it >= RED - 1e-6) 2 else if (it >= YELLOW - 1e-6) 1 else 0 } ?: -1

    val short: String = when {
        level >= 1 -> "+${Math.round(change!!)}% artıb"
        level == 0 -> "Normal"
        trips.size < BASE -> "Öyrənilir ${trips.size}/$BASE"
        else -> "Toplanır ${trips.size}/${BASE + LAST}"
    }

    /** Sarfiyyati tebii olaraq artiran sebebler: yalanci xeberdarliqdan qorunmaq ucun. */
    val causes: List<String> = run {
        val b = base; val l = last
        if (b == null || l == null) return@run emptyList()
        val out = ArrayList<String>()
        val i0 = b.map { it.idle }.average(); val i1 = l.map { it.idle }.average()
        if (i1 >= i0 * 1.5 && i1 - i0 >= 0.1) out += "Boş dayanma çoxalıb: ${(i0 * 100).toInt()}% → ${(i1 * 100).toInt()}%"
        val c0 = b.count { it.cold }.toDouble() / b.size; val c1 = l.count { it.cold }.toDouble() / l.size
        if (c1 - c0 >= 0.4) out += "Soyuq mühərriklə başlanan gedişlər çoxalıb"
        if (l.map { it.km }.average() < b.map { it.km }.average() * 0.6) out += "Son gedişlər xeyli qısadır"
        out
    }

    companion object {
        const val BASE = 10
        const val LAST = 5
        const val YELLOW = 10.0
        const val RED = 20.0
    }
}

class FuelHistory(trips: List<FuelTrip> = emptyList()) {
    val groups = FuelGroup.values().map { g -> FuelGroupStats(g, trips.filter { it.group == g }.sortedBy { it.start }) }

    /** Xulasede gosterilen qrup: en pis veziyyetde olan, beraberdirse en cox gedisli. null = gedis yoxdur. */
    val main: FuelGroupStats? = groups.filter { it.trips.isNotEmpty() }
        .maxWithOrNull(compareBy<FuelGroupStats> { it.level }.thenBy { it.trips.size })

    fun advice(g: FuelGroupStats): List<String> = when (g.level) {
        2 -> listOf("Təkər təzyiqini və hava filtrini yoxlayın.", "Şamları və lyambdanı da yoxlatdırın.")
        1 -> listOf("Təkər təzyiqini və hava filtrini yoxlayın.")
        0 -> listOf("Sərfiyyat normal səviyyədədir.")
        else -> listOf("Müqayisə üçün bu qrupda 15 uyğun gediş lazımdır (ən azı 3 km).")
    }
}
