package az.vazpanel

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import android.os.Handler
import android.os.Looper
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

enum class Link { NO, TRYING, OK }

/** OBD Mode 01 parametri. calc cavab baytlarindan (A, B, ...) deyeri hesablayir. */
class Pid(val id: String, val name: String, val dp: Int, val fast: Boolean, val calc: (IntArray) -> Double)

val PIDS = listOf(
    Pid("0C", "Dövr sayı", 0, true) { (it[0] * 256 + it[1]) / 4.0 },
    Pid("0D", "Sürət", 0, true) { it[0].toDouble() },
    Pid("11", "Drossel", 0, true) { it[0] * 100.0 / 255 },
    Pid("04", "Yüklənmə", 0, false) { it[0] * 100.0 / 255 },
    Pid("10", "Hava sərfi", 1, true) { (it[0] * 256 + it[1]) / 100.0 },
    Pid("14", "Lyambda 1", 2, true) { it[0] / 200.0 },
    Pid("05", "Mühərrik temperaturu", 0, false) { it[0] - 40.0 },
    Pid("15", "Lyambda 2", 2, false) { it[0] / 200.0 },
    Pid("0E", "Alovlanma bucağı", 1, false) { it[0] / 2.0 - 64 },
    Pid("06", "Qısamüddətli korr.", 1, false) { (it[0] - 128) * 100.0 / 128 },
    Pid("07", "Uzunmüddətli korr.", 1, false) { (it[0] - 128) * 100.0 / 128 },
    Pid("0F", "Daxil olan hava", 0, false) { it[0] - 40.0 },
    Pid("1F", "İşləmə vaxtı", 0, false) { (it[0] * 256 + it[1]).toDouble() },
    Pid("21", "MIL yanarkən yol", 0, false) { (it[0] * 256 + it[1]).toDouble() },
)

/** Konsol setrinin novu: reng buna gore secilir. */
enum class LK { HEAD, INFO, CMD, RESP, OK, WARN, ERR }

class CLine(val t: Float, val kind: LK, val text: String)

/** Qosulma merhelesinin veziyyeti: Bluetooth, Adapter, Protokol, ECU. */
enum class St { WAIT, RUN, OK, ERR }

data class Snap(
    val phone: Link = Link.NO,
    val ecu: Link = Link.NO,
    val device: String = "",
    val elm: String = "",
    val proto: String = "",
    val ecuId: List<String> = emptyList(),
    val supported: String = "",
    val mil: Boolean? = null,
    val dtcs: List<String> = emptyList(),
    val values: Map<String, Double> = emptyMap(),
    val fuelSys: String? = null,
    val volt: String? = null,
    val cycleMs: Long = 0,
    val lastPid: String = "",
    /** Suret ve hava serfinin son ugurlu oxunma vaxti: trip kohne deyeri tekrar saymasin. */
    val spdAt: Long = 0,
    val mafAt: Long = 0,
    /** Yalniz demoda: saxta GPS. */
    val fix: Fix? = null,
    val demo: Boolean = false,
    /** Qosulma konsolu: son setirler ve indiye qeder yazilan setirlerin umumi sayi. */
    val console: List<CLine> = emptyList(),
    val conTotal: Int = 0,
    val stages: List<St> = List(4) { St.WAIT },
    /** 0 qosulur, 1 xeta (yeniden cehd), 2 qosuldu */
    val conState: Int = 0,
)

/** Cavabda prefix-den sonra gelen hex baytlari qaytarir ("41 0C 1A F8" -> [0x1A, 0xF8]). */
fun bytesAfter(resp: String, prefix: String): IntArray? {
    val r = resp.replace(" ", "").uppercase()
    val i = r.indexOf(prefix)
    if (i < 0) return null
    val h = r.substring(i + prefix.length).takeWhile { it.isDigit() || it in 'A'..'F' }
    return IntArray(h.length / 2) { h.substring(it * 2, it * 2 + 2).toInt(16) }
}

fun ascii(b: IntArray) = b.filter { it in 32..126 }.map { it.toChar() }.joinToString("").replace(Regex("\\s+"), " ").trim()

fun protoName(n: String) = when (n) {
    "1" -> "SAE J1850 PWM"
    "2" -> "SAE J1850 VPW"
    "3" -> "ISO 9141-2"
    "4" -> "ISO 14230-4 KWP (5 baud)"
    "5" -> "ISO 14230-4 KWP (fast)"
    "6", "7", "8", "9" -> "ISO 15765-4 CAN"
    else -> "protokol $n"
}

