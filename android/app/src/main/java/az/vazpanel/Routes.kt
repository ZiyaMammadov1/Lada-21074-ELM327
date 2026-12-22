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
    return RouteTrip(t.id, t.start.toLong(), t.end - t.start, t.totalKm, if (gap) t.liters * t.totalKm / t.km else t.liters,
        t.idleMs, gap, path, t.taxi)
}

private fun covers(a: List<Pt>, b: List<Pt>) = a.count { p -> b.any { d(p, it) <= 0.2 } }.toDouble() / a.size
fun samePath(a: List<Pt>, b: List<Pt>) = minOf(covers(a, b), covers(b, a)) >= 0.75

fun placeKey(p: Pt) = "p:${p.lat},${p.lon}"

class Place(val at: Pt, val name: String, val key: String)
class Variant(val name: String, val key: String, val trips: List<RouteTrip>) {
    val dur = trips.map { it.dur }.average()
    /** null = bu yolda oz masinla gedis yoxdur. */
    val liters: Double? = trips.filter { !it.taxi }.let { own -> if (own.isEmpty()) null else own.map { it.liters }.average() }
    val km = trips.map { it.km }.average()
    val idle = trips.map { it.idle }.average()
    val approx = trips.any { it.approx }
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

/** names: istifadecinin verdiyi adlar ("p:lat,lon" yerler, "v:tripId" yollar). */
class RouteBook(list: List<RouteTrip> = emptyList(), private val names: Map<String, String> = emptyMap()) {
    val trips = list.sortedBy { it.start }
    private val places = ArrayList<Place>()

    private fun place(p: Pt): Place = places.firstOrNull { d(it.at, p) <= 0.3 } ?: run {
        val saved = names.entries.firstOrNull { (k, _) ->
            k.startsWith("p:") && k.substring(2).split(",").let { d(Pt(it[0].toDouble(), it[1].toDouble()), p) <= 0.3 }
        }
        Place(p, saved?.value ?: "Yer ${'A' + places.size % 26}", saved?.key ?: placeKey(p)).also { places += it }
    }

    private val ends = trips.map { Triple(it, place(it.path.first()), place(it.path.last())) }

    val directions: List<Direction> = ends.filter { it.second !== it.third }.groupBy { it.second to it.third }.map { (k, v) ->
        val groups = ArrayList<ArrayList<RouteTrip>>()
        for ((t, _, _) in v) groups.firstOrNull { samePath(it[0].path, t.path) }?.add(t) ?: groups.add(arrayListOf(t))
        Direction(k.first, k.second, groups.mapIndexed { i, g -> Variant(names["v:${g[0].id}"] ?: "Yol ${i + 1}", "v:${g[0].id}", g) })
    }.sortedByDescending { it.trips.size }

    fun label(t: RouteTrip): String {
        for (dir in directions) for (v in dir.variants) if (t in v.trips) return "${dir.name} · ${v.name}"
        return "Dövrə (başladığı yerə qayıdıb)"
    }
}

/** Avtomatik trip: muherrik isleyib masin terpenende baslayir, 5 deqiqe sakitlikden sonra biter. */
class AutoTrip {
    private var lastActive = 0L
    private var blocked = false

    /** Elle bitirilen trip muherrik sonene qeder yeniden baslamir. */
    fun stoppedByUser() { blocked = true }

    class Action(val start: Boolean, val endAt: Long = 0)

    /** running: null = ECU melumati yoxdur. */
    fun feed(running: Boolean?, moving: Boolean, active: Boolean, km: Double, now: Long): Action? {
        if (running == false) blocked = false
        if (running == true || moving) lastActive = now
        if (!active) return if (running == true && moving && !blocked) Action(true) else null
        if (lastActive == 0L) lastActive = now
        return if (km > 0.3 && now - lastActive >= STOP) Action(false, lastActive) else null
    }

    companion object { const val STOP = 5 * 60_000L }
}
