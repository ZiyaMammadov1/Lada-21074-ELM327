package az.vazpanel

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** Gedisler ve Analiz ucun ortaq filtr: dovr, hefte gunu, cixis saati. */
class TripFilter {
    val periods = listOf("Hamısı", "Gün", "Həftə", "Ay")
    val dayparts = listOf("Bütün saatlar", "12:00-dək", "12:00-dan sonra")
    var period = 0
    var offset = 0
    /** 0 = bazar ertesi; bos = butun gunler. */
    val days = HashSet<Int>()
    var daypart = 0

    val count get() = listOf(period != 0, days.isNotEmpty(), daypart != 0).count { it }

    fun choose(i: Int) { period = i; offset = 0 }
    fun reset() { period = 0; offset = 0; days.clear(); daypart = 0 }

    /** Secilmis gunun, heftenin ve ya ayin tarixi. */
    fun title(): String {
        if (period == 0) return ""
        val (from, to) = period(period - 1, offset, System.currentTimeMillis())
        val f = SimpleDateFormat(if (period == 3) "MM.yyyy" else "dd.MM", Locale.US)
        return if (period == 2) "${f.format(Date(from))} – ${f.format(Date(to - 1))}" else f.format(Date(from))
    }

    fun text(): String {
        val parts = ArrayList<String>()
        if (period != 0) parts += "${periods[period]} ${title()}"
        if (days.isNotEmpty()) parts += days.sorted().joinToString(", ") { DAYS[it] }
        if (daypart != 0) parts += dayparts[daypart]
        return if (parts.isEmpty()) "Bütün trip-lər" else parts.joinToString(" · ")
    }

    fun apply(list: List<Trip>): List<Trip> {
        val range = if (period == 0) null else period(period - 1, offset, System.currentTimeMillis())
        return list.filter {
            val at = it.start.toLong()
            (range == null || (at >= range.first && at < range.second)) && (days.isEmpty() || weekday(at) in days) &&
                (daypart == 0 || (minuteOfDay(at) < 720) == (daypart == 1))
        }
    }
}

fun minuteOfDay(t: Long) = Calendar.getInstance().apply { timeInMillis = t }.let { it.get(Calendar.HOUR_OF_DAY) * 60 + it.get(Calendar.MINUTE) + it.get(Calendar.SECOND) / 60.0 }
fun hm(min: Double): String { val m = min.toInt(); return String.format(Locale.US, "%02d:%02d", m / 60 % 24, m % 60) }
fun hm(t: Long) = hm(minuteOfDay(t))
fun flowCol(f: Flow) = when (f) { Flow.FREE -> Pal.green; Flow.SLOW -> Pal.yellow; Flow.JAM -> Pal.red; Flow.PAUSE -> Pal.purple; else -> Pal.dim }
