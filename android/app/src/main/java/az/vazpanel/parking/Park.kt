package az.vazpanel

import org.json.JSONObject

/** Masinin saxlandigi yer. weak: GPS tripin sonundan xeyli evvel itib (mes. yeralti parkinq). */
/** manual: istifadeci ozu teyin edib. cleared: istifadeci silib (kohne gedislerden geri qayitmasin). */
class Park(val lat: Double, val lon: Double, val at: Long, val weak: Boolean, val note: String = "",
    val manual: Boolean = false, val cleared: Boolean = false) {
    fun withNote(s: String) = Park(lat, lon, at, weak, s, manual, cleared)
    fun toJson(): String = JSONObject().put("lat", lat).put("lon", lon).put("at", at).put("weak", weak).put("note", note)
        .put("manual", manual).put("cleared", cleared).toString()
    val link get() = "https://maps.google.com/?q=$lat,$lon"

    /** Verilen noqteden masina: "≈350 m, şimal-şərq". */
    fun from(la: Double, lo: Double): String {
        val km = distKm(la, lo, lat, lon)
        if (km < 0.03) return "Yanındasınız"
        val far = if (km < 1) "${Math.round(km * 100) * 10} m" else String.format(java.util.Locale.US, "%.1f km", km)
        return "≈$far, ${dirName(bearing(la, lo, lat, lon))}"
    }

    companion object {
        fun fromJson(s: String): Park {
            val o = JSONObject(s)
            return Park(o.getDouble("lat"), o.getDouble("lon"), o.getLong("at"), o.optBoolean("weak"), o.optString("note"), o.optBoolean("manual"), o.optBoolean("cleared"))
        }

        /**
         * Yalniz oz masinla heqiqi surusun sonu: masinin axirinci defe suruldüyü yer ve vaxt.
         * "pv" olmayan kohne trip-lerde bu noqte yazilmayib, onlar ucun gedisin sonu goturulur.
         */
        fun of(t: Trip): Park? {
            if (t.taxi || t.demo) return null
            t.n["pT"]?.let { at -> return Park(t.n.getValue("pLat"), t.n.getValue("pLon"), at.toLong(), "pWeak" in t.n) }
            if ("pv" in t.n || t.lat1 == 0.0 || t.totalKm < 0.3) return null
            return Park(t.lat1, t.lon1, t.end.toLong(), t.end - t.lastT > 120_000)
        }

        /** Qalan trip-lere gore masinin yeri; eyni qeyddirse, istifadecinin yazdigi qeyd saxlanilir. */
        fun latest(trips: List<Trip>, old: Park?): Park? {
            val p = trips.filter { it.done }.mapNotNull { of(it) }.maxByOrNull { it.at }
            // elle yazilan (ve ya silinen) qeydi yalniz ondan sonraki surus evez edir
            if (old != null && old.manual) return if (p == null || old.at >= p.at) old else p
            if (p == null) return null
            return if (old != null && Math.abs(old.at - p.at) < 1000) p.withNote(old.note) else p
        }
    }
}
