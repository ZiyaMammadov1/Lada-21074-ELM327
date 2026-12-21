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
    val log: List<String> = emptyList(),
    val demo: Boolean = false,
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
    2 -> "qapalı dövrə: lyambdaya görə"
    4 -> "açıq dövrə: yüklənmə"
    8 -> "açıq dövrə: nasazlıq"
    16 -> "qapalı dövrə, nasazlıq var"
    else -> "kod $a"
}

abstract class Source(private val onSnap: (Snap) -> Unit) : Thread() {
    @Volatile protected var running = true
    private val main = Handler(Looper.getMainLooper())
    protected fun post(s: Snap) { main.post { if (running) onSnap(s) } }
    open fun stopSource() { running = false; interrupt() }
}

/** Real ELM327 adapteri (Bluetooth SPP). Yalniz OXUYUR. */
@SuppressLint("MissingPermission")
class ElmSource(private val dev: BluetoothDevice, onSnap: (Snap) -> Unit) : Source(onSnap) {
    @Volatile private var sock: BluetoothSocket? = null
    private lateinit var ins: InputStream
    private lateinit var out: OutputStream
    private var s = Snap(device = dev.name ?: dev.address)
    private val logs = ArrayDeque<String>()

    private fun log(m: String) {
        logs.addFirst(m)
        while (logs.size > 8) logs.removeLast()
        s = s.copy(log = logs.toList()); post(s)
    }

    override fun stopSource() {
        super.stopSource()
        try { sock?.close() } catch (_: Exception) {}
    }

