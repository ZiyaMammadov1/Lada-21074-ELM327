package az.vazpanel

// Bolunmus gedisin iki hissesini bir trip edir. Aradaki vaxt fasile sayilir.

/** Birlesdirmek ucun iki hisse arasinda en cox fasile. */
const val MERGE_GAP = 3 * 3_600_000L

private val SUMS = listOf("km", "gapKm", "gpsKm", "liters", "dataMs", "idleMs", "lostMs", "lostN", "hiRpmMs", "coldMs", "fastMs", "acc", "brk", "pausedMs")
private val MAXS = listOf("maxSpd", "maxRpm", "maxTemp")

/** Keciclmis trip-lerden tripden evvel biten, yaxin vaxtli en sonuncusu. */
fun previousOf(t: Trip, list: List<Trip>) = list
    .filter { it.id != t.id && it.done && it.demo == t.demo && it.taxi == t.taxi && it.start < t.start && t.start - it.end <= MERGE_GAP }
    .maxByOrNull { it.start }

/** Nəticə a-nin id-si ile yazilir; ikinci qiymet yeni jsonl setirleridir. */
fun mergeTrips(a: Trip, la: TripLog, b: Trip, lb: TripLog): Pair<Trip, List<String>> {
    val t = Trip.fromJson(a.toJson())
    for (k in SUMS) t.n[k] = (a.n[k] ?: 0.0) + (b.n[k] ?: 0.0)
    for (k in MAXS) t.n[k] = maxOf(a.n[k] ?: 0.0, b.n[k] ?: 0.0)
    t.pausedMs += maxOf(0.0, b.start - a.end)
    t.end = b.end; t.lastT = b.lastT
    if (t.lat0 == 0.0) { t.lat0 = b.lat0; t.lon0 = b.lon0 }
    if (b.lat1 != 0.0) { t.lat1 = b.lat1; t.lon1 = b.lon1 }
    // masinin son surulduyu yer: ikinci hisseden
    if ("pv" !in b.n) { t.n.remove("pv"); t.n.remove("pT") }
    else if ("pT" in b.n) {
        for (k in listOf("pLat", "pLon", "pT")) t.n[k] = b.n.getValue(k)
        if ("pWeak" in b.n) t.n["pWeak"] = 1.0 else t.n.remove("pWeak")
    }
    if (!a.custom && b.custom) { t.custom = true; t.name = b.name }
    if (!t.custom) t.name = tripName(t)
    t.score = if (t.taxi) 0.0 else scoreTrip(t).total ?: 0.0

    val rows = ArrayList<Pair<Long, String>>()
    for (s in la.samples) rows += s.t to sampleLine(s.t, s.v)
    for (e in la.events) if (e.type != Ev.END) rows += e.t to eventLine(e)
    rows += a.end.toLong() to eventLine(TripEvent(a.end.toLong(), Ev.PAUSE, "Fasilə"))
    rows += b.start.toLong() to eventLine(TripEvent(b.start.toLong(), Ev.PLAY, "Davam edildi"))
    rows += b.start.toLong() to sampleLine(b.start.toLong(), mapOf("km" to a.totalKm, "l" to a.liters))
    // ikinci hissenin mesafe ve yanacaq saygaci sifirdan baslayir: birincinin ustune gelir
    for (s in lb.samples) {
        val v = HashMap(s.v)
        v["km"]?.let { v["km"] = it + a.totalKm }
        v["l"]?.let { v["l"] = it + a.liters }
        rows += s.t to sampleLine(s.t, v)
    }
    for (e in lb.events) if (e.type != Ev.START) rows += e.t to eventLine(e)
    return t to rows.sortedBy { it.first }.map { it.second }
}
