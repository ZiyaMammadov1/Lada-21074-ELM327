package az.vazpanel

import java.util.Calendar

// Marsrut muqayisesi: GPS izine gore istiqametler, yollar, vaxt cedveli ve dovr hesabati.

class Pt(val lat: Double, val lon: Double)
private fun d(a: Pt, b: Pt) = distKm(a.lat, a.lon, b.lat, b.lon)

/** approx: benzinin bir hissesi texmindir (elaqe kesilib). */
class RouteTrip(val id: String, val start: Long, val dur: Double, val km: Double, val liters: Double, val idle: Double,
    val approx: Boolean, val path: List<Pt>, val taxi: Boolean = false)

/** null = GPS izi yoxdur ve ya gedis cox qisadir. */
fun routeTrip(t: Trip, log: TripLog): RouteTrip? {
    val raw = log.samples.mapNotNull { s -> val la = s.v["lat"]; val lo = s.v["lon"]; if (la != null && lo != null) Pt(la, lo) else null }
    if (raw.size < 5 || t.totalKm < 0.5) return null
    val step = maxOf(0.15, t.totalKm / 200)
    val path = ArrayList<Pt>().apply { add(raw.first()) }
    for (p in raw) if (d(path.last(), p) >= step) path += p
    if (d(path.last(), raw.last()) > 0.02) path += raw.last()
    // elaqe olmayan hissenin benzini gedisin orta serfiyyatindan texmin edilir
    val gap = t.gapKm > 0.05 && t.km > 0.5
    // adaptersiz gedisde dayanma vaxti yoldaki probkadan goturulur
    val idle = if (t.dataMs == 0.0 && !t.taxi) flowMs(jamSegments(t, log), Flow.JAM).toDouble() else t.idleMs
    return RouteTrip(t.id, t.start.toLong(), t.durMs, t.totalKm, if (gap) t.liters * t.totalKm / t.km else t.liters,
        idle, gap, path, t.taxi)
}

private fun covers(a: List<Pt>, b: List<Pt>) = a.count { p -> b.any { d(p, it) <= 0.2 } }.toDouble() / a.size
fun samePath(a: List<Pt>, b: List<Pt>) = minOf(covers(a, b), covers(b, a)) >= 0.75

fun placeKey(p: Pt) = "p:${p.lat},${p.lon}"

/** saved: istifadeci ad verib saxlayib; yoxsa yalniz gedislerden cixarilib. */
class Place(val at: Pt, val name: String, val key: String, val saved: Boolean = false)
/** parts: bu yola birlesdirilmis diger yollarin acarlari. */
class Variant(val name: String, val key: String, val trips: List<RouteTrip>, val hidden: Boolean = false, val parts: List<String> = emptyList()) {
    val dur = trips.map { it.dur }.average()
    /** null = bu yolda oz masinla gedis yoxdur. */
    val liters: Double? = trips.filter { !it.taxi && it.liters > 0.005 }.let { own -> if (own.isEmpty()) null else own.map { it.liters }.average() }
    val km = trips.map { it.km }.average()
    val idle = trips.map { it.idle }.average()
    val approx = trips.any { it.approx }
    /** Istifadeci oz adini verib (default "Yol N" deyil). */
    val named = !Regex("Yol \\d+").matches(name)
    val created = trips.minOf { it.start }
}
class Direction(val from: Place, val to: Place, val variants: List<Variant>) {
    val trips = variants.flatMap { it.trips }
    val name get() = "${from.name} → ${to.name}"
}

class Slot(val day: Int, val slot: Int, val count: Int, val dur: Double)

const val MIN_SLOT = 3
val DAYS = listOf("B.e.", "Ç.a.", "Çər.", "C.a.", "Cümə", "Şən.", "Baz.")

fun weekday(t: Long) = (Calendar.getInstance().apply { timeInMillis = t }.get(Calendar.DAY_OF_WEEK) + 5) % 7
/** Cixis vaxtinin yarim saatliq araligi (0..47). */
fun halfHour(t: Long) = Calendar.getInstance().apply { timeInMillis = t }.let { it.get(Calendar.HOUR_OF_DAY) * 2 + it.get(Calendar.MINUTE) / 30 }
fun slotName(s: Int) = "%02d:%02d".format(s / 2, s % 2 * 30)

fun slots(dir: Direction): List<Slot> = dir.trips.groupBy { weekday(it.start) to halfHour(it.start) }
    .map { (k, v) -> Slot(k.first, k.second, v.size, v.map { it.dur }.average()) }