fun fuelSystem(a: Int) = when (a) {
    1 -> "açıq dövrə: soyuq mühərrik"
    2 -> "qapalı dövrə: lyambda"
    4 -> "açıq dövrə: yüklənmə"
    8 -> "açıq dövrə: nasazlıq"
    16 -> "qapalı dövrə, nasazlıq var"
    else -> "kod $a"
}

abstract class Source(private val onSnap: (Snap) -> Unit) : Thread() {
    @Volatile protected var running = true
    private val main = Handler(Looper.getMainLooper())
    protected var s = Snap()
    private val t0 = System.currentTimeMillis()
    private val lines = ArrayList<CLine>()
    private var total = 0

    protected fun post() { val x = s; main.post { if (running) onSnap(x) } }

    /** Konsola setir yazir. */
    protected fun con(kind: LK, text: String) {
        lines += CLine((System.currentTimeMillis() - t0) / 1000f, kind, text)
        total++
        while (lines.size > 120) lines.removeAt(0)
        s = s.copy(console = ArrayList(lines), conTotal = total); post()
    }

    /** Merhelenin veziyyetini deyisir (state verilerse umumi status da deyisir). */
    protected fun stage(i: Int, st: St, state: Int? = null) {
        val l = s.stages.toMutableList(); l[i] = st
        s = s.copy(stages = l, conState = state ?: s.conState); post()
    }

    open fun stopSource() { running = false; interrupt() }
}

/** Real ELM327 adapteri (Bluetooth SPP). Yalniz OXUYUR. */
@SuppressLint("MissingPermission")
class ElmSource(private val dev: BluetoothDevice, onSnap: (Snap) -> Unit) : Source(onSnap) {
    @Volatile private var sock: BluetoothSocket? = null
    private lateinit var ins: InputStream
    private lateinit var out: OutputStream

    init { s = Snap(device = dev.name ?: dev.address) }

    override fun stopSource() {
        super.stopSource()
        try { sock?.close() } catch (_: Exception) {}
    }

    /** Ucuz klonlar ucun 3 ferqli qosulma usulu sinanir. */
    private fun connectSocket(): BluetoothSocket {
        val uuid = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
        val ways = listOf<Pair<String, () -> BluetoothSocket>>(
            "standart" to { dev.createRfcommSocketToServiceRecord(uuid) },
            "şifrəsiz" to { dev.createInsecureRfcommSocketToServiceRecord(uuid) },
            "kanal 1" to { dev.javaClass.getMethod("createRfcommSocket", Int::class.javaPrimitiveType).invoke(dev, 1) as BluetoothSocket },
        )
        var last: Exception = IOException("qoşulma alınmadı")
        for ((name, w) in ways) {
            var so: BluetoothSocket? = null
            con(LK.INFO, "RFCOMM kanalı açılır ($name üsul)...")
            try {
                so = w(); so.connect(); return so
            } catch (e: Exception) {
                last = e
                try { so?.close() } catch (_: Exception) {}
                con(LK.ERR, "  alınmadı: ${e.message ?: e.javaClass.simpleName}")
            }
        }
        throw last
    }

    private fun cmd(c: String, timeout: Long = 3000): String {
        while (ins.available() > 0) ins.read()
        out.write((c + "\r").toByteArray()); out.flush()
        val sb = StringBuilder()
        val t0 = System.currentTimeMillis()
        while (System.currentTimeMillis() - t0 < timeout) {
            if (ins.available() > 0) {
                val ch = ins.read()
                if (ch < 0) throw IOException("bağlantı kəsildi")
                if (ch == '>'.code) break
                sb.append(ch.toChar())
            } else Thread.sleep(5)
        }
        return sb.toString().replace('\r', ' ').replace('\n', ' ').replace(Regex("\\s+"), " ").trim()
    }

    /** Emri gonderir ve hem emri, hem cavabi konsola yazir. */
    private fun cmdL(c: String, desc: String = "", timeout: Long = 3000): String {
        con(LK.CMD, "> " + c.padEnd(14) + desc)
        val r = cmd(c, timeout)
        con(LK.RESP, "< " + r.ifBlank { "(cavab yoxdur)" }.take(70))
        return r
    }

