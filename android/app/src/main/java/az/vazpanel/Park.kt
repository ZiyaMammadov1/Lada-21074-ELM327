package az.vazpanel

import org.json.JSONObject

/** Masinin saxlandigi yer. weak: GPS tripin sonundan xeyli evvel itib (mes. yeralti parkinq). */
class Park(val lat: Double, val lon: Double, val at: Long, val weak: Boolean, val note: String = "") {
    fun withNote(s: String) = Park(lat, lon, at, weak, s)
    fun toJson(): String = JSONObject().put("lat", lat).put("lon", lon).put("at", at).put("weak", weak).put("note", note).toString()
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
            return Park(o.getDouble("lat"), o.getDouble("lon"), o.getLong("at"), o.optBoolean("weak"), o.optString("note"))
        }

        /** Yalniz oz masinla heqiqi gedisin sonu. gpsAt: son GPS siqnalinin vaxti (0 = bilinmir). */
        fun of(t: Trip, gpsAt: Long): Park? {
            if (t.taxi || t.demo || t.lat1 == 0.0) return null
            val seen = if (gpsAt > 0) gpsAt else t.lastT.toLong()
            return Park(t.lat1, t.lon1, t.end.toLong(), t.end.toLong() - seen > 120_000)
        }
    }
}