/** Her hefte gunu ucun en tez ve en gec cixis vaxtinin ferqi (en azi 3 deqiqe). */
fun slotAdvice(dir: Direction): List<String> = slots(dir).filter { it.count >= MIN_SLOT }.groupBy { it.day }
    .mapNotNull { (day, x) ->
        if (x.size < 2) return@mapNotNull null
        val best = x.minByOrNull { it.dur }!!; val worst = x.maxByOrNull { it.dur }!!
        val diff = ((worst.dur - best.dur) / 60_000).toInt()
        if (diff < 3) null else diff to "${DAYS[day]}: ${slotName(best.slot)} çıxışı ${slotName(worst.slot)} çıxışından $diff dəq tezdir"
    }.sortedByDescending { it.first }.map { it.second }

/** kind: 0 gun, 1 hefte (bazar ertesinden), 2 ay. offset: 0 cari, -1 evvelki. */
fun period(kind: Int, offset: Int, now: Long): Pair<Long, Long> {
    val c = Calendar.getInstance().apply {
        timeInMillis = now
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }
    val field = when (kind) { 0 -> Calendar.DAY_OF_MONTH; 1 -> Calendar.WEEK_OF_YEAR; else -> Calendar.MONTH }
    if (kind == 1) c.add(Calendar.DAY_OF_MONTH, -weekday(now))
    if (kind == 2) c.set(Calendar.DAY_OF_MONTH, 1)
    c.add(field, offset)
    val from = c.timeInMillis
    c.add(field, 1)
    return from to c.timeInMillis
}

/**
 * names: istifadecinin yazdiqlari. "p:lat,lon" yer adi, "v:tripId" yol adi,
 * "h:tripId" gizledilen yol, "m:tripId" = "v:hedef" birlesdirilen yol.
 */
class RouteBook(list: List<RouteTrip> = emptyList(), private val names: Map<String, String> = emptyMap()) {
    val trips = list.sortedBy { it.start }
    val places = ArrayList<Place>()

    init {
        // saxlanmis yerler gedis olmasa da gorunur
        for ((k, v) in names.entries.sortedBy { it.key }) if (k.startsWith("p:")) {
            val at = k.substring(2).split(",").let { Pt(it[0].toDouble(), it[1].toDouble()) }
            places += Place(at, v, k, true)
        }
    }

    private fun place(p: Pt): Place = places.filter { d(it.at, p) <= 0.3 }.minByOrNull { d(it.at, p) }
        ?: Place(p, "Yer ${'A' + places.size % 26}", placeKey(p)).also { places += it }

    private val ends = trips.map { Triple(it, place(it.path.first()), place(it.path.last())) }

    val directions: List<Direction> = ends.filter { it.second !== it.third }.groupBy { it.second to it.third }.map { (k, v) ->
        val groups = ArrayList<ArrayList<RouteTrip>>()
        for ((t, _, _) in v) groups.firstOrNull { samePath(it[0].path, t.path) }?.add(t) ?: groups.add(arrayListOf(t))
        // istifadecinin birlesdirdiyi yollar bir qrupa yigilir
        val byKey = LinkedHashMap<String, ArrayList<RouteTrip>>()
        for (g in groups) byKey["v:${g[0].id}"] = ArrayList(g)
        fun target(key: String): String {
            var at = key
            val seen = HashSet<String>()
            while (seen.add(at)) at = names["m:" + at.substring(2)]?.takeIf { it in byKey } ?: break
            return at
        }
        val joined = byKey.keys.groupBy { target(it) }
        Direction(k.first, k.second, joined.entries.mapIndexed { i, (key, keys) ->
            Variant(names[key] ?: "Yol ${i + 1}", key, keys.flatMap { byKey.getValue(it) }.sortedBy { it.start },
                "h:" + key.substring(2) in names, keys.filter { it != key })
        })
    }.sortedByDescending { it.trips.size }

    /** Yolu silmek yox, gizletmek ve birlesdirmek ucun yazilan acarlar. */
    companion object {
        fun hideKey(road: String) = "h:" + road.substring(2)
        fun mergeKey(road: String) = "m:" + road.substring(2)
    }

    /** Bu yerde nece gedis baslayib ve ya bitib. */
    fun visits(p: Place) = ends.count { it.second === p || it.third === p }
}
