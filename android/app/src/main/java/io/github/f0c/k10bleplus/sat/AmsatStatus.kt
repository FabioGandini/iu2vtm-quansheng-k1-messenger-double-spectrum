package io.github.f0c.k10bleplus.sat

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/**
 * AMSAT live satellite status parser ported from iOS AmsatStatus.swift.
 * Fetches https://status.amsat.org/ and extracts latest heard/beacon/not-heard status per satellite.
 */
object AmsatStatus {
    enum class State(val rank: Int) {
        NOT_HEARD(0),
        BEACON(1),
        CONFLICTING(2),
        ACTIVE(3);

        val running: Boolean get() = this != NOT_HEARD
    }

    data class Row(
        val name: String,
        val base: String,
        val mode: String,
        val state: State,
        val atMs: Long? = null,
        val norad: Int? = null
    ) {
        val label: String get() = "$base [${mode.replace("_", " ")}]"
    }

    val AMSAT_NAMES: Map<String, Int> = mapOf(
        "ISS" to 25544, "RS40S" to 57172, "SONATE2" to 59112, "SO50" to 27607,
        "AO91" to 43017, "PO101" to 43678, "IO86" to 40931, "LILACSAT2" to 40908,
        "CAS3H" to 40908, "RS38S" to 57189, "RS57S" to 57182, "RS27S" to 57203,
        "RS18S" to 67290, "RS95S" to 67291, "HC1PX" to 67279, "AO92" to 43137,
        "AO7" to 7530, "FO29" to 24278, "RS44" to 44909, "SO121" to 60243
    )

    fun stateForColor(color: String): State? = when (color.lowercase(Locale.US).replace("#", "").trim()) {
        "648fff" -> State.ACTIVE
        "ffb000" -> State.BEACON
        "dc267f" -> State.NOT_HEARD
        "fe6100" -> State.CONFLICTING
        "c0c0c0", "" -> null
        else -> State.ACTIVE
    }

    fun splitName(name: String): Pair<String, String> {
        val idx = name.indexOf("_[")
        if (idx < 0) return Pair(name, "")
        return Pair(name.substring(0, idx), name.substring(idx + 2).replace("]", ""))
    }

    fun normalizeKey(s: String): String =
        s.uppercase(Locale.US).filter { it.isLetterOrDigit() }

    fun parse(html: String): List<Row> {
        val tipTime = HashMap<String, Long>()
        val fmt = SimpleDateFormat("yyyy-MM-dd H:mm", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val tipRe = Regex("""tips\.(a\d+)\s*=\s*new Array\([^']*'([^']*)'""")
        val dateRe = Regex("""\d{4}-\d{2}-\d{2}\s+\d{1,2}:\d{2}""")
        for (m in tipRe.findAll(html)) {
            val id = m.groupValues[1]
            val tip = m.groupValues[2].replace("<br>", " ")
            val dm = dateRe.find(tip) ?: continue
            val normalized = dm.value.trim().replace(Regex("\\s+"), " ")
            try {
                fmt.parse(normalized)?.time?.let { tipTime[id] = it }
            } catch (_: Exception) {
            }
        }

        val rowRe = Regex("""<tr>\s*<td align="right"><a[^>]*>([^<]+)</a></td>(.*?)</tr>""", RegexOption.DOT_MATCHES_ALL)
        val cellRe = Regex("""<td[^>]*bgcolor="([^"]*)"[^>]*>(.*?)</td>""", RegexOption.DOT_MATCHES_ALL)
        val showRe = Regex("""docTips\.show\('(a\d+)'\)""")

        val out = ArrayList<Row>()
        for (rm in rowRe.findAll(html)) {
            val name = rm.groupValues[1].trim()
            val cells = rm.groupValues[2]
            for (cm in cellRe.findAll(cells)) {
                val st = stateForColor(cm.groupValues[1]) ?: continue
                val inner = cm.groupValues[2]
                val tipId = showRe.find(inner)?.groupValues?.get(1)
                val (base, mode) = splitName(name)
                out.add(Row(name, base, mode, st, tipId?.let { tipTime[it] }, null))
                break
            }
        }
        return out
    }

    fun resolve(rows: List<Row>, names: Map<String, Int> = AMSAT_NAMES, tleNames: Map<Int, String> = emptyMap()): List<Row> {
        val byTle = HashMap<String, Int>()
        for ((id, n) in tleNames) {
            byTle.putIfAbsent(normalizeKey(n), id)
            val a = n.indexOf('(')
            val b = n.lastIndexOf(')')
            if (a in 0 until b) {
                byTle.putIfAbsent(normalizeKey(n.substring(a + 1, b)), id)
            }
            val first = n.split(' ').firstOrNull() ?: ""
            if (first.length >= 3) byTle.putIfAbsent(normalizeKey(first), id)
        }
        return rows.map { r ->
            val k = normalizeKey(r.base)
            r.copy(norad = names[k] ?: byTle[k])
        }
    }

    suspend fun fetchLive(): List<Row> = withContext(Dispatchers.IO) {
        try {
            val conn = (URL("https://status.amsat.org/").openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000
                readTimeout = 12_000
                setRequestProperty("User-Agent", "K10BLEPlus-Android/1.3")
            }
            if (conn.responseCode !in 200..299) return@withContext emptyList()
            val html = conn.inputStream.bufferedReader().use { it.readText() }
            resolve(parse(html)).filter { it.norad != null }
        } catch (_: Exception) {
            emptyList()
        }
    }
}
