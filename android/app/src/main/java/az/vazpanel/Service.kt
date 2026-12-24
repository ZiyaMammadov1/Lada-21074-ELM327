package az.vazpanel

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.floor
import kotlin.math.max

// Servis xatirlatmalari. Esas menbe masinin odometridir; tetbiq yalniz iki yazi arasindaki yolu texmin edir.
// Butun km-ler "umumi" saxlanilir: odometr 99 999-dan sifira kecende 100 000 elave olunur.

const val SOON_KM = 500.0
private const val ROLL = 100_000.0
/** Tetbiqin texmini geri qala biler: hazirkidan bu qeder boyuk reqem yeni odometr sayilir. */
private const val AHEAD = 3000.0

/** counted: hemin anda tetbiqin oz saygaci. */
class OdoEntry(val km: Double, val at: Long, val counted: Double)
class ServiceItem(val id: String, var name: String, var interval: Double, var lastKm: Double? = null, var lastAt: Long = 0)
class Done(val name: String, val km: Double, val at: Long)

/** level: -1 daxil edilmeyib, 0 normal, 1 yaxinlasir, 2 vaxti kecib. */
class Due(val item: ServiceItem, val left: Double?, val level: Int)

class ServiceBook {
    var counted = 0.0
    val odo = ArrayList<OdoEntry>()
    val items = ArrayList<ServiceItem>()
    val history = ArrayList<Done>()

    init {
        for ((id, n, i) in listOf(Triple("oil", "Mühərrik yağı", 5000.0), Triple("oilf", "Yağ filtri", 5000.0),
            Triple("fuelf", "Benzin filtri", 5000.0), Triple("airf", "Hava filtri", 20000.0), Triple("plug", "Şamlar", 20000.0)))
            items += ServiceItem(id, n, i)
    }

    /** Odometr gostericisinin hansi "100 000"-de oldugu. */
    private fun base() = odo.lastOrNull()?.let { floor(it.km / ROLL) * ROLL } ?: 0.0

    fun totalOf(reading: Double): Double {
        val last = odo.lastOrNull() ?: return reading
        val t = base() + reading
        return if (last.km - t > ROLL / 2) t + ROLL else t
    }

    /** Subheli yazi ucun xeberdarliq metni (istifadeci tesdiqlese yene yazilir). */
    fun doubt(reading: Double): String? {
        val last = odo.lastOrNull() ?: return null
        val d = totalOf(reading) - last.km
        return when {
            d < 0 -> "Bu rəqəm əvvəlki yazıdan (${reading(last.km)}) kiçikdir. Əvvəlki yazı səhv idisə, təsdiq edin."
            d > 5000 -> "Əvvəlki yazıdan ${d.toInt()} km çoxdur. Rəqəm düzdürsə, təsdiq edin."
            else -> null
        }
    }

    fun reading(total: Double) = (total % ROLL).toInt()

    fun addOdo(reading: Double, now: Long) {
        val t = totalOf(reading)
        odo.removeAll { it.km > t }   // duzelis: sehv boyuk yazilar silinir
        odo += OdoEntry(t, now, counted)
        while (odo.size > 30) odo.removeAt(0)
    }

    /** Tetbiqin her 1 km-i nece real km-dir (1..10). */
    fun factor(): Double {
        var real = 0.0; var seen = 0.0
        for (i in max(1, odo.size - 5) until odo.size) {
            real += odo[i].km - odo[i - 1].km
            seen += odo[i].counted - odo[i - 1].counted
        }
        return if (seen >= 5) (real / seen).coerceIn(1.0, 10.0) else 1.0
    }

    /** Odometr yazilarindan gundelik orta yol; en azi 3 gunluk araliq lazimdir. */
    fun daily(): Double? {
        val last = odo.lastOrNull() ?: return null
        val first = odo.firstOrNull { last.at - it.at <= 90 * DAY } ?: return null
        val days = (last.at - first.at) / DAY.toDouble()
        return if (days >= 3) (last.km - first.km) / days else null
    }

