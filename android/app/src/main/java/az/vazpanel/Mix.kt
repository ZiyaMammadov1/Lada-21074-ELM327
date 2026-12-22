package az.vazpanel

import kotlin.math.abs

// Yanacaq qarisigi: qisa + uzunmuddetli korreksiya. Yalniz isti muherrikde ve qapali dovrede olculur.
// Arti: qarisiq kasibdir (ECU benzin elave edir), menfi: zengindir.

const val MIX_WARN = 8.0
const val MIX_BAD = 12.0

class MixTrip(val start: Long, val idle: Double?, val load: Double?)

/** Bir gedisin bos gedis ve yuklenme uzre tipik korreksiyasi. */
fun tripMix(log: TripLog, start: Long): MixTrip {
    val idle = ArrayList<Double>(); val load = ArrayList<Double>()
    for (s in log.samples) {
        val st = s.v["st"] ?: continue
        if ((s.v["tmp"] ?: 0.0) <= 70 || s.v["cl"] != 1.0) continue
        val sum = st + (s.v["lt"] ?: 0.0)
        val rpm = s.v["rpm"] ?: continue
        if (rpm in 400.0..1100.0 && (s.v["spd"] ?: 0.0) < 3) idle += sum else if (rpm > 2000) load += sum
    }
    fun m(x: List<Double>) = if (x.size >= 15) median(x) else null
    return MixTrip(start, m(idle), m(load))
}

fun mixLevel(v: Double?) = when {
    v == null -> -1
    abs(v) >= MIX_BAD -> 2
    abs(v) >= MIX_WARN -> 1
    else -> 0
}

class MixVerdict(val level: Int, val title: String, val advice: List<String>)

/** Gedisler kohneden yeniye. Son 3 gedisin medianı: bir gedisdeki sicrayis xeberdarliq vermir. */
class MixHistory(val trips: List<MixTrip> = emptyList()) {
    private fun last3(x: List<Double>) = if (x.size >= 3) median(x.takeLast(3)) else null
    val idle = last3(trips.mapNotNull { it.idle })
    val load = last3(trips.mapNotNull { it.load })
    val counted = maxOf(trips.count { it.idle != null }, trips.count { it.load != null })

    val verdict: MixVerdict = run {
        val li = mixLevel(idle); val ll = mixLevel(load)
        val level = maxOf(li, ll)
        val lean = (li >= 1 && idle!! > 0) || (ll >= 1 && load!! > 0)
        val rich = (li >= 1 && idle!! < 0) || (ll >= 1 && load!! < 0)
        when {
            level < 0 -> MixVerdict(-1, "Toplanır ${minOf(counted, 3)}/3",
                listOf("İsti mühərriklə ən azı 3 gediş lazımdır."))
            level == 0 -> MixVerdict(0, "Normal", listOf("Qarışıq normal həddədir."))
            rich -> MixVerdict(level, "Qarışıq zəngindir",
                listOf("Axıdan forsunkanı yoxlayın.", "Benzin təzyiqini və temperatur sensorunu yoxlayın."))
            lean && li >= 1 && ll >= 1 -> MixVerdict(level, "Forsunka və ya hava sensoru",
                listOf("Forsunkaları təmizlətdirin.", "Hava sərfi sensorunu yoxlatdırın."))
            lean && li >= 1 && ll == 0 -> MixVerdict(level, "Hava sızması ehtimalı",
                listOf("Hava şlanqlarını yoxlayın.", "Kollektor contasını yoxlatdırın."))
            lean && ll >= 1 && li == 0 -> MixVerdict(level, "Benzin çatmır",
                listOf("Yanacaq filtrini və nasosu yoxlayın.", "Forsunkaları təmizlətdirin."))
            else -> MixVerdict(level, "Qarışıq kasıbdır",
                listOf("Hava sızmasını, yanacaq filtrini və forsunkaları yoxlayın."))
        }
    }
}
