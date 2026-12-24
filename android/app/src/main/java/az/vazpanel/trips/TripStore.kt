package az.vazpanel

import java.io.File
import java.util.concurrent.Executors

/**
 * Trip fayllari. Her trip iki fayldir:
 *   trip_X.jsonl - saniyelik deyerler ve hadiseler (sona elave olunur)
 *   trip_X.json  - yekun (siyahi yalniz bunu oxuyur)
 * Fayl emeliyyatlari ayrica axinda, ardicil gedir.
 */
class TripStore(@Volatile var dir: File, private val onError: (String) -> Unit) : TripRecorder.Sink {
    private val ex = Executors.newSingleThreadExecutor()

    fun run(job: () -> Unit) {
        ex.execute { try { job() } catch (e: Exception) { onError(e.message ?: e.javaClass.simpleName) } }
    }

    private fun log(id: String) = File(dir, "$id.jsonl")
    private fun sum(id: String) = File(dir, "$id.json")

    override fun line(id: String, line: String) = run { dir.mkdirs(); log(id).appendText(line + "\n") }

    override fun summary(t: Trip) {
        val js = t.toJson()   // reqemler esas axinda deyisir, ona gore metn indi hazirlanir
        run { write(t.id, js) }
    }

    private fun write(id: String, js: String) {
        dir.mkdirs()
        val tmp = File(dir, "$id.tmp")
        tmp.writeText(js)
        if (!tmp.renameTo(sum(id))) { sum(id).writeText(js); tmp.delete() }
    }

    /** Yeniden kohneye. Yalniz run{} icinden cagirilmalidir. */
    fun list(): List<Trip> = (dir.listFiles { f -> f.name.startsWith("trip_") && f.name.endsWith(".json") } ?: emptyArray())
        .mapNotNull { try { Trip.fromJson(it.readText()) } catch (_: Exception) { null } }
        .sortedByDescending { it.start }

    fun load(id: String): TripLog = if (log(id).exists()) log(id).useLines { parseLog(it) } else TripLog(emptyList(), emptyList())

    private fun bookFile() = File(dir, "service.json")

    /** Yalniz run{} icinden. Oxunmayan fayl ustunden yazilmasin deye kenara qoyulur. */
    fun loadBook(): ServiceBook {
        val f = bookFile()
        if (!f.exists()) return ServiceBook()
        return try { ServiceBook.fromJson(f.readText()) } catch (_: Exception) {
            f.copyTo(File(dir, "service.bad"), overwrite = true); ServiceBook()
        }
    }

    fun saveBook(b: ServiceBook) {
        val js = b.toJson()
        run {
            dir.mkdirs()
            val tmp = File(dir, "service.tmp")
            tmp.writeText(js)
            if (!tmp.renameTo(bookFile())) { bookFile().writeText(js); tmp.delete() }
        }
    }

    private fun namesFile() = File(dir, "places.json")

    /** Yer ve yol adlari. Yalniz run{} icinden. */
    fun loadNames(): HashMap<String, String> {
        val m = HashMap<String, String>()
        val f = namesFile()
        if (f.exists()) try {
            val o = org.json.JSONObject(f.readText())
            for (k in o.keys()) m[k] = o.getString(k)
        } catch (_: Exception) {}
        return m
    }

    fun saveName(changes: Map<String, String>) = run {
        val m = loadNames()
        for ((k, v) in changes) if (v.isBlank()) m.remove(k) else m[k] = v
        dir.mkdirs()
        namesFile().writeText(org.json.JSONObject(m as Map<*, *>).toString())
    }

    private fun parkFile() = File(dir, "park.json")

    /** Yalniz run{} icinden. */
    fun loadPark(): Park? = try { if (parkFile().exists()) Park.fromJson(parkFile().readText()) else null } catch (_: Exception) { null }

    fun savePark(p: Park) {
        val js = p.toJson()
        run { dir.mkdirs(); parkFile().writeText(js) }
    }

    fun clearPark() = run { parkFile().delete() }

    /** b hissesi a-ya qosulur ve silinir. Yalniz run{} icinden. */
    fun merge(a: Trip, b: Trip) {
        val (t, lines) = mergeTrips(a, load(a.id), b, load(b.id))
        val tmp = File(dir, "${a.id}.tmp")
        tmp.writeText(lines.joinToString("\n", postfix = "\n"))
        if (!tmp.renameTo(log(a.id))) { log(a.id).writeText(tmp.readText()); tmp.delete() }
        write(t.id, t.toJson())
        delete(b.id)
    }

    fun delete(id: String) { log(id).delete(); sum(id).delete() }

    /** Kohne qovluqdaki trip-leri cari qovluga kocurur; menbe yalniz kocurme alinandan sonra silinir. */
    fun moveFrom(old: File) {
        if (old == dir) return
        val files = old.listFiles { f -> f.name.startsWith("trip_") || f.name == "service.json" || f.name == "places.json" || f.name == "park.json" } ?: return
        dir.mkdirs()
        for (f in files) {
            val to = File(dir, f.name)
            if (!to.exists()) f.copyTo(to)
            if (to.length() >= f.length()) f.delete()
        }
    }
}