    private fun failRunning() {
        s = s.copy(stages = s.stages.map { if (it == St.RUN) St.ERR else it }, conState = 1); post()
    }

    override fun run() {
        while (running) {
            try {
                s = s.copy(phone = Link.TRYING, ecu = Link.NO, stages = List(4) { St.WAIT })
                con(LK.HEAD, "Bluetooth yoxlanılır...")
                stage(0, St.RUN)
                con(LK.INFO, "Cihaz: ${s.device}  ${dev.address}")
                val so = connectSocket()
                sock = so; ins = so.inputStream; out = so.outputStream
                con(LK.OK, "[Telefon ↔ ELM327] OK · RFCOMM kanalı açıqdır")
                stage(0, St.OK); stage(1, St.RUN)
                con(LK.HEAD, "ELM327 hazırlanır...")
                cmdL("ATZ", "sıfırlama", 4000)
                for (c in listOf("ATE0", "ATL0", "ATS0", "ATH0", "ATAT2")) cmdL(c)
                val elm = cmdL("ATI", "versiya")
                val v = cmdL("ATRV", "gərginlik")
                s = s.copy(phone = Link.OK, elm = elm, volt = v)
                con(LK.OK, "Adapter hazırdır: $elm · $v")
                stage(1, St.OK)
                session()
            } catch (e: Exception) {
                if (!running) break
                con(LK.ERR, "Xəta: ${e.message ?: e.javaClass.simpleName}")
                failRunning()
            } finally {
                try { sock?.close() } catch (_: Exception) {}
            }
            if (!running) break
            s = s.copy(phone = Link.NO, ecu = Link.NO, conState = 1)
            con(LK.WARN, "3 san sonra yenidən qoşulur...")
            try { Thread.sleep(3000) } catch (_: InterruptedException) { break }
        }
    }

