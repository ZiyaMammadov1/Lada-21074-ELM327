package az.vazpanel

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.tan

/** Web Mercator: z yaxinlasdirmasinda dunya pikseli (bir xerite parcasi 256 piksel). */
fun mercX(lon: Double, z: Int) = (lon + 180) / 360 * 256.0 * (1 shl z)
fun mercY(lat: Double, z: Int): Double {
    val r = lat.coerceIn(-85.0, 85.0) * PI / 180
    return (1 - ln(tan(r) + 1 / cos(r)) / PI) / 2 * 256.0 * (1 shl z)
}

/**
 * OpenStreetMap xerite parcalari. Telefonda saxlanilir, bir defe yuklenen yer internetsiz de gorunur.
 * Yalniz ekranda gorunen parcalar istenilir (OSM-in istifade qaydasi).
 */
class TileLoader(private val dir: File, private val ready: () -> Unit) {
    private val mem = object : LruCache<String, Bitmap>(64) {}
    private val busy = HashSet<String>()
    private val failed = HashMap<String, Long>()
    private val ex = Executors.newFixedThreadPool(2)
    private val main = Handler(Looper.getMainLooper())

    /** null = hele yoxdur; hazir olanda ready() cagirilir. Yalniz esas axindan. */
    fun get(z: Int, x: Int, y: Int): Bitmap? {
        val key = "$z-$x-$y"
        mem.get(key)?.let { return it }
        val now = System.currentTimeMillis()
        if (now - (failed[key] ?: 0) < 30_000 || !busy.add(key)) return null
        ex.execute {
            val bmp = try { load(z, x, y, key) } catch (_: Exception) { null }
            main.post {
                busy.remove(key)
                if (bmp == null) failed[key] = System.currentTimeMillis() else { mem.put(key, bmp); ready() }
            }
        }
        return null
    }

    private fun load(z: Int, x: Int, y: Int, key: String): Bitmap? {
        val f = File(dir, "$key.png")
        if (f.exists()) BitmapFactory.decodeFile(f.path)?.let { return it }
        val c = URL("https://tile.openstreetmap.org/$z/$x/$y.png").openConnection() as HttpURLConnection
        c.setRequestProperty("User-Agent", "VAZPanel/0.24 (Android)")
        c.connectTimeout = 8000; c.readTimeout = 8000
        try {
            if (c.responseCode != 200) return null
            val bytes = c.inputStream.use { it.readBytes() }
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
            dir.mkdirs(); f.writeBytes(bytes)
            return bmp
        } finally { c.disconnect() }
    }
}