    /** Son yazidan sonra texmin edilen yol: iki hesabdan boyuyu (yagi tez deyismek gecden yaxsidir). */
    fun estimated(now: Long): Double {
        val last = odo.lastOrNull() ?: return 0.0
        val byCount = max(0.0, counted - last.counted) * factor()
        val byDays = (daily() ?: 0.0) * max(0L, now - last.at) / DAY
        return max(byCount, byDays)
    }

    fun current(now: Long): Double? = odo.lastOrNull()?.let { it.km + estimated(now) }

    fun due(now: Long): List<Due> {
        val cur = current(now)
        return items.map {
            val l = it.lastKm
            if (cur == null || l == null) Due(it, null, -1) else {
                val left = l + it.interval - cur
                Due(it, left, if (left <= 0) 2 else if (left <= SOON_KM) 1 else 0)
            }
        }
    }

    /** Detalin deyisildiyi odometr gostericisi -> umumi km. null = hazirki gostericiden boyukdur. */
    fun pastTotal(reading: Double, now: Long): Double? {
        val cur = current(now) ?: return null
        var t = base() + reading
        if (cur - t > ROLL / 2) t += ROLL
        if (t > cur + AHEAD) t -= ROLL
        return if (t >= 0) t else null
    }

    /** Deyisiklik yazir. Reqem texminden boyukdurse, hem de odometr yazisi kimi qebul edilir. */
    fun recordDone(id: String, reading: Double, now: Long): Boolean {
        val cur = current(now) ?: return false
        val km = pastTotal(reading, now) ?: return false
        if (km > cur) addOdo(reading, now)
        markDone(id, km, now)
        return true
    }

    fun markDone(id: String, km: Double, now: Long) {
        val i = items.firstOrNull { it.id == id } ?: return
        i.lastKm = km; i.lastAt = now
        history.add(0, Done(i.name, km, now))
    }

    fun toJson(): String = JSONObject().apply {
        put("counted", counted)
        put("odo", JSONArray().also { a -> for (e in odo) a.put(JSONObject().put("km", e.km).put("at", e.at).put("c", e.counted)) })
        put("items", JSONArray().also { a ->
            for (i in items) a.put(JSONObject().put("id", i.id).put("name", i.name).put("int", i.interval).put("at", i.lastAt)
                .also { o -> i.lastKm?.let { o.put("km", it) } })
        })
        put("hist", JSONArray().also { a -> for (d in history) a.put(JSONObject().put("name", d.name).put("km", d.km).put("at", d.at)) })
    }.toString()

    companion object {
        private const val DAY = 86_400_000L

        fun fromJson(s: String): ServiceBook {
            val o = JSONObject(s)
            val b = ServiceBook()
            b.counted = o.optDouble("counted", 0.0)
            fun each(k: String, f: (JSONObject) -> Unit) { val a = o.optJSONArray(k) ?: return; for (i in 0 until a.length()) f(a.getJSONObject(i)) }
            each("odo") { b.odo += OdoEntry(it.getDouble("km"), it.getLong("at"), it.getDouble("c")) }
            if (o.has("items")) b.items.clear()
            each("items") {
                b.items += ServiceItem(it.getString("id"), it.getString("name"), it.getDouble("int"),
                    if (it.has("km")) it.getDouble("km") else null, it.optLong("at"))
            }
            each("hist") { b.history += Done(it.getString("name"), it.getDouble("km"), it.getLong("at")) }
            return b
        }
    }
}

/** Tetbiqin oz km saygaci: OBD sureti + trip-de GPS ile doldurulan bosluqlar. */
class KmCounter {
    private var at = 0L
    private var gapId: String? = null
    private var gap = 0.0

    fun feed(s: Snap, trip: Trip?): Double {
        var km = 0.0
        val v = if (s.ecu == Link.OK) s.values["0D"] else null
        if (v != null && !s.demo) {
            val dt = s.spdAt - at
            if (at > 0 && dt in 1..8000) km += v * dt / 3.6e6
            at = s.spdAt
        }
        if (trip != null && !trip.demo && !trip.taxi) {
            if (trip.id == gapId && trip.gapKm > gap) km += trip.gapKm - gap
            gapId = trip.id; gap = trip.gapKm
        }
        return km
    }
}