    private fun session() {
        s = s.copy(ecu = Link.TRYING); stage(2, St.RUN, 0)
        var attempt = 0
        var pn = ""
        while (running && pn.isEmpty()) {
            attempt++
            con(LK.HEAD, "Protokol axtarılır (cəhd $attempt)...")
            for ((p, nm) in listOf("0" to "avtomatik", "5" to "KWP fast", "4" to "KWP 5 baud", "3" to "ISO 9141")) {
                cmd("ATSP$p")
                val r = cmd("0100", 10000)
                if (bytesAfter(r, "4100") != null) {
                    pn = cmd("ATDPN").replace("A", "").trim()
                    con(LK.OK, "  ATSP$p → ${protoName(pn)} tapıldı")
                    break
                }
                con(LK.ERR, "  ATSP$p ${nm.padEnd(11)} ${r.ifBlank { "cavab yoxdur" }.take(40)}")
            }
            if (pn.isEmpty()) {
                s = s.copy(ecu = Link.NO); stage(2, St.ERR, 1)
                con(LK.WARN, "[ELM327 ↔ Maşın] YOX · açar ON-dadır? 5 san sonra yenidən")
                Thread.sleep(5000)
                s = s.copy(ecu = Link.TRYING); stage(2, St.RUN, 0)
            }
        }
        if (!running) return
        val proto = protoName(pn)
        con(LK.OK, "[ELM327 ↔ Maşın] OK · protokol: $proto")
        stage(2, St.OK); stage(3, St.RUN)

        val sup = mutableListOf<String>()
        for (b in listOf(0x00, 0x20, 0x40)) {
            val c = "01%02X".format(b)
            val r = if (b == 0) cmdL(c, "dəstəklənən PID-lər", 2000) else cmd(c, 2000)
            val bb = bytesAfter(r, "41%02X".format(b)) ?: continue
            if (bb.size < 4) continue
            val bits = (bb[0].toLong() shl 24) or (bb[1].toLong() shl 16) or (bb[2].toLong() shl 8) or bb[3].toLong()
            for (i in 0 until 32) if ((bits and (1L shl (31 - i))) != 0L) sup += "%02X".format(b + i + 1)
        }
        con(LK.INFO, "PID: " + sup.joinToString(" ").ifBlank { "bilinmir" })

        // ECU identifikasiyasi: OBD Mode 09, sonra VAZ KWP2000 1A 80 (yalniz oxuma)
        val ids = mutableListOf<String>()
        val vin = bytesAfter(cmdL("0902", "VIN", 2000), "4902")?.let { ascii(it) }
        if (vin != null && vin.length >= 10) ids += "VIN: $vin" else con(LK.WARN, "  VIN alınmadı: ECU vermir")
        bytesAfter(cmdL("090A", "ECU adı", 2000), "490A")?.let { val a = ascii(it); if (a.length >= 4) ids += "Ad: $a" }
        if (pn == "4" || pn == "5") {
            cmd("ATSH8110F1")
            bytesAfter(cmdL("1A80", "VAZ identifikasiya", 3000), "5A80")?.let { val a = ascii(it); if (a.length >= 4) ids += a }
            cmd("ATSHC133F1")
        }

        s = s.copy(
            proto = proto,
            supported = if (sup.isEmpty()) "bilinmir" else sup.joinToString(" "),
            ecuId = ids.ifEmpty { listOf("identifikasiya alınmadı") },
        )
        readDtc(true)
        s = s.copy(ecu = Link.OK); stage(3, St.OK, 2)
        con(LK.OK, "Hazırdır · canlı məlumat axını başladı")

        val use = if (sup.isEmpty()) PIDS else PIDS.filter { it.id in sup }
        val fast = use.filter { it.fast }
        val slow = use.filter { !it.fast }
        val pollFuel = sup.isEmpty() || "03" in sup
        val vals = HashMap<String, Double>()
        var k = 0; var fail = 0; var tV = 0L; var tD = System.currentTimeMillis()

        while (running && fail < 3) {
            val t0 = System.currentTimeMillis()
            var okCount = 0
            for (p in fast) if (q(p, vals)) okCount++
            var last = ""
            if (slow.isNotEmpty()) { val sp = slow[k % slow.size]; last = sp.id; if (q(sp, vals)) okCount++ }
            if (pollFuel && k % 10 == 0) {
                bytesAfter(cmd("0103", 1000), "4103")?.firstOrNull()?.let { s = s.copy(fuelSys = fuelSystem(it)) }
            }
            k++
            if (t0 - tV > 2000) { s = s.copy(volt = cmd("ATRV")); tV = t0 }
            if (t0 - tD > 15000) { readDtc(false); tD = t0 }
            fail = if (okCount > 0) 0 else fail + 1
            s = s.copy(values = HashMap(vals), spdAt = spdAt, mafAt = mafAt, lastPid = last, cycleMs = System.currentTimeMillis() - t0); post()
            if (k == 1) con(LK.INFO, "İlk dövr: ${s.cycleMs} ms")
            val left = 100 - (System.currentTimeMillis() - t0)
            if (left > 0) Thread.sleep(left)
        }
        s = s.copy(ecu = Link.NO)
        if (running) { con(LK.ERR, "ECU ilə əlaqə itdi"); stage(3, St.ERR, 1) }
    }

    /** "1" sonlugu: ELM ilk cavabdan sonra gozlemeden qaytarir (suretlendirir). */
    private var oneReply = true
    private var spdAt = 0L
    private var mafAt = 0L

    private fun q(p: Pid, vals: HashMap<String, Double>): Boolean {
        var r = cmd("01" + p.id + (if (oneReply) "1" else ""), 800)
        if (oneReply && r.contains("?")) { oneReply = false; r = cmd("01" + p.id, 1000) }
        val b = bytesAfter(r, "41" + p.id)
        val v = try { b?.let { p.calc(it) } } catch (_: Exception) { null }
        if (v != null) {
            vals[p.id] = v
            val now = System.currentTimeMillis()
            if (p.id == "0D") spdAt = now else if (p.id == "10") mafAt = now
        }
        return v != null
    }

    private fun readDtc(verbose: Boolean) {
        val r1 = if (verbose) cmdL("0101", "MIL və xəta statusu", 1500) else cmd("0101", 1500)
        bytesAfter(r1, "4101")?.firstOrNull()?.let { s = s.copy(mil = (it and 0x80) != 0) }
        val r2 = if (verbose) cmdL("03", "xəta kodları", 2000) else cmd("03", 2000)
        val b = bytesAfter(r2, "43")
        if (b != null) {
            val list = mutableListOf<String>()
            var i = 0
            while (i + 1 < b.size) {
                val b1 = b[i]; val b2 = b[i + 1]; i += 2
                if (b1 == 0 && b2 == 0) continue
                list += "%c%d%X%02X".format("PCBU"[b1 shr 6], (b1 shr 4) and 3, b1 and 15, b2)
            }
            s = s.copy(dtcs = list)
        }
        if (verbose) {
            val m = when (s.mil) { true -> "YANIR"; false -> "sönük"; null -> "bilinmir" }
            con(if (s.mil == true || s.dtcs.isNotEmpty()) LK.WARN else LK.INFO,
                "Check Engine: $m · xəta kodu: ${s.dtcs.size}" + (if (s.dtcs.isEmpty()) "" else " (${s.dtcs.joinToString(", ")})"))
        }
    }
}