    /** Ucuz klonlar ucun 3 ferqli qosulma usulu sinanir. */
    private fun connectSocket(): BluetoothSocket {
        val uuid = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
        val ways = listOf<() -> BluetoothSocket>(
            { dev.createRfcommSocketToServiceRecord(uuid) },
            { dev.createInsecureRfcommSocketToServiceRecord(uuid) },
            { dev.javaClass.getMethod("createRfcommSocket", Int::class.javaPrimitiveType).invoke(dev, 1) as BluetoothSocket },
        )
        var last: Exception = IOException("qoşulma alınmadı")
        for ((i, w) in ways.withIndex()) {
            var so: BluetoothSocket? = null
            try {
                so = w(); so.connect(); return so
            } catch (e: Exception) {
                last = e
                try { so?.close() } catch (_: Exception) {}
                log("Bluetooth üsul ${i + 1} alınmadı: ${e.message}")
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
        return sb.toString().replace('\r', ' ').replace('\n', ' ').trim()
    }

    override fun run() {
        while (running) {
            try {
                s = s.copy(phone = Link.TRYING, ecu = Link.NO); post(s)
                log("${s.device} adapterinə qoşulur...")
                val so = connectSocket()
                sock = so; ins = so.inputStream; out = so.outputStream
                cmd("ATZ", 4000)
                for (c in listOf("ATE0", "ATL0", "ATS0", "ATH0", "ATAT2")) cmd(c)
                s = s.copy(phone = Link.OK, elm = cmd("ATI"), volt = cmd("ATRV"))
                log("Adapter qoşuldu: ${s.elm}")
                session()
            } catch (e: Exception) {
                if (!running) break
                log("Xəta: ${e.message}")
            } finally {
                try { sock?.close() } catch (_: Exception) {}
            }
            s = s.copy(phone = Link.NO, ecu = Link.NO); post(s)
            try { Thread.sleep(3000) } catch (_: InterruptedException) { break }
        }
    }

    private fun session() {
        s = s.copy(ecu = Link.TRYING); post(s)
        var found = false
        for (p in listOf("0", "5", "4", "3")) {
            cmd("ATSP$p")
            val r = cmd("0100", 10000)
            if (bytesAfter(r, "4100") != null) { found = true; break }
            log("Protokol ATSP$p: ${r.take(40)}")
        }
        if (!found) { log("ECU cavab vermədi. Açar ON vəziyyətindədir?"); Thread.sleep(2000); return }
        val pn = cmd("ATDPN").replace("A", "").trim()
        val proto = protoName(pn)

        val sup = mutableListOf<String>()
        for (b in listOf(0x00, 0x20, 0x40)) {
            val bb = bytesAfter(cmd("01%02X".format(b), 2000), "41%02X".format(b)) ?: continue
            if (bb.size < 4) continue
            val bits = (bb[0].toLong() shl 24) or (bb[1].toLong() shl 16) or (bb[2].toLong() shl 8) or bb[3].toLong()
            for (i in 0 until 32) if ((bits and (1L shl (31 - i))) != 0L) sup += "%02X".format(b + i + 1)
        }

        // ECU identifikasiyasi: OBD Mode 09, sonra VAZ KWP2000 1A 80 (yalniz oxuma)
        val ids = mutableListOf<String>()
        // qisa/zibil cavablar ("IIII") gosterilmir
        bytesAfter(cmd("0902", 2000), "4902")?.let { val a = ascii(it); if (a.length >= 10) ids += "VIN: $a" }
        bytesAfter(cmd("090A", 2000), "490A")?.let { val a = ascii(it); if (a.length >= 4) ids += "Ad: $a" }
        if (pn == "4" || pn == "5") {
            cmd("ATSH8110F1")
            bytesAfter(cmd("1A80", 3000), "5A80")?.let { val a = ascii(it); if (a.length >= 4) ids += a }
            cmd("ATSHC133F1")
        }

        s = s.copy(
            ecu = Link.OK, proto = proto,
            supported = if (sup.isEmpty()) "bilinmir" else sup.joinToString(" "),
            ecuId = ids.ifEmpty { listOf("identifikasiya alınmadı") },
        )
        log("ECU qoşuldu: $proto")
        readDtc()

        val use = if (sup.isEmpty()) PIDS else PIDS.filter { it.id in sup }
        val fast = use.filter { it.fast }
        val slow = use.filter { !it.fast }
        val pollFuel = sup.isEmpty() || "03" in sup
        val vals = HashMap<String, Double>()
        var k = 0; var fail = 0; var tV = 0L; var tD = System.currentTimeMillis()

        while (running && fail < 5) {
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
            if (t0 - tD > 15000) { readDtc(); tD = t0 }
            fail = if (okCount > 0) 0 else fail + 1
            s = s.copy(values = HashMap(vals), lastPid = last, cycleMs = System.currentTimeMillis() - t0); post(s)
            val left = 100 - (System.currentTimeMillis() - t0)
            if (left > 0) Thread.sleep(left)
        }
        s = s.copy(ecu = Link.NO); log("ECU ilə əlaqə itdi, yenidən qoşulur")
    }

    /** "1" sonlugu: ELM ilk cavabdan sonra gozlemeden qaytarir (suretlendirir). */
    private var oneReply = true

    private fun q(p: Pid, vals: HashMap<String, Double>): Boolean {
        var r = cmd("01" + p.id + (if (oneReply) "1" else ""), 800)
        if (oneReply && r.contains("?")) { oneReply = false; r = cmd("01" + p.id, 1000) }
        val b = bytesAfter(r, "41" + p.id)
        val v = try { b?.let { p.calc(it) } } catch (_: Exception) { null }
        if (v != null) vals[p.id] = v
        return v != null
    }

    private fun readDtc() {
        bytesAfter(cmd("0101", 1500), "4101")?.firstOrNull()?.let { s = s.copy(mil = (it and 0x80) != 0) }
        val b = bytesAfter(cmd("03", 2000), "43") ?: return
        val list = mutableListOf<String>()
        var i = 0
        while (i + 1 < b.size) {
            val b1 = b[i]; val b2 = b[i + 1]; i += 2
            if (b1 == 0 && b2 == 0) continue
            list += "%c%d%X%02X".format("PCBU"[b1 shr 6], (b1 shr 4) and 3, b1 and 15, b2)
        }
        s = s.copy(dtcs = list)
    }
}

/** Masin olmadan sinamaq ucun saxta melumat. */
class DemoSource(onSnap: (Snap) -> Unit) : Source(onSnap) {
    override fun run() {
        val rnd = Random(7)
        var t = 0.0
        var temp = 72.0
        val sup = "01 03 04 05 06 07 0C 0D 0E 0F 10 11 13 14 15 1C 1F 20 21"
        val slow = listOf("05", "15", "0E", "06", "07", "0F", "1F", "21", "04")
        var k = 0
        while (running) {
            t += 0.9
            // dovr: dayanma -> suretlenme -> yavaslama (~36 san)
            val s = max(0.0, sin(t / 5.7)).pow(1.5)
            val open = s > 0.9
            temp = min(103.0, temp + 0.35 + (if (s > 0.7) 0.4 else 0.0) - (if (temp > 92 && s < 0.3) 0.5 else 0.0))
            fun j(x: Double) = (rnd.nextDouble() - 0.5) * 2 * x
            val thr = 70 * s + (if (s > 0.05) 4 else 0).toDouble()
            val v = mapOf(
                "0C" to 850 + 4500 * s + j(15.0), "0D" to 95 * s, "11" to thr, "04" to 20 + 62 * s,
                "10" to 3.3 + 32 * s + j(0.1), "14" to (if (open) 0.86 else 0.1 + 0.8 * rnd.nextDouble()),
                "05" to temp, "15" to 0.7 + j(0.03), "0E" to 5 + 0.35 * thr,
                "06" to (if (open) 0.0 else j(10.0)), "07" to 6 * sin(t / 40), "0F" to min(49.0, 37 + t / 10),
                "1F" to t, "21" to 31.0,
            )
            post(
                Snap(
                    phone = Link.OK, ecu = Link.OK, device = "OBDII", elm = "ELM327 v2.1",
                    proto = "AUTO", ecuId = listOf("VIN: IIII (demo)"), supported = sup,
                    mil = false, dtcs = emptyList(), values = v, lastPid = slow[k++ % slow.size],
                    fuelSys = fuelSystem(if (open) 4 else 2),
                    volt = String.format(java.util.Locale.US, "%.1fV", 13.6 + 0.9 * sin(t / 9)),
                    cycleMs = 2300L + rnd.nextInt(280), log = listOf("Demo rejimi: məlumat saxtadır"), demo = true,
                )
            )
            try { Thread.sleep(900) } catch (_: InterruptedException) { break }
        }
    }
}