/** Masin olmadan sinamaq ucun: qosulma ssenarisi (~20 san), sonra saxta canli melumat. */
class DemoSource(onSnap: (Snap) -> Unit) : Source(onSnap) {
    private fun w(ms: Long) = Thread.sleep(ms)

    private fun script() {
        s = Snap(device = "OBDII", demo = true, phone = Link.TRYING)
        con(LK.HEAD, "Bluetooth yoxlanılır..."); stage(0, St.RUN); w(700)
        con(LK.INFO, "Bluetooth modulu aktivdir"); w(600)
        con(LK.INFO, "Cütləşmiş cihazlar skan edilir..."); w(900)
        con(LK.RESP, "  Galaxy Buds  (qulaqlıq) · ötürülür"); w(500)
        con(LK.INFO, "  OBDII  00:1D:A5:68:98:8B · siqnal −58 dBm"); w(700)
        con(LK.INFO, "RFCOMM kanalı açılır..."); w(1000)
        s = s.copy(phone = Link.OK)
        con(LK.OK, "[Telefon ↔ ELM327] OK"); stage(0, St.OK); stage(1, St.RUN); w(500)
        con(LK.CMD, "> ATZ           sıfırlama"); w(900); con(LK.RESP, "< ELM327 v2.1"); w(300)
        con(LK.CMD, "> ATE0 ATL0 ATS0 ATH0"); w(500); con(LK.RESP, "< OK OK OK OK"); w(300)
        con(LK.CMD, "> ATRV          gərginlik"); w(400); con(LK.RESP, "< 12.4V")
        s = s.copy(elm = "ELM327 v2.1", volt = "12.4V"); stage(1, St.OK); w(500)

        s = s.copy(ecu = Link.TRYING)
        con(LK.HEAD, "Protokol axtarılır (cəhd 1/2)..."); stage(2, St.RUN); w(600)
        for ((p, r) in listOf("ATSP0 avtomatik   UNABLE TO CONNECT", "ATSP5 KWP fast    NO DATA",
                "ATSP4 KWP 5 baud  BUS INIT: ...ERROR", "ATSP3 ISO 9141    UNABLE TO CONNECT").withIndex()) {
            con(LK.ERR, "  $r"); w(if (p == 0) 1500 else 900)
        }
        s = s.copy(ecu = Link.NO); stage(2, St.ERR, 1)
        con(LK.WARN, "[ELM327 ↔ Maşın] YOX · açar ON-dadır? 5 san sonra yenidən"); w(5000)
        s = s.copy(ecu = Link.TRYING); stage(2, St.RUN, 0)
        con(LK.HEAD, "Protokol axtarılır (cəhd 2/2)..."); w(700)
        con(LK.RESP, "  ATSP0 avtomatik   SEARCHING..."); w(1200)
        con(LK.OK, "  ATSP0 → ISO 14230-4 KWP (fast init) tapıldı"); w(300)
        con(LK.OK, "[ELM327 ↔ Maşın] OK · protokol: AUTO, ISO 14230-4"); stage(2, St.OK); stage(3, St.RUN); w(500)
        con(LK.CMD, "> 0100          dəstəklənən PID-lər"); w(500); con(LK.RESP, "< 41 00 BE 3F A8 13"); w(300)
        con(LK.INFO, "PID: 01 03 04 05 06 07 0C 0D 0E 0F 10 11 13 14 15 1C 20 21"); w(400)
        con(LK.CMD, "> 0902          VIN"); w(500); con(LK.WARN, "< NO DATA · ECU VIN vermir → \"IIII\""); w(400)
        con(LK.CMD, "> 0101          MIL və xəta statusu"); w(400); con(LK.RESP, "< Check Engine: sönük · xəta kodu: 0"); w(400)
        s = s.copy(ecu = Link.OK, proto = "AUTO")
        con(LK.OK, "Hazırdır · canlı məlumat axını başladı (dövr ≈ 2400 ms)"); stage(3, St.OK, 2)
    }

    /** Yolda elaqenin kesilib berpa olunmasi. */
    private fun drop() {
        s = s.copy(phone = Link.NO, ecu = Link.NO, fix = null, stages = List(4) { St.WAIT }, conState = 1)
        con(LK.ERR, "ECU ilə əlaqə itdi (demo)"); stage(0, St.ERR, 1); w(1500)
        con(LK.WARN, "3 san sonra yenidən qoşulur..."); w(3000)
        s = s.copy(phone = Link.TRYING); stage(0, St.RUN)
        con(LK.HEAD, "Bluetooth yoxlanılır..."); w(1500)
        s = s.copy(phone = Link.OK, ecu = Link.TRYING)
        con(LK.OK, "[Telefon ↔ ELM327] OK"); stage(0, St.OK); stage(1, St.OK); stage(2, St.RUN); w(2000)
        con(LK.OK, "[ELM327 ↔ Maşın] OK · protokol: AUTO"); stage(2, St.OK); stage(3, St.RUN); w(1000)
        s = s.copy(ecu = Link.OK)
        con(LK.OK, "Hazırdır · canlı məlumat axını davam edir"); stage(3, St.OK, 2)
    }

    override fun run() {
        try {
            script()
            val rnd = Random(7)
            var t = 0.0
            var temp = 72.0
            val sup = "01 03 04 05 06 07 0C 0D 0E 0F 10 11 13 14 15 1C 1F 20 21"
            val slow = listOf("05", "15", "0E", "06", "07", "0F", "1F", "21", "04")
            var k = 0
            var lat = 40.4093; var lon = 49.8671
            while (running) {
                t += 0.9
                if (++k % 80 == 0) drop()   // ~72 saniyeden bir elaqe kesilmesi de gosterilir
                // dovr: dayanma -> suretlenme -> yavaslama (~36 san)
                val sw = max(0.0, sin(t / 5.7)).pow(1.5)
                val open = sw > 0.9
                temp = min(103.0, temp + 0.35 + (if (sw > 0.7) 0.4 else 0.0) - (if (temp > 92 && sw < 0.3) 0.5 else 0.0))
                fun j(x: Double) = (rnd.nextDouble() - 0.5) * 2 * x
                val thr = 70 * sw + (if (sw > 0.05) 4 else 0).toDouble()
                val v = mapOf(
                    "0C" to 850 + 4500 * sw + j(15.0), "0D" to 95 * sw, "11" to thr, "04" to 20 + 62 * sw,
                    "10" to 3.3 + 32 * sw + j(0.1), "14" to (if (open) 0.86 else 0.1 + 0.8 * rnd.nextDouble()),
                    "05" to temp, "15" to 0.7 + j(0.03), "0E" to 5 + 0.35 * thr,
                    "06" to (if (open) 0.0 else j(10.0)), "07" to 6 * sin(t / 40), "0F" to min(49.0, 37 + t / 10),
                    "1F" to t, "21" to 31.0,
                )
                // saxta marsrut: istiqamet yavas-yavas donur
                val brg = (40 + 70 * sin(t / 45) + t / 4) % 360
                val step = 95 * sw / 3.6 * 0.9
                lat += step * kotlin.math.cos(Math.toRadians(brg)) / 111_320
                lon += step * sin(Math.toRadians(brg)) / (111_320 * 0.7615)
                val now = System.currentTimeMillis()
                s = s.copy(
                    spdAt = now, mafAt = now, fix = Fix(now, lat, lon, (95 * sw / 3.6).toFloat(), brg.toFloat(), 5f),
                    phone = Link.OK, ecu = Link.OK, elm = "ELM327 v2.1", proto = "AUTO",
                    ecuId = listOf("VIN: IIII (demo)"), supported = sup,
                    mil = false, dtcs = emptyList(), values = v, lastPid = slow[k % slow.size],
                    fuelSys = fuelSystem(if (open) 4 else 2),
                    volt = String.format(java.util.Locale.US, "%.1fV", 13.6 + 0.9 * sin(t / 9)),
                    cycleMs = 2300L + rnd.nextInt(280),
                )
                post()
                w(900)
            }
        } catch (_: InterruptedException) {
        }
    }
}
